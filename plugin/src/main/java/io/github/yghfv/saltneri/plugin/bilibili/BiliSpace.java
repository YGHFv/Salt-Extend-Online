package io.github.yghfv.saltneri.plugin.bilibili;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

/** A Bilibili user space URL. Only direct HTTPS/HTTP space links are accepted; no redirects or short links. */
public record BiliSpace(long mid) {
    private static final String MID = "[1-9][0-9]{0,17}";
    private static final Set<String> HOSTS = Set.of("www.bilibili.com", "bilibili.com", "m.bilibili.com", "space.bilibili.com");

    public BiliSpace {
        if (mid <= 0) throw invalid();
    }

    public static BiliSpace parse(String input) {
        if (input == null || input.length() > 4096) throw invalid();
        String text = input.trim();
        try {
            URI uri = URI.create(text);
            String host = uri.getHost();
            String path = uri.getRawPath();
            if (host == null || path == null || !HOSTS.contains(host.toLowerCase(Locale.ROOT))
                    || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getPort() != -1 || uri.getRawUserInfo() != null || uri.getRawFragment() != null) throw invalid();
            String mid;
            if (host.equalsIgnoreCase("space.bilibili.com")) {
                if (!path.matches("/" + MID + "/?")) throw invalid();
                mid = path.split("/")[1];
            } else if (path.matches("/space/" + MID + "/?")) {
                mid = path.split("/")[2];
            } else throw invalid();
            return new BiliSpace(Long.parseLong(mid));
        } catch (IllegalArgumentException failure) { throw invalid(); }
    }

    public String id() { return "space:" + mid; }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Use a Bilibili space URL such as https://m.bilibili.com/space/396194"); }
}
