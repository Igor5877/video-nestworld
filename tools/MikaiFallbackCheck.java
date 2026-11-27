package com.nestworld.video.integration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Run against compiled production classes and Gson; optional live player-response fixture argument. */
public final class MikaiFallbackCheck {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        var calls = new AtomicInteger();
        check(AniuaApiClient.withBackup(CompletableFuture.completedFuture("primary"), () -> {
            calls.incrementAndGet(); return CompletableFuture.completedFuture("backup");
        }).join().equals("primary") && calls.get() == 0, "healthy AniUA must not call Mikai");
        check(AniuaApiClient.withBackup(CompletableFuture.failedFuture(new IllegalStateException("HTTP 403")),
                () -> CompletableFuture.completedFuture("backup")).join().equals("backup"), "403 uses backup");
        check(AniuaApiClient.withBackup(CompletableFuture.failedFuture(new java.net.http.HttpTimeoutException("timeout")),
                () -> CompletableFuture.completedFuture("backup")).join().equals("backup"), "timeout uses backup");
        try {
            AniuaApiClient.withBackup(CompletableFuture.failedFuture(new IllegalStateException("HTTP 403")),
                    () -> CompletableFuture.failedFuture(new IllegalStateException("HTTP 429"))).join();
            throw new AssertionError("both failures were hidden");
        } catch (java.util.concurrent.CompletionException expected) {
            check(expected.getCause().getMessage().contains("403") && expected.getCause().getMessage().contains("429"),
                    "both provider errors remain visible");
        }
        String fixture = """
            {"ok":true,"result":{"anime":{"ids":{"hikka":"test-season-2"},"titles":{"ua":"Назва — сезон 2"}},
             "licensed":false,"releases":[{"kind":"voice","teams":[{"name":"Команда"}],
             "episodes":[{"number":1.5,"sources":[{"provider":"moon","embedUrl":"https://moonanime.art/x"},
              {"provider":"ashdi","embedUrl":"https://ashdi.vip/vod/123"}]}]},
             {"kind":"sub","teams":[{"name":"Команда"}],"episodes":[{"number":1,"sources":[
              {"provider":"ashdi","embedUrl":"https://ashdi.vip/vod/124"}]}]}]}}
            """;
        var normalized = MikaiApiClient.normalize("test-season-2", fixture);
        var category = AniuaApiClient.parse("test-season-2", normalized.toString(),
                Map.of("ashdi:123", "https://media.example.org/1.mp4"));
        check(category.getVideos().size() == 2, "unsupported provider excluded");
        check(category.getVideos().get(0).getEpisode().equals("1.5"), "fractional episode retained");
        check(category.getVideos().get(0).getUrl().endsWith("1.mp4"), "administrator override uses Ashdi id");
        check(!category.getVideos().get(0).getDub().equals(category.getVideos().get(1).getDub()), "subs and dub separate");
        for (String invalid : new String[]{fixture.replace("test-season-2", "other-season"),
                fixture.replace("\"licensed\":false", "\"licensed\":true")}) {
            try { MikaiApiClient.normalize("test-season-2", invalid); throw new AssertionError("invalid release accepted"); }
            catch (IllegalStateException expected) { }
        }
        System.out.println("PASS: primary preference, 403/timeout fallback, errors, season identity, episode and dub mapping");
        if (args.length > 0) {
            String slug = "cyberpunk-edgerunners-ii-4be229";
            var live = AniuaApiClient.loadEpisodes(slug).get(90, TimeUnit.SECONDS);
            long playable = live.getVideos().stream().filter(v -> v.getUrl() != null && !v.getUrl().isBlank()).count();
            check(playable > 0, "live backup returned no playable streams");
            check(live.getVideos().stream().anyMatch(v -> v.getDescription().startsWith("Mikai")), "backup attribution");
            System.out.println("LIVE PASS: " + live.getVideos().size() + " episodes, " + playable + " playable streams");
            if (args.length > 1) Files.writeString(Path.of(args[1]), live.getVideos().stream()
                    .filter(v -> v.getUrl() != null && !v.getUrl().isBlank()).findFirst().orElseThrow().getUrl());
        }
    }
}
