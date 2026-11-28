package com.nestworld.video.client.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.nestworld.video.integration.HikkaCatalogClient.Title;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * More about the dubbing teams, for their cards and the release panel: AniUA's list of teams (a "verified" mark, a logo
 * for teams Mikai has none for, other spellings of the name), Mikai's team page (description, links, how many anime,
 * views) and the anime a team has voiced (from Mikai, with Hikka slugs). Client side; each piece once per session.
 */
final class TeamDirectory {
    record AniuaTeam(String name, List<String> names, String logo, boolean verified, String telegram) {}
    record Details(String description, Map<String, String> links, int animeCount, long views, long views30) {}

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private static volatile List<AniuaTeam> aniua;
    private static volatile boolean aniuaRequested;
    private static final Map<String, Details> DETAILS = new ConcurrentHashMap<>();
    private static final Map<String, CompletableFuture<List<Title>>> ANIME = new ConcurrentHashMap<>();
    private static final Details NONE = new Details("", Map.of(), 0, 0, 0);

    private TeamDirectory() {}

    /** AniUA's entry for a dubbing label ("InariDUB", "Glass Moon (GM)"), by its name or one of its other names; null if unknown or not loaded yet. */
    static AniuaTeam aniuaFor(String dub) {
        var teams = aniua;
        if (teams == null) {
            if (!aniuaRequested) { aniuaRequested = true; CompletableFuture.runAsync(TeamDirectory::loadAniua); }
            return null;
        }
        if (dub == null) return null;
        String key = TeamLogos.normalise(dub.contains("+") ? dub.substring(0, dub.indexOf('+')) : dub);
        if (key.isEmpty()) return null;
        AniuaTeam prefix = null;
        for (var team : teams)
            for (String name : team.names()) {
                String n = TeamLogos.normalise(name);
                if (n.equals(key)) return team;
                if (prefix == null && key.length() >= 4 && n.length() >= 4 && (n.startsWith(key) || key.startsWith(n))) prefix = team;
            }
        return prefix;
    }

    /** Mikai's page of a team (by its Mikai slug); empty while it loads. */
    static Details details(String mikaiSlug) {
        if (mikaiSlug == null || !mikaiSlug.matches("[a-z0-9][a-z0-9-]{0,99}")) return NONE;
        var known = DETAILS.get(mikaiSlug);
        if (known != null) return known;
        DETAILS.put(mikaiSlug, NONE);
        CompletableFuture.supplyAsync(() -> loadDetails(mikaiSlug)).thenAccept(d -> { if (d != null) DETAILS.put(mikaiSlug, d); });
        return NONE;
    }

    /** Every anime the team has voiced or subtitled (up to 300), as search results; 18+ titles are left out. */
    static CompletableFuture<List<Title>> anime(String mikaiSlug) {
        if (mikaiSlug == null || !mikaiSlug.matches("[a-z0-9][a-z0-9-]{0,99}")) return CompletableFuture.completedFuture(List.of());
        return ANIME.computeIfAbsent(mikaiSlug, slug -> CompletableFuture.supplyAsync(() -> loadAnime(slug)));
    }

    private static void loadAniua() {
        try {
            var root = get("https://api.aniua.app/v1/teams", 25);
            if (root == null || !root.isJsonArray()) { aniuaRequested = false; return; }
            var teams = new ArrayList<AniuaTeam>();
            for (JsonElement element : root.getAsJsonArray()) {
                var o = element.getAsJsonObject();
                var names = new ArrayList<String>();
                names.add(text(o, "name"));
                if (o.has("alt_names") && o.get("alt_names").isJsonArray())
                    for (JsonElement alt : o.getAsJsonArray("alt_names")) if (alt.isJsonPrimitive()) names.add(alt.getAsString());
                String logo = text(o, "logo");
                teams.add(new AniuaTeam(text(o, "name"), List.copyOf(names), https(logo, "res.cloudinary.com") ? logo : "",
                        o.has("is_verified") && !o.get("is_verified").isJsonNull() && o.get("is_verified").getAsBoolean(), text(o, "telegram")));
            }
            aniua = List.copyOf(teams);
        } catch (Exception e) {
            aniuaRequested = false;   // try again on a later frame
        }
    }

    private static Details loadDetails(String slug) {
        try {
            var root = get("https://api.mikai.me/public/v1/teams/" + slug, 12);
            if (root == null || !root.isJsonObject() || !root.getAsJsonObject().has("result")) return null;
            var o = root.getAsJsonObject().getAsJsonObject("result");
            var links = new LinkedHashMap<String, String>();
            if (o.has("links") && o.get("links").isJsonObject()) {
                var l = o.getAsJsonObject("links");
                for (String[] kind : new String[][]{{"telegram", "Telegram"}, {"youtube", "YouTube"}, {"instagram", "Instagram"},
                        {"tiktok", "TikTok"}, {"discord", "Discord"}, {"buymeacoffee", "Підтримати"}, {"monobank", "Підтримати"}, {"patreon", "Підтримати"}}) {
                    String url = text(l, kind[0]);
                    if (url.startsWith("https://") && !links.containsKey(kind[1])) links.put(kind[1], url);
                }
            }
            long views = 0, views30 = 0;
            if (o.has("views") && o.get("views").isJsonObject()) {
                var v = o.getAsJsonObject("views");
                views = (long) number(v, "total"); views30 = (long) number(v, "last30Days");
            }
            return new Details(ReleaseInfo.clean(text(o, "description")), Map.copyOf(links), (int) number(o, "animeCount"), views, views30);
        } catch (Exception e) { return null; }
    }

    private static List<Title> loadAnime(String slug) {
        var titles = new ArrayList<Title>();
        try {
            for (int page = 1; page <= 15 && titles.size() < 300; page++) {
                var root = get("https://api.mikai.me/public/v1/teams/" + slug + "/anime?page=" + page + "&limit=20", 12);
                if (root == null || !root.isJsonObject()) break;
                var o = root.getAsJsonObject();
                if (!o.has("result") || !o.get("result").isJsonArray()) break;
                for (JsonElement element : o.getAsJsonArray("result")) {
                    var a = element.getAsJsonObject();
                    if (a.has("isAdult") && !a.get("isAdult").isJsonNull() && a.get("isAdult").getAsBoolean()) continue;
                    String hikka = a.has("ids") ? text(a.getAsJsonObject("ids"), "hikka") : "";
                    if (!hikka.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}")) continue;
                    var titlesObj = a.has("titles") ? a.getAsJsonObject("titles") : null;
                    String title = titlesObj == null ? hikka : !text(titlesObj, "ua").isBlank() ? text(titlesObj, "ua") : text(titlesObj, "english");
                    String poster = "";
                    try { poster = text(a.getAsJsonObject("images").getAsJsonObject("poster").getAsJsonObject("medium"), "jpg"); } catch (Exception ignored) { }
                    titles.add(new Title(hikka, title, a.has("year") && !a.get("year").isJsonNull() ? a.get("year").getAsString() : "",
                            text(a, "format"), https(poster, "images.mikai.me") ? poster : ""));
                }
                if (number(o, "pages") <= page) break;
            }
        } catch (Exception ignored) { }
        return List.copyOf(titles);
    }

    private static boolean https(String url, String host) {
        try { var uri = URI.create(url); return "https".equals(uri.getScheme()) && host.equals(uri.getHost()) && uri.getUserInfo() == null; }
        catch (Exception e) { return false; }
    }

    private static final Map<String, Boolean> HAS_EPISODES = new ConcurrentHashMap<>();
    /** Whether AniUA has any episode of this release; null while it is being asked (once per session). */
    static Boolean hasEpisodes(String hikkaSlug) {
        if (hikkaSlug == null || !hikkaSlug.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}")) return null;
        if (HAS_EPISODES.containsKey(hikkaSlug)) return HAS_EPISODES.get(hikkaSlug);
        HAS_EPISODES.put(hikkaSlug, Boolean.TRUE);   // placeholder: not marked while it loads
        CompletableFuture.runAsync(() -> {
            try {
                var root = get("https://api.aniua.app/v1/episodes?slug=" + hikkaSlug, 12);
                if (root != null && root.isJsonObject()) HAS_EPISODES.put(hikkaSlug, number(root.getAsJsonObject(), "total") > 0);
            } catch (Exception ignored) { }
        });
        return null;
    }

    /**
     * A random anime (Mikai's dice) that AniUA has episodes of, as its Hikka slug; null when a few throws found none.
     * Adult titles are thrown again.
     */
    static CompletableFuture<String> random() {
        return CompletableFuture.supplyAsync(() -> {
            for (int attempt = 0; attempt < 8; attempt++) {
                try {
                    var root = get("https://api.mikai.me/public/v1/anime/random", 10);
                    if (root == null || !root.isJsonObject() || !root.getAsJsonObject().has("result")) continue;
                    var a = root.getAsJsonObject().getAsJsonObject("result");
                    if (a.has("isAdult") && !a.get("isAdult").isJsonNull() && a.get("isAdult").getAsBoolean()) continue;
                    String hikka = a.has("ids") ? text(a.getAsJsonObject("ids"), "hikka") : "";
                    if (!hikka.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}")) continue;
                    var episodes = get("https://api.aniua.app/v1/episodes?slug=" + hikka, 10);
                    if (episodes != null && episodes.isJsonObject() && number(episodes.getAsJsonObject(), "total") > 0) return hikka;
                } catch (Exception ignored) { }
            }
            return null;
        });
    }

    private static JsonElement get(String url, int seconds) throws Exception {
        var response = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(seconds)).header("Accept", "application/json").GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200 || response.body().length() > 4_000_000) return null;
        return JsonParser.parseString(response.body());
    }

    private static double number(JsonObject o, String key) {
        var v = o.get(key);
        try { return v == null || v.isJsonNull() ? 0 : v.getAsDouble(); } catch (Exception e) { return 0; }
    }

    private static String text(JsonObject o, String key) {
        var v = o == null ? null : o.get(key);
        return v == null || v.isJsonNull() || !v.isJsonPrimitive() ? "" : v.getAsString();
    }
}
