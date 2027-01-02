package io.github.yghfv.saltneri.plugin.library;

import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import java.net.URI;
import java.util.Set;
import java.util.regex.Pattern;

/** Public image hosts only. Audio URLs, arbitrary hosts and credential-bearing queries are excluded. */
public final class CoverSource {
    private static final Pattern IMAGE_PATH = Pattern.compile("/[A-Za-z0-9/_.@%=-]+");
    private CoverSource() { }
    /** Ask the image CDN to resize before decoding; NetEase originals can exceed decoder limits. */
    public static URI thumbnail(URI source,int edge) {
        if(edge<1 || edge>1024) throw new IllegalArgumentException("Invalid thumbnail edge");
        URI original=original(source);if(original==null)return null;
        if(platformFor(original.getHost())==AccountPlatform.BILIBILI)return URI.create(original+"@"+edge+"w.webp");
        return neteaseSize(original,edge);
    }
    /** Playback retains the canonical image identity while bounding NetEase's downloaded dimensions. */
    public static URI playback(URI source) {
        URI original=original(source);
        return original==null?null:neteaseSize(original,1024);
    }
    private static URI neteaseSize(URI original,int edge) {
        return platformFor(original.getHost())==AccountPlatform.NETEASE
                ? URI.create(original+"?param="+edge+"y"+edge):original;
    }
    /** Remove only known CDN thumbnail transforms; never pass through arbitrary query parameters. */
    public static URI original(URI source) {
        if (source == null || source.toString().length() > 2048) return null;
        return normalize(source, platformFor(source.getHost()));
    }
    private static AccountPlatform platformFor(String host) {
        return switch (host) {
            case null -> null;
            case "i0.hdslb.com", "i1.hdslb.com", "i2.hdslb.com", "i3.hdslb.com",
                    "i0.biliimg.com", "i1.biliimg.com", "i2.biliimg.com" -> AccountPlatform.BILIBILI;
            case "p1.music.126.net", "p2.music.126.net", "p3.music.126.net", "p4.music.126.net" -> AccountPlatform.NETEASE;
            case "imge.kugou.com", "singerimg.kugou.com", "imgessl.kugou.com", "c1.kgimg.com", "c2.kgimg.com" -> AccountPlatform.KUGOU;
            case "is1-ssl.mzstatic.com", "is2-ssl.mzstatic.com", "is3-ssl.mzstatic.com",
                    "is4-ssl.mzstatic.com", "is5-ssl.mzstatic.com" -> AccountPlatform.APPLEMUSIC;
            case "y.qq.com", "qpic.y.qq.com", "music-file.y.qq.com", "y.gtimg.cn",
                    "p.qpic.cn", "q.qlogo.cn", "thirdqq.qlogo.cn" -> AccountPlatform.QQMUSIC;
            default -> null;
        };
    }
    /** The same QQ album identity on its static CDN, not an arbitrary redirect or signed URL. */
    public static URI playbackFallback(URI source) {
        URI original=original(source);
        if(original==null || !original.getHost().equals("y.qq.com")
                || !original.getPath().matches("/music/photo_new/T(002|062)R[0-9]{2,4}x[0-9]{2,4}M000[A-Za-z0-9]{14}\\.jpg")) return null;
        return URI.create("https://y.gtimg.cn"+original.getPath());
    }
    public static URI parse(AccountPlatform platform, String value) {
        if (value == null || value.isEmpty() || value.length() > 2048) return null;
        try {
            value = value.trim();
            URI uri = URI.create(value);
            return platformFor(uri.getHost()) == platform ? normalize(uri, platform) : null;
        } catch (IllegalArgumentException error) { return null; }
    }
    private static URI normalize(URI uri, AccountPlatform platform) {
        // A host without a scheme is a protocol-relative image URL.
        String scheme = uri.getScheme();
        String path = uri.getRawPath();
        String query = uri.getRawQuery();
        if (platform == null || scheme != null && !scheme.equals("https") && !scheme.equals("http")
                || uri.getRawUserInfo() != null || uri.getRawFragment() != null || uri.getPort() != -1
                || path == null || !IMAGE_PATH.matcher(path).matches()) return null;
        if (query != null && !(platform == AccountPlatform.NETEASE && query.matches("param=[0-9]{1,4}y[0-9]{1,4}")
                || platform == AccountPlatform.QQMUSIC && qqQuery(uri))) return null;
        int at = path.lastIndexOf('@');
        if (platform == AccountPlatform.BILIBILI && at > path.lastIndexOf('/')) path = path.substring(0, at);
        if ("https".equals(scheme) && uri.getHost().equals(uri.getRawAuthority())
                && path.equals(uri.getRawPath()) && query == null) return uri;
        String suffix = query != null && uri.getHost().equals("q.qlogo.cn") ? "?" + query : "";
        return URI.create("https://" + uri.getHost() + path + suffix);
    }
    private static boolean qqQuery(URI uri) {
        String query=uri.getRawQuery(),host=uri.getHost(),path=uri.getRawPath();
        if(host.equals("music-file.y.qq.com") && path.startsWith("/songlist/"))
            return query.matches("imageView2/[0-5]/w/[0-9]{1,4}/h/[0-9]{1,4}");
        if(Set.of("qpic.y.qq.com","p.qpic.cn").contains(host))
            return query.matches("(n=[01]|max_age=[0-9]{1,10})(&(n=[01]|max_age=[0-9]{1,10}))?");
        if(host.equals("y.gtimg.cn") && path.startsWith("/music/photo_new/"))
            return query.matches("max_age=[0-9]{1,10}");
        return host.equals("q.qlogo.cn") && path.equals("/headimg_dl")
                && query.matches("dst_uin=[1-9][0-9]{0,18}&spec=(40|64|100|140|640)(&img_type=jpg)?");
    }
}
