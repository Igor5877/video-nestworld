package com.nestworld.video.integration;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Search returns choices. Only the player decides which release to load. */
public final class HikkaCatalogClient {
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private static final long SEARCH_TTL_NANOS = Duration.ofMinutes(5).toNanos();
    private static final long DETAIL_TTL_NANOS = Duration.ofMinutes(15).toNanos();
    private static final int MAX_CACHE_ENTRIES = 256;
    private record CachedJson(long expiresAt, JsonObject body) {}
    private static final ConcurrentHashMap<String, CachedJson> CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, CompletableFuture<JsonObject>> IN_FLIGHT = new ConcurrentHashMap<>();
    public record Title(String slug, String title, String year, String type, String poster, String rating) {
        public Title(String slug, String title, String year, String type, String poster) { this(slug, title, year, type, poster, ""); }
        public String label() { return title + (year.isBlank() ? "" : " (" + year + ")"); }
        public String seasonLabel() {
            var matcher = java.util.regex.Pattern.compile("(?iu)(\\d+)\\s*(?:сезон|season)|(?:сезон|season)[ -]*(\\d+)").matcher(title + " " + slug);
            if (matcher.find()) return "Сезон " + (matcher.group(1) == null ? matcher.group(2) : matcher.group(1));
            if (type.equalsIgnoreCase("movie")) return "Фільм";
            // Hikka's calendar season is NOT the series season number.
            return "Окремий реліз";
        }
    }
    /** Hikka answers 400 "anime:no_franchise" for a title that has no related seasons: not an error for us. */
    private static final class NoFranchise extends IllegalStateException { NoFranchise() { super("no franchise"); } }
    private HikkaCatalogClient() {}
    public static CompletableFuture<List<Title>> searchTitles(String input) {
        String query = input == null ? "" : input.trim();
        if (query.length() < 2 || query.length() > 120) return CompletableFuture.failedFuture(
                new IllegalArgumentException("Введи від 2 до 120 символів назви"));
        if (query.matches("[a-z0-9_-]+-[a-f0-9]{6}")) return detail(query).thenApply(List::of);
        JsonObject payload = new JsonObject(); payload.addProperty("query", query);
        var request = HttpRequest.newBuilder(URI.create("https://api.hikka.io/anime?size=50"))
                .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
        return jsonCached("search:" + normalize(query), request, SEARCH_TTL_NANOS).thenApply(root -> {
            var titles = new ArrayList<>(parseSearch(root));
            String needle = normalize(query);
            titles.sort(Comparator.comparingInt((Title t) -> {
                String haystack = normalize(t.title());
                return haystack.equals(needle) ? 0 : haystack.startsWith(needle) ? 1 : haystack.contains(needle) ? 2 : 3;
            }));
            return titles;
        });
    }
    static List<Title> parseSearch(JsonObject root) {
        if (!root.has("list") || !root.get("list").isJsonArray()) throw new IllegalStateException("Некоректна відповідь пошуку");
        List<Title> titles = new ArrayList<>();
        for (var entry : root.getAsJsonArray("list")) {
            if (!entry.isJsonObject()) continue;
            var item = parseTitle(entry.getAsJsonObject());
            if (item.slug().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}")) titles.add(item);
            if (titles.size() == 50) break;
        }
        return titles;
    }
    public static CompletableFuture<Title> detail(String slug) {
        if (slug == null || !slug.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}"))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Некоректна назва релізу"));
        return jsonCached("detail:" + slug, HttpRequest.newBuilder(URI.create("https://api.hikka.io/anime/" + slug))
                .timeout(Duration.ofSeconds(20)).GET().build(), DETAIL_TTL_NANOS).thenApply(HikkaCatalogClient::parseTitle);
    }
    public static CompletableFuture<List<Title>> seasons(String slug) {
        if (slug == null || !slug.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,299}"))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Некоректна назва релізу"));
        return jsonCached("franchise:" + slug, HttpRequest.newBuilder(URI.create("https://api.hikka.io/anime/" + slug + "/franchise?size=50"))
                .timeout(Duration.ofSeconds(20)).GET().build(), DETAIL_TTL_NANOS).<List<Title>>thenApply(root -> {
                    var titles = new ArrayList<>(parseSearch(root));
                    titles.sort(Comparator.comparing((Title t) -> t.year().isBlank() ? "9999" : t.year()).thenComparing(Title::title));
                    return titles;
                }).exceptionallyCompose(error -> {
                    Throwable cause = error instanceof java.util.concurrent.CompletionException && error.getCause() != null ? error.getCause() : error;
                    if (!(cause instanceof NoFranchise)) return CompletableFuture.<List<Title>>failedFuture(cause);
                    return detail(slug).thenApply(title -> List.of(title));
                });
    }

    /**
     * Recommendations without a query. "ongoing": everything airing now, best rated first (Hikka lists about 300);
     * "top": the best rated ever; "new": this season and the one before, most watched first. Only TV series, ONA and
     * films (no trailers, music videos or specials); 18+ titles are left out.
     */
    public static CompletableFuture<List<Title>> popular(String mode, List<String> hiddenRatings) {
        var bodies = new ArrayList<JsonObject>();
        int pages;
        switch (mode) {
            case "ongoing" -> { bodies.add(filter(new String[]{"ongoing"}, "score:desc")); pages = 3; }
            case "top" -> { bodies.add(filter(null, "score:desc")); pages = 2; }
            case "new" -> {
                var today = java.time.LocalDate.now();
                String[] seasons = {"winter", "spring", "summer", "fall"};
                int index = (today.getMonthValue() - 1) / 3, year = today.getYear();
                for (int back = 0; back < 2; back++) {   // this season, then the previous one (fall of last year after winter)
                    int i = index - back, y = year;
                    if (i < 0) { i += 4; y--; }
                    var body = filter(new String[]{"ongoing", "finished"}, "scored_by:desc");
                    var season = new JsonArray(); season.add(seasons[i]); body.add("season", season);
                    var years = new JsonArray(); years.add(y); years.add(y); body.add("years", years);
                    bodies.add(body);
                }
                pages = 1;
            }
            default -> { return CompletableFuture.failedFuture(new IllegalArgumentException("Невідомий розділ рекомендацій")); }
        }
        var requests = new ArrayList<CompletableFuture<JsonObject>>();
        for (int b = 0; b < bodies.size(); b++)
            for (int page = 1; page <= pages; page++) {
                var request = HttpRequest.newBuilder(URI.create("https://api.hikka.io/anime?size=100&page=" + page))
                        .timeout(Duration.ofSeconds(20)).header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(bodies.get(b).toString())).build();
                // A page past the end answers with an empty list; a failed page just leaves its titles out.
                requests.add(jsonCached("popular:" + mode + ":" + b + ":" + page, request, DETAIL_TTL_NANOS).exceptionally(e -> new JsonObject()));
            }
        return CompletableFuture.allOf(requests.toArray(CompletableFuture[]::new)).thenApply(ignored -> {
            var titles = new ArrayList<Title>();
            var seen = new java.util.HashSet<String>();
            for (var future : requests) {
                var root = future.join();
                if (!root.has("list")) continue;
                for (Title title : parseSearch(root))
                    if (!hiddenRatings.contains(title.rating().toLowerCase(Locale.ROOT)) && seen.add(title.slug()) && titles.size() < 300) titles.add(title);
            }
            if (titles.isEmpty()) throw new IllegalStateException("Hikka не повернула рекомендацій");
            return (List<Title>) titles;
        });
    }
    private static JsonObject filter(String[] status, String order) {
        var body = new JsonObject();
        if (status != null) { var array = new JsonArray(); for (String s : status) array.add(s); body.add("status", array); }
        var types = new JsonArray(); for (String t : new String[]{"tv", "ona", "movie"}) types.add(t); body.add("media_type", types);
        var sort = new JsonArray(); sort.add(order); body.add("sort", sort);
        return body;
    }

    /** Clear remote metadata after a manual refresh or provider change. */
    public static void clearCache() { CACHE.clear(); }

    private static CompletableFuture<JsonObject> jsonCached(String key, HttpRequest request, long ttlNanos) {
        long now = System.nanoTime();
        CachedJson cached = CACHE.get(key);
        if (cached != null && cached.expiresAt() > now) return CompletableFuture.completedFuture(cached.body().deepCopy());
        CompletableFuture<JsonObject> shared = IN_FLIGHT.computeIfAbsent(key, ignored -> json(request).thenApply(body -> {
                if (CACHE.size() >= MAX_CACHE_ENTRIES)
                    CACHE.entrySet().removeIf(entry -> entry.getValue().expiresAt() <= System.nanoTime());
                if (CACHE.size() >= MAX_CACHE_ENTRIES) {
                    var iterator = CACHE.keySet().iterator();
                    if (iterator.hasNext()) CACHE.remove(iterator.next());
                }
                CACHE.put(key, new CachedJson(System.nanoTime() + ttlNanos, body.deepCopy()));
                return body;
            }));
        CompletableFuture<JsonObject> owned = shared;
        shared.whenComplete((ignored, error) -> IN_FLIGHT.remove(key, owned));
        return shared.thenApply(JsonObject::deepCopy);
    }
    public static CompletableFuture<String> resolve(String input) {
        return searchTitles(input).thenApply(titles -> {
            if (titles.size() == 1) return titles.get(0).slug();
            for (Title title : titles) if (title.title().equalsIgnoreCase(input.trim()) || title.slug().equalsIgnoreCase(input.trim())) return title.slug();
            throw new IllegalArgumentException(titles.isEmpty() ? "Аніме не знайдено" : "Є кілька збігів. Вибери аніме у меню екрана.");
        });
    }
    private static CompletableFuture<JsonObject> json(HttpRequest request) {
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
            if (response.statusCode() == 400 && response.body().contains("no_franchise")) throw new NoFranchise();
            if (response.statusCode() != 200) throw new IllegalStateException("Hikka HTTP " + response.statusCode());
            if (response.body().length() > 2_000_000) throw new IllegalStateException("Завелика відповідь Hikka");
            return JsonParser.parseString(response.body()).getAsJsonObject();
        });
    }
    private static Title parseTitle(JsonObject obj) {
        var clean = (java.util.function.BiFunction<String, Integer, String>) com.nestworld.video.security.MediaChecks::cleanText;
        return new Title(first(obj,"slug"), clean.apply(first(obj,"title_ua","title_en","title_ja","slug"), 200),
                clean.apply(first(obj,"year"), 8), clean.apply(first(obj,"media_type"), 16), first(obj,"image"), clean.apply(first(obj,"rating"), 16));
    }
    private static String normalize(String value) { return value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", ""); }
    private static String first(JsonObject obj, String... keys) {
        for (String key : keys) { var v = obj.get(key); if (v != null && v.isJsonPrimitive() && !v.getAsString().isBlank()) return v.getAsString(); }
        return "";
    }
}
