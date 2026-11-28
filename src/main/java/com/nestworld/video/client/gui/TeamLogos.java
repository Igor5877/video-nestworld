package com.nestworld.video.client.gui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dubbing teams of a release with their logos, from Mikai's public player API (keyed by the Hikka slug). AniUA names its
 * teams loosely ("Glass Moon (GM)", "InariDUB", "субтитри | Робота Голосом"), so a team is matched by a normalised name,
 * or by its Mikai slug, which is a transliteration of the name. Fetched on the client, once per release and session.
 */
final class TeamLogos {
    /** {@code added}: when each episode (by number) appeared in this team's release. */
    record Team(String name, String slug, String logo, boolean sub, boolean collab, int episodes, String updated, Map<String, java.time.Instant> added) {}

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    /** An empty list: requested and nothing (yet, or the request failed). */
    private static final Map<String, List<Team>> CACHE = new ConcurrentHashMap<>();

    private TeamLogos() {}

    /** The teams of the release, or an empty list while they load or when Mikai does not know it. */
    static List<Team> get(String hikkaSlug) {
        if (hikkaSlug == null || !hikkaSlug.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}")) return List.of();
        var known = CACHE.get(hikkaSlug);
        if (known != null) return known;
        CACHE.put(hikkaSlug, List.of());
        CompletableFuture.supplyAsync(() -> fetch(hikkaSlug)).thenAccept(teams -> { if (!teams.isEmpty()) CACHE.put(hikkaSlug, teams); });
        return List.of();
    }

    /** The team named by an AniUA/Mikai dubbing label, or null. Collaborations ("A + B") match their first team. */
    static Team match(List<Team> teams, String dub) {
        if (teams.isEmpty() || dub == null) return null;
        String first = dub.contains("+") ? dub.substring(0, dub.indexOf('+')) : dub;
        String key = normalise(first);
        if (key.isEmpty()) return null;
        boolean sub = isSub(dub);
        Team best = null;
        for (Team t : teams) {
            String name = normalise(t.name()), slug = t.slug().replaceAll("[^a-z0-9]", "");
            boolean hit = name.equals(key) || slug.equals(key) || slug.equals(translit(key))
                    || key.length() >= 4 && (name.startsWith(key) || key.startsWith(name) && name.length() >= 4);
            if (hit && (best == null || t.sub() == sub)) best = t;
        }
        return best;
    }

    static boolean isSub(String dub) {
        String lower = dub == null ? "" : dub.toLowerCase(Locale.ROOT);
        return lower.contains("субтитр") || lower.matches(".*\\bsub\\b.*");
    }

    /** Lower case letters and digits only, without the words AniUA adds around a team's name. */
    static String normalise(String name) {
        String s = name.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)", " ").replace("субтитри", " ")
                .replaceAll("\\b(sub|dub)\\b", " ").replaceAll("(dub|sub)$", "");
        return s.replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static final String UA = "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя", LAT[] = {"a", "b", "v", "h", "g", "d", "e", "ie", "zh", "z", "y", "i", "i", "i",
            "k", "l", "m", "n", "o", "p", "r", "s", "t", "u", "f", "kh", "ts", "ch", "sh", "shch", "", "iu", "ia"};
    /** Ukrainian national transliteration, as Mikai uses for its slugs ("Робота Голосом" -> robotaholosom). */
    static String translit(String s) {
        var out = new StringBuilder();
        for (char c : s.toCharArray()) { int i = UA.indexOf(c); out.append(i >= 0 ? LAT[i] : String.valueOf(c)); }
        return out.toString();
    }

    private static List<Team> fetch(String slug) {
        try {
            var request = HttpRequest.newBuilder(URI.create("https://api.mikai.me/public/v1/anime/hikka:" + slug + "/player"))
                    .timeout(Duration.ofSeconds(12)).header("Accept", "application/json").GET().build();
            var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200 || response.body().length() > 2_000_000) return List.of();
            var root = JsonParser.parseString(response.body()).getAsJsonObject();
            if (!root.has("ok") || !root.get("ok").getAsBoolean() || !root.has("result")) return List.of();
            var teams = new ArrayList<Team>();
            for (var releaseValue : root.getAsJsonObject("result").getAsJsonArray("releases")) {
                var release = releaseValue.getAsJsonObject();
                boolean sub = "sub".equals(text(release, "kind")), collab = release.has("isCollab") && release.get("isCollab").getAsBoolean();
                int episodes = release.has("episodesCount") && !release.get("episodesCount").isJsonNull() ? release.get("episodesCount").getAsInt() : 0;
                String updated = text(release, "updatedAt");
                var added = new java.util.HashMap<String, java.time.Instant>();
                if (release.has("episodes") && release.get("episodes").isJsonArray())
                    for (var episodeValue : release.getAsJsonArray("episodes")) {
                        var episode = episodeValue.getAsJsonObject();
                        try { added.put(text(episode, "number"), java.time.Instant.parse(text(episode, "addedAt"))); } catch (Exception ignored) { }
                    }
                for (var teamValue : release.getAsJsonArray("teams")) {
                    var team = teamValue.getAsJsonObject();
                    teams.add(new Team(text(team, "name"), text(team, "slug").toLowerCase(Locale.ROOT), logo(team), sub, collab, episodes,
                            updated.length() >= 10 ? updated.substring(8, 10) + "." + updated.substring(5, 7) + "." + updated.substring(2, 4) : "", Map.copyOf(added)));
                }
            }
            return teams;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** The medium JPEG avatar: ImageIO reads JPEG, not WebP. Only Mikai's image host. */
    private static String logo(JsonObject team) {
        try {
            var avatar = team.getAsJsonObject("avatar");
            var size = avatar.has("medium") ? avatar.getAsJsonObject("medium") : avatar.getAsJsonObject("big");
            String url = text(size, "jpg");
            URI uri = URI.create(url);
            return "https".equals(uri.getScheme()) && "images.mikai.me".equals(uri.getHost()) ? url : "";
        } catch (Exception e) { return ""; }
    }

    private static String text(JsonObject object, String key) {
        var value = object == null ? null : object.get(key);
        return value == null || value.isJsonNull() || !value.isJsonPrimitive() ? "" : value.getAsString();
    }
}
