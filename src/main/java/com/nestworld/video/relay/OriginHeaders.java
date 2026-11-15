package com.nestworld.video.relay;

import java.net.URI;
import java.util.Locale;

/** Request headers accepted by each media origin, shared by the decoder and both HLS caches. */
public final class OriginHeaders {
    private static final String DEFAULT_AGENT = "VLC/3.0.18 LibVLC/3.0.18";
    private static final String BROWSER_AGENT = "Mozilla/5.0";

    private OriginHeaders() {}

    public static String userAgentFor(String address) {
        try {
            String host = URI.create(address).getHost();
            if (host != null) {
                host = host.toLowerCase(Locale.ROOT);
                if (host.equals("ashdi.vip") || host.endsWith(".ashdi.vip")) return BROWSER_AGENT;
            }
        } catch (IllegalArgumentException ignored) { }
        return DEFAULT_AGENT;
    }
}
