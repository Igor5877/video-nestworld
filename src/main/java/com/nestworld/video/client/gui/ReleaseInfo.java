package com.nestworld.video.client.gui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** The release panel's details from Hikka: Ukrainian synopsis, age rating, score, episode length, status. Client side, once per release. */
final class ReleaseInfo {
    record Info(String synopsis, String age, double score, long votes, int minutes, String status, long start, boolean loaded) {
        /** Not out yet: Hikka calls it announced, or its first episode is still ahead. */
        boolean upcoming() { return "Анонс".equals(status) || start > System.currentTimeMillis() / 1000; }
        /** "4 жовтня 2027", or "Скоро" while there is no date. */
        String premiere() {
            if (start <= 0) return "Скоро";
            var date = java.time.Instant.ofEpochSecond(start).atZone(java.time.ZoneOffset.UTC).toLocalDate();
            return date.getDayOfMonth() + " " + MONTHS[date.getMonthValue() - 1] + " " + date.getYear();
        }
    }
    private static final String[] MONTHS = {"січня", "лютого", "березня", "квітня", "травня", "червня", "липня", "серпня", "вересня", "жовтня", "листопада", "грудня"};

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private static final Info NONE = new Info("", "", 0, 0, 0, "", 0, false);
    private static final Map<String, Info> CACHE = new ConcurrentHashMap<>();

    private ReleaseInfo() {}

    /** The details, or empty ones while they load or when Hikka does not know the release. */
    static Info get(String hikkaSlug) {
        if (hikkaSlug == null || !hikkaSlug.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}")) return NONE;
        var known = CACHE.get(hikkaSlug);
        if (known != null) return known;
        CACHE.put(hikkaSlug, NONE);
        CompletableFuture.supplyAsync(() -> fetch(hikkaSlug)).thenAccept(info -> { if (info != null) CACHE.put(hikkaSlug, info); });
        return NONE;
    }

    private static Info fetch(String slug) {
        try {
            var response = HTTP.send(HttpRequest.newBuilder(URI.create("https://api.hikka.io/anime/" + slug)).timeout(Duration.ofSeconds(12))
                    .header("Accept", "application/json").GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200 || response.body().length() > 2_000_000) return null;
            JsonObject o = JsonParser.parseString(response.body()).getAsJsonObject();
            String synopsis = text(o, "synopsis_ua");
            return new Info(clean(synopsis), age(text(o, "rating")), number(o, "score"), (long) number(o, "scored_by"),
                    (int) number(o, "duration"), switch (text(o, "status")) {
                        case "ongoing" -> "Виходить";
                        case "finished" -> "Завершено";
                        case "announced" -> "Анонс";
                        default -> "";
                    }, (long) number(o, "start_date"), true);
        } catch (Exception e) {
            return null;
        }
    }

    /** Hikka's ratings as the usual age marks. */
    private static String age(String rating) {
        return switch (rating) {
            case "g" -> "0+";
            case "pg" -> "7+";
            case "pg_13" -> "13+";
            case "r" -> "16+";
            case "r_plus", "rx" -> "18+";
            default -> "";
        };
    }

    /** The synopsis is Markdown: keep the text of links, drop emphasis marks and invisible characters. */
    static String clean(String markdown) {
        return markdown.replaceAll("\\[([^\\]]*)]\\([^)]*\\)", "$1").replaceAll("[*_`#>]+", "")
                .replaceAll("[\\u200B-\\u200D\\uFEFF]", "").replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").trim();
    }

    private static double number(JsonObject o, String key) {
        var v = o.get(key);
        try { return v == null || v.isJsonNull() ? 0 : v.getAsDouble(); } catch (Exception e) { return 0; }
    }

    private static String text(JsonObject o, String key) {
        var v = o.get(key);
        return v == null || v.isJsonNull() || !v.isJsonPrimitive() ? "" : v.getAsString();
    }
}
