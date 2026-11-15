import com.nestworld.video.relay.RelayServer;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

/** Standalone regression: an origin HTTP 403 must reach the decoder through the relay unchanged. */
public final class RelayDenialCheck {
    public static void main(String[] args) throws Exception {
        HttpServer origin = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        origin.createContext("/denied.m3u8", exchange -> {
            exchange.sendResponseHeaders(403, -1);
            exchange.close();
        });
        origin.createContext("/ok.m3u8", exchange -> {
            byte[] body = "#EXTM3U\n#EXT-X-ENDLIST\n".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (var out = exchange.getResponseBody()) { out.write(body); }
        });
        origin.start();
        RelayServer relay = new RelayServer("127.0.0.1", 0, 16, 0, () -> true);
        try {
            relay.start();
            HttpClient client = HttpClient.newHttpClient();
            for (String path : new String[]{"denied.m3u8", "ok.m3u8"}) {
                String address = "http://127.0.0.1:" + origin.getAddress().getPort() + "/" + path;
                URI local = URI.create("http://127.0.0.1:" + relay.port() + relay.pathFor(address));
                var response = client.send(HttpRequest.newBuilder(local).GET().build(), HttpResponse.BodyHandlers.ofString());
                int expected = path.startsWith("denied") ? 403 : 200;
                if (response.statusCode() != expected) throw new AssertionError(path + ": expected " + expected + ", got " + response.statusCode());
                if (expected == 200 && !response.body().startsWith("#EXTM3U")) throw new AssertionError("playlist lost");
            }
            System.out.println("RelayDenialCheck passed");
        } finally {
            relay.stop();
            origin.stop(0);
        }
    }
}
