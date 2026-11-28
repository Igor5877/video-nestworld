package com.nestworld.video.client.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Pictures and (English) titles of a release's episodes, for the episode cards. AniUA, Mikai and Hikka have none, so the
 * release's MyAnimeList id (from Hikka) is looked up on AniList (stills from the streaming site, light JPEGs) and Kitsu
 * (more releases, larger PNGs), AniList first. Fetched on the client, once per release and session; nothing on failure.
 */
final class EpisodeThumbs {
    record Episode(String thumb, String title) {}

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private static final Map<String, Map<String, Episode>> CACHE = new ConcurrentHashMap<>();
    private static final java.util.Set<String> DONE = ConcurrentHashMap.newKeySet();
    private static final Pattern ANILIST_TITLE = Pattern.compile("^Episode\\s+(\\d+)\\s*(?:-\\s*(.*))?$");

    private EpisodeThumbs() {}

    /** Episode number → picture and title; empty while loading or when nobody has pictures for this release. */
    static Map<String, Episode> get(String hikkaSlug) {
        if (hikkaSlug == null || !hikkaSlug.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}")) return Map.of();
        var known = CACHE.get(hikkaSlug);
        if (known != null) return known;
        CACHE.put(hikkaSlug, Map.of());
        CompletableFuture.supplyAsync(() -> fetch(hikkaSlug)).thenAccept(episodes -> {
            if (!episodes.isEmpty()) CACHE.put(hikkaSlug, Map.copyOf(episodes));
            DONE.add(hikkaSlug);
        });
        return Map.of();
    }

    /** Whether the services have answered for this release (with pictures or without). */
    static boolean answered(String hikkaSlug) { return DONE.contains(hikkaSlug); }

    private static Map<String, Episode> fetch(String slug) {
        var episodes = new HashMap<String, Episode>();
        try {
            var hikka = getJson("https://api.hikka.io/anime/" + slug);
            if (hikka == null || !hikka.has("mal_id") || hikka.get("mal_id").isJsonNull()) return episodes;
            long mal = hikka.get("mal_id").getAsLong();
            anilist(mal, episodes);
            kitsu(mal, episodes);
        } catch (Exception ignored) {
            // whatever arrived is used; the cards fall back to the episode number
        }
        return episodes;
    }

    private static void anilist(long mal, Map<String, Episode> episodes) {
        try {
            var body = new JsonObject();
            body.addProperty("query", "{Media(idMal:" + mal + ",type:ANIME){streamingEpisodes{title thumbnail}}}");
            var request = HttpRequest.newBuilder(URI.create("https://graphql.anilist.co")).timeout(Duration.ofSeconds(12))
                    .header("Content-Type", "application/json").header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200 || response.body().length() > 2_000_000) return;
            var media = JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonObject("data").get("Media");
            if (media == null || !media.isJsonObject()) return;
            var list = media.getAsJsonObject().get("streamingEpisodes");
            if (list == null || !list.isJsonArray()) return;
            for (JsonElement element : list.getAsJsonArray()) {
                var episode = element.getAsJsonObject();
                var matcher = ANILIST_TITLE.matcher(text(episode, "title"));
                String thumb = text(episode, "thumbnail");
                if (!matcher.matches() || !safe(thumb)) continue;
                episodes.putIfAbsent(String.valueOf(Integer.parseInt(matcher.group(1))), new Episode(thumb, matcher.group(2) == null ? "" : matcher.group(2).trim()));
            }
        } catch (Exception ignored) { }
    }

    private static void kitsu(long mal, Map<String, Episode> episodes) {
        try {
            var mapping = getJson("https://kitsu.io/api/edge/mappings?filter%5BexternalSite%5D=myanimelist/anime&filter%5BexternalId%5D=" + mal + "&include=item");
            if (mapping == null || !mapping.has("data") || mapping.getAsJsonArray("data").isEmpty()) return;
            String id = mapping.getAsJsonArray("data").get(0).getAsJsonObject().getAsJsonObject("relationships")
                    .getAsJsonObject("item").getAsJsonObject("data").get("id").getAsString();
            if (!id.matches("[0-9]{1,10}")) return;
            for (int offset = 0; offset < 300; offset += 20) {
                var page = getJson("https://kitsu.io/api/edge/anime/" + URLEncoder.encode(id, StandardCharsets.UTF_8)
                        + "/episodes?page%5Blimit%5D=20&page%5Boffset%5D=" + offset + "&sort=number");
                if (page == null || !page.has("data")) return;
                var data = page.getAsJsonArray("data");
                for (JsonElement element : data) {
                    var attributes = element.getAsJsonObject().getAsJsonObject("attributes");
                    if (attributes == null || !attributes.has("number") || attributes.get("number").isJsonNull()) continue;
                    String number = String.valueOf(attributes.get("number").getAsInt());
                    String thumb = "";
                    var thumbnail = attributes.get("thumbnail");
                    if (thumbnail != null && thumbnail.isJsonObject()) thumb = text(thumbnail.getAsJsonObject(), "original");
                    String title = "";
                    var titles = attributes.get("titles");
                    if (titles != null && titles.isJsonObject()) title = first(titles.getAsJsonObject(), "en", "en_us", "en_jp");
                    if (title.isBlank()) title = text(attributes, "canonicalTitle");
                    var known = episodes.get(number);
                    if (known == null) { if (safe(thumb) || !title.isBlank()) episodes.put(number, new Episode(safe(thumb) ? thumb : "", title)); }
                    else if (known.title().isBlank() && !title.isBlank()) episodes.put(number, new Episode(known.thumb(), title));
                }
                if (data.size() < 20) return;
            }
        } catch (Exception ignored) { }
    }

    /** Only the two image hosts, over HTTPS (the picture loader checks the host again). */
    private static boolean safe(String url) {
        try {
            var uri = URI.create(url);
            return "https".equals(uri.getScheme()) && uri.getUserInfo() == null
                    && ("img1.ak.crunchyroll.com".equals(uri.getHost()) || "media.kitsu.app".equals(uri.getHost()) || "media.kitsu.io".equals(uri.getHost()));
        } catch (Exception e) { return false; }
    }

    private static JsonObject getJson(String url) throws Exception {
        var response = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(12)).header("Accept", "application/json").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200 || response.body().length() > 2_000_000) return null;
        var json = JsonParser.parseString(response.body());
        return json.isJsonObject() ? json.getAsJsonObject() : null;
    }

    private static String first(JsonObject object, String... keys) {
        for (String key : keys) { String value = text(object, key); if (!value.isBlank()) return value; }
        return "";
    }

    private static String text(JsonObject object, String key) {
        var value = object == null ? null : object.get(key);
        return value == null || value.isJsonNull() || !value.isJsonPrimitive() ? "" : value.getAsString();
    }
}
