import com.nestworld.video.ffmpeg.HlsVariants;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;

/** The second probe preserves VLC fallback when the Referer alone causes a 403. */
public final class HlsDenialCheck {
    public static void main(String[] args) throws Exception {
        HttpServer origin = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        origin.createContext("/denied.m3u8", exchange -> {
            exchange.sendResponseHeaders(403, -1);
            exchange.close();
        });
        origin.createContext("/referer.m3u8", exchange -> {
            exchange.sendResponseHeaders(exchange.getRequestHeaders().containsKey("Referer") ? 403 : 200, -1);
            exchange.close();
        });
        origin.start();
        try {
            String base = "http://127.0.0.1:" + origin.getAddress().getPort() + "/";
            try {
                HlsVariants.pickChoice(base + "denied.m3u8", 0, 0, "VLC/3.0.18 LibVLC/3.0.18", base);
                throw new AssertionError("HTTP 403 was not reported");
            } catch (HlsVariants.SourceUnavailableException expected) {
                if (expected.status() != 403) throw new AssertionError("wrong status");
            }
            var choice = HlsVariants.pickChoice(base + "referer.m3u8", 0, 0, "VLC/3.0.18 LibVLC/3.0.18", base);
            if (!choice.url().equals(base + "referer.m3u8")) throw new AssertionError("VLC fallback lost");
            System.out.println("HlsDenialCheck passed");
        } finally {
            origin.stop(0);
        }
    }
}
