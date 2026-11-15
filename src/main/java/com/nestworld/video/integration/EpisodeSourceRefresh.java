package com.nestworld.video.integration;

import com.mojang.logging.LogUtils;
import com.nestworld.video.Category;
import com.nestworld.video.CinemaMod;
import com.nestworld.video.Video;
import com.nestworld.video.block.VideoScreenBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Server-thread repair of AniUA addresses refused by a viewer's decoder. */
public final class EpisodeSourceRefresh {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long RETRY_NANOS = TimeUnit.MINUTES.toNanos(5);
    private static final Map<String, Long> LAST_ATTEMPT = new HashMap<>();
    private static final Map<String, CompletableFuture<Category>> IN_FLIGHT = new HashMap<>();
    private static final Pattern ASHDI_ID = Pattern.compile("_(\\d+)/(?:hls|mp4)(?:/|$)");

    private EpisodeSourceRefresh() {}

    /** Called only on the server thread, after the packet's position and URL have been checked. */
    public static void request(ServerLevel level, BlockPos pos, String failedUrl) {
        VideoScreenBlockEntity screen = screen(level, pos, failedUrl);
        if (screen == null) return;
        Match match = find(failedUrl, screen.getCurrentVideoTitle());
        if (match == null) return; // A manual video URL is not an AniUA episode.
        if (!match.video().getUrl().equals(failedUrl)) {
            screen.replaceUnavailableSource(failedUrl, match.video());
            return;
        }
        String slug = match.category().getName().substring("AniUA:".length()).trim();
        if (!slug.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}")) return;
        long now = System.nanoTime();
        LAST_ATTEMPT.entrySet().removeIf(entry -> now - entry.getValue() > RETRY_NANOS);
        CompletableFuture<Category> work = IN_FLIGHT.get(failedUrl);
        if (work == null) {
            if (LAST_ATTEMPT.containsKey(failedUrl)) return;
            LAST_ATTEMPT.put(failedUrl, now);
            try {
                var server = level.getServer();
                var sources = VideoSourceResolver.load(server.getServerDirectory().toPath());
                work = AniuaApiClient.refreshEpisodes(slug, sources).orTimeout(45, TimeUnit.SECONDS);
                IN_FLIGHT.put(failedUrl, work);
            } catch (RuntimeException error) {
                LOGGER.warn("Nestworld Video: could not refresh AniUA source for {}: {}", slug, error.toString());
                return;
            }
        }
        Video oldVideo = match.video();
        CompletableFuture<Category> pending = work;
        pending.whenComplete((fresh, error) -> level.getServer().execute(() -> {
            IN_FLIGHT.remove(failedUrl, pending);
            if (error != null) {
                LOGGER.warn("Nestworld Video: AniUA source refresh failed for {}: {}", slug, error.toString());
                return;
            }
            Video replacement = replacement(oldVideo, fresh);
            if (replacement == null || replacement.getUrl() == null || replacement.getUrl().isBlank()) return;
            try {
                // A newer manual import may already have replaced this category.
                Match current = find(failedUrl, oldVideo.getTitle());
                if (current != null && current.video().getUrl().equals(failedUrl)) {
                    fresh.setDetails(current.category().getDisplayTitle(), current.category().getPoster(), current.category().getSeason());
                    fresh.setRating(current.category().getRating());
                    CatalogueStore.save(level.getServer(), fresh);
                } else if (current != null) replacement = current.video();
                VideoScreenBlockEntity latest = screen(level, pos, failedUrl);
                if (latest != null && latest.replaceUnavailableSource(failedUrl, replacement))
                    LOGGER.info("Nestworld Video: refreshed AniUA source for episode {} on screen {}", oldVideo.getEpisode(), pos);
            } catch (Exception saveError) {
                LOGGER.warn("Nestworld Video: could not save refreshed AniUA source: {}", saveError.toString());
            }
        }));
    }

    private static VideoScreenBlockEntity screen(ServerLevel level, BlockPos pos, String url) {
        if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof VideoScreenBlockEntity screen)
                || !screen.isMaster() || !screen.isPlaying() || !url.equals(screen.getCurrentVideoUrl())) return null;
        return screen;
    }

    private record Match(Category category, Video video) {}

    private static Match find(String failedUrl, String title) {
        if (CinemaMod.videoConfig == null || CinemaMod.videoConfig.getCategories() == null) return null;
        String episodeId = ashdiId(failedUrl);
        Match byId = null;
        for (Category category : CinemaMod.videoConfig.getCategories()) {
            if (category == null || category.getName() == null || !category.getName().startsWith("AniUA:")
                    || category.getVideos() == null) continue;
            for (Video video : category.getVideos()) {
                if (video == null || video.getUrl() == null) continue;
                if (failedUrl.equals(video.getUrl())) return new Match(category, video);
                if (!episodeId.isBlank() && episodeId.equals(ashdiId(video.getUrl()))
                        && Objects.equals(title, video.getTitle())) {
                    if (byId != null) return null; // Ambiguous source; never switch to a different episode.
                    byId = new Match(category, video);
                }
            }
        }
        return byId;
    }

    private static String ashdiId(String url) {
        try {
            var uri = java.net.URI.create(url);
            String host = uri.getHost();
            if (host == null || !(host.equals("ashdi.vip") || host.endsWith(".ashdi.vip"))) return "";
            var matcher = ASHDI_ID.matcher(uri.getPath());
            return matcher.find() ? matcher.group(1) : "";
        } catch (IllegalArgumentException error) { return ""; }
    }

    /** Match by the episode metadata AniUA returns, never by position in the API response. */
    static Video replacement(Video old, Category fresh) {
        if (old == null || fresh == null || fresh.getVideos() == null) return null;
        Video found = null;
        for (Video candidate : fresh.getVideos()) {
            if (candidate == null || !Objects.equals(old.getEpisode(), candidate.getEpisode())
                    || !Objects.equals(old.getDub(), candidate.getDub())
                    || !Objects.equals(old.getProvider(), candidate.getProvider())
                    || !Objects.equals(old.getSeriesTitle(), candidate.getSeriesTitle())) continue;
            if (found != null) return null;
            found = candidate;
        }
        return found;
    }
}
