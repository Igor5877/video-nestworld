package com.nestworld.video.integration;

import com.google.gson.*;
import com.nestworld.video.Category;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Public, keyless backup catalogue; matches a season using its exact Hikka identifier. */
public final class MikaiApiClient {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8)).build();
    private MikaiApiClient() {}

    public static CompletableFuture<Category> loadEpisodes(String slug, Map<String, String> sources) {
        if (slug == null || !slug.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}"))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Некоректний slug аніме"));
        var request = HttpRequest.newBuilder(URI.create(
                "https://api.mikai.me/public/v1/anime/hikka:" + slug + "/player"))
                .timeout(Duration.ofSeconds(15)).header("Accept", "application/json")
                .header("User-Agent", "NestworldVideo/1.3.17").GET().build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenCompose(response -> {
            if (response.statusCode() != 200)
                throw new IllegalStateException("Резервний каталог Mikai: HTTP " + response.statusCode());
            return AniuaApiClient.parseAsync(slug, normalize(slug, response.body()).toString(), sources)
                    .thenApply(category -> {
                        for (var video : category.getVideos())
                            video.setDescription("Mikai · https://mikai.me · епізод " + video.getEpisode());
                        return category;
                    });
        });
    }

    static JsonObject normalize(String slug, String body) {
        if (body.length() > 2_000_000) throw new IllegalStateException("Завелика відповідь Mikai");
        var root = JsonParser.parseString(body).getAsJsonObject();
        if (!root.has("ok") || !root.get("ok").getAsBoolean())
            throw new IllegalStateException("Mikai не повернув список серій");
        var result = root.getAsJsonObject("result");
        var anime = result.getAsJsonObject("anime");
        if (!slug.equals(text(anime.getAsJsonObject("ids"), "hikka")))
            throw new IllegalStateException("Mikai: ідентифікатор сезону не збігається");
        if (result.has("licensed") && result.get("licensed").getAsBoolean())
            throw new IllegalStateException("Mikai: серії цього аніме доступні лише на ліцензованому сервісі");
        var episodes = new JsonArray();
        String title = text(anime.getAsJsonObject("titles"), "ua");
        for (var releaseValue : result.getAsJsonArray("releases")) {
            var release = releaseValue.getAsJsonObject();
            var teams = new java.util.ArrayList<String>();
            for (var team : release.getAsJsonArray("teams")) teams.add(text(team.getAsJsonObject(), "name"));
            String dub = String.join(" + ", teams);
            if (text(release, "kind").equals("sub")) dub = "Субтитри | " + dub;
            for (var episodeValue : release.getAsJsonArray("episodes")) {
                var episode = episodeValue.getAsJsonObject();
                // One row per supported provider; unknown players are not sent to a media decoder.
                for (var sourceValue : episode.getAsJsonArray("sources")) {
                    var source = sourceValue.getAsJsonObject();
                    if (!text(source, "provider").equals("ashdi")) continue;
                    var row = new JsonObject();
                    row.addProperty("episode", text(episode, "number"));
                    row.addProperty("title_ua", title);
                    row.addProperty("team", dub);
                    row.addProperty("player", "ashdi");
                    String embed = text(source, "embedUrl");
                    row.addProperty("video_url", embed);
                    try {
                        var uri = URI.create(embed);
                        if (uri.getHost() != null && (uri.getHost().equals("ashdi.vip") || uri.getHost().endsWith(".ashdi.vip"))
                                && uri.getPath().matches("/vod/[0-9]+"))
                            row.addProperty("episode_id", uri.getPath().substring(5));
                    } catch (IllegalArgumentException ignored) { }
                    episodes.add(row);
                    if (episodes.size() > 2000) throw new IllegalStateException("Завеликий каталог Mikai");
                }
            }
        }
        if (episodes.isEmpty()) throw new IllegalStateException("Mikai: для цього аніме немає підтримуваних джерел Ashdi");
        var normalized = new JsonObject();
        normalized.add("episodes", episodes);
        return normalized;
    }

    private static String text(JsonObject object, String key) {
        var value = object.get(key);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }
}
