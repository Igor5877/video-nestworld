package com.nestworld.video.frames;

import com.mojang.logging.LogUtils;
import com.nestworld.video.CinemaMod;
import com.nestworld.video.Category;
import com.nestworld.video.Video;
import com.nestworld.video.ffmpeg.DecoderListener;
import com.nestworld.video.ffmpeg.FfmpegLibs;
import com.nestworld.video.ffmpeg.HlsVariants;
import com.nestworld.video.ffmpeg.StreamInfo;
import com.nestworld.video.integration.AniuaApiClient;
import com.nestworld.video.network.Networking;
import com.nestworld.video.network.PacketEpisodeFrame;
import com.nestworld.video.relay.OriginHeaders;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.network.PacketDistributor;
import org.slf4j.Logger;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/**
 * Pictures of episodes that no picture service knows: the server takes one frame from the episode itself (about two
 * minutes in, after the opening), once, stores it as a small JPEG and hands it to every player who opens the list. One
 * low-priority thread works through the queue one episode at a time, never the server thread; the cost does not grow
 * with the number of players. Episodes are identified by release and number: the addresses come from the server's own
 * catalogue or AniUA, never from a client.
 */
public final class EpisodeFrames {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final int WIDTH = 192, HEIGHT = 108, MAX_BYTES = 24_000;
    private static final long AT_US = 120_000_000L;
    private static final int MAX_QUEUE = 400, MAX_PER_REQUEST = 100;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "nestworld-episode-frames");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    /** Takes the frames, three at a time: mostly waiting on the video host, so a list fills in seconds, not minutes. */
    private static final ExecutorService TAKERS = Executors.newFixedThreadPool(3, runnable -> {
        Thread thread = new Thread(runnable, "nestworld-episode-frames-take");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    /** Episodes queued or being taken, with the players waiting for them. */
    private static final Map<String, Set<UUID>> PENDING = new ConcurrentHashMap<>();
    /** Episodes that could not be taken (refused source, no stream): not retried for an hour. */
    private static final Map<String, Long> FAILED = new ConcurrentHashMap<>();
    private static final Map<UUID, long[]> RATE = new ConcurrentHashMap<>();

    private EpisodeFrames() {}

    /** Server thread: a player opened the episode list of {@code slug}; sends the pictures there are and queues the rest. */
    public static void request(net.minecraft.server.level.ServerPlayer player, String slug, List<String> numbers) {
        if (!slug.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}") || numbers.isEmpty()) return;
        long now = System.currentTimeMillis();
        long[] rate = RATE.computeIfAbsent(player.getUUID(), id -> new long[]{now, 0});
        if (now - rate[0] > 60_000) { rate[0] = now; rate[1] = 0; }
        if (++rate[1] > 20) return;   // a few list openings a minute are plenty
        var server = player.getServer();
        UUID id = player.getUUID();
        var wanted = numbers.stream().filter(n -> n.matches("[0-9]{1,4}(\\.[0-9])?")).distinct().limit(MAX_PER_REQUEST).toList();
        LOGGER.info("Nestworld Video: {} asked for frames of {} ({} episodes)", player.getGameProfile().getName(), slug, wanted.size());
        WORKER.execute(() -> {   // the files are read off the server thread too
            for (String number : wanted) {
                String key = slug + "/" + number;
                Path file = file(slug, number);
                if (Files.isRegularFile(file)) {
                    try { send(server, id, slug, number, Files.readAllBytes(file)); } catch (Exception ignored) { }
                    continue;
                }
                Long failed = FAILED.get(key);
                if (failed != null && System.currentTimeMillis() - failed < 3_600_000) continue;
                boolean fresh = PENDING.size() < MAX_QUEUE && !PENDING.containsKey(key);
                PENDING.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).add(id);
                if (fresh) TAKERS.execute(() -> take(server, slug, number));
            }
        });
    }

    private static void take(MinecraftServer server, String slug, String number) {
        String key = slug + "/" + number;
        long started = System.currentTimeMillis();
        try {
            Path file = file(slug, number);
            byte[] jpeg = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
            if (jpeg == null) {
                String url = episodeUrl(slug, number);
                BufferedImage frame = url == null ? null : grab(url);
                if (frame == null) {
                    FAILED.put(key, System.currentTimeMillis());
                    LOGGER.info("Nestworld Video: no frame for {} episode {} ({}, {} ms)", slug, number, url == null ? "no address" : "no picture", System.currentTimeMillis() - started);
                    return;
                }
                LOGGER.info("Nestworld Video: frame for {} episode {} taken in {} ms", slug, number, System.currentTimeMillis() - started);
                jpeg = encode(frame);
                if (jpeg == null || jpeg.length > MAX_BYTES) { FAILED.put(key, System.currentTimeMillis()); return; }
                Files.createDirectories(file.getParent());
                Files.write(file, jpeg);
            }
            var waiting = PENDING.get(key);
            if (waiting != null) for (UUID id : waiting) send(server, id, slug, number, jpeg);
        } catch (Exception e) {
            FAILED.put(key, System.currentTimeMillis());
            LOGGER.info("Nestworld Video: no frame for {} episode {}: {}", slug, number, e.toString());
        } finally {
            PENDING.remove(key);
        }
    }

    private static void send(MinecraftServer server, UUID id, String slug, String number, byte[] jpeg) {
        if (server == null || jpeg.length > MAX_BYTES) return;
        server.execute(() -> {
            var player = server.getPlayerList().getPlayer(id);
            if (player != null) Networking.INSTANCE.send(PacketDistributor.PLAYER.with(() -> player), new PacketEpisodeFrame(slug, number, jpeg));
        });
    }

    private static Path file(String slug, String number) {
        return FMLPaths.GAMEDIR.get().resolve("nestworld-video").resolve("frames").resolve(slug).resolve(number.replace('.', '_') + ".jpg");
    }

    /** The episode's address from the server's catalogue, else from AniUA (cached there for a while). */
    private static String episodeUrl(String slug, String number) throws Exception {
        String url = find(CinemaMod.videoConfig == null ? null : CinemaMod.videoConfig.getCategories(), slug, number);
        if (url != null) return url;
        Category loaded = AniuaApiClient.loadEpisodes(slug).get(30, TimeUnit.SECONDS);
        return find(loaded == null ? null : List.of(loaded), slug, number);
    }

    private static String find(List<Category> categories, String slug, String number) {
        if (categories == null) return null;
        for (Category category : categories) {
            if (category == null || category.getName() == null || category.getVideos() == null) continue;
            String name = category.getName();
            if (!name.startsWith("AniUA:") || !name.substring("AniUA:".length()).trim().equals(slug)) continue;
            for (Video video : category.getVideos())
                if (video != null && number.equals(video.getEpisode()) && video.getUrl() != null && video.getUrl().startsWith("https://")) return video.getUrl();
        }
        return null;
    }

    /** Opens the stream in its smallest rendition, jumps about two minutes in and keeps the first frame there. */
    private static BufferedImage grab(String url) throws Exception {
        Path base = FMLPaths.GAMEDIR.get();
        FfmpegLibs.prepareAsync(base);
        for (int i = 0; i < 600 && FfmpegLibs.state() != FfmpegLibs.State.READY; i++) {
            if (FfmpegLibs.state() == FfmpegLibs.State.FAILED) return null;
            Thread.sleep(100);
        }
        if (FfmpegLibs.state() != FfmpegLibs.State.READY) return null;
        String userAgent = OriginHeaders.userAgentFor(url);
        String referer;
        try { URI uri = URI.create(url); referer = uri.getScheme() + "://" + uri.getHost() + "/"; } catch (RuntimeException e) { referer = ""; }
        String source = HlsVariants.pick(url, 360, userAgent, referer);
        var decoder = FfmpegLibs.newDecoder();
        var done = new CountDownLatch(1);
        var result = new BufferedImage[1];
        decoder.open(source, userAgent, referer, new DecoderListener() {
            private volatile long durationUs;
            private int target = -1;
            @Override public void onInfo(StreamInfo info) { durationUs = info.durationUs; }
            @Override public void onVideo(ByteBuffer rgba, int width, int height, int stride, long ptsUs, int generation) {
                if (target < 0) {   // the first frame: now the stream can seek; a short video is taken at a quarter
                    long at = durationUs > 0 ? Math.min(AT_US, durationUs / 4) : AT_US;
                    target = at < 5_000_000 ? 0 : decoder.seek(at);
                    if (target != 0) return;
                }
                if (generation != target || result[0] != null) return;
                result[0] = toImage(rgba, width, height, stride);
                done.countDown();
            }
            @Override public void onAudio(ByteBuffer pcm, long ptsUs, int generation) {}
            @Override public void onEnded(int generation) { done.countDown(); }
            @Override public void onError(String message, Throwable cause) { done.countDown(); }
        });
        try {
            done.await(40, TimeUnit.SECONDS);
        } finally {
            decoder.close();
        }
        return result[0];
    }

    private static BufferedImage toImage(ByteBuffer rgba, int width, int height, int stride) {
        var full = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++) {
                int i = y * stride + x * 4;
                full.setRGB(x, y, (rgba.get(i) & 255) << 16 | (rgba.get(i + 1) & 255) << 8 | (rgba.get(i + 2) & 255));
            }
        var small = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        var g = small.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        // Cover 16:9: crop a wider or narrower picture in the middle.
        double scale = Math.max(WIDTH / (double) width, HEIGHT / (double) height);
        int w = (int) Math.round(width * scale), h = (int) Math.round(height * scale);
        g.drawImage(full, (WIDTH - w) / 2, (HEIGHT - h) / 2, w, h, null);
        g.dispose();
        return small;
    }

    private static byte[] encode(BufferedImage image) throws Exception {
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        var out = new ByteArrayOutputStream();
        try (var stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            var param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.8f);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
