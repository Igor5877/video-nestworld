package com.nestworld.video.client.gui;

import com.nestworld.video.network.Networking;
import com.nestworld.video.network.PacketFrameRequest;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Episode pictures the server took from the episodes themselves (for releases no picture service knows). Kept as the
 * small JPEGs they arrive as; turned into textures through the poster cache, and again if the cache let one go.
 */
public final class EpisodeFrameStore {
    private static final Map<String, byte[]> FRAMES = new ConcurrentHashMap<>();
    private static final Set<String> ASKED = ConcurrentHashMap.newKeySet();

    private EpisodeFrameStore() {}

    /** Render thread: a picture arrived. */
    public static void accept(String slug, String number, byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0 || jpeg.length > 32_000) return;
        FRAMES.put(key(slug, number), jpeg);
    }

    /** The picture's key for the poster cache, or "" when the server has not sent one (yet). */
    static String picture(String slug, String number) {
        String key = key(slug, number);
        byte[] jpeg = FRAMES.get(key);
        if (jpeg == null) return "";
        if (PosterCache.get(key) == null) {
            try { var image = ImageIO.read(new ByteArrayInputStream(jpeg)); if (image != null) PosterCache.put(key, image); }
            catch (Exception e) { FRAMES.remove(key); return ""; }
        }
        return key;
    }

    /** Asks the server for the pictures of these episodes, each once per session. */
    static void ask(String slug, List<String> numbers) {
        var missing = numbers.stream().filter(n -> !FRAMES.containsKey(key(slug, n)) && ASKED.add(key(slug, n))).limit(100).toList();
        if (!missing.isEmpty()) Networking.INSTANCE.sendToServer(new PacketFrameRequest(slug, missing));
    }

    private static String key(String slug, String number) { return "frame:" + slug + "/" + number; }
}
