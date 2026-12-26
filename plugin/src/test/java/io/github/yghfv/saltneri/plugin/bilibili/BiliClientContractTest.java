package io.github.yghfv.saltneri.plugin.bilibili;

import io.github.yghfv.saltneri.plugin.net.RequestScope;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/** Pinned Neri protocol fixtures; never contacts a platform or instantiates a native player. */
public final class BiliClientContractTest {
    private static int checks;
    private static final Instant NOW = Instant.parse("2026-11-06T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String BV = "BV17x411w7KC";
    private static final String NAV = "{\"code\":-101,\"data\":{\"wbi_img\":{\"img_url\":\"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png\",\"sub_url\":\"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png\"}}}";
    private static final String VIEW = "{\"code\":0,\"data\":{\"aid\":170001,\"bvid\":\"" + BV + "\",\"title\":\"Fixture title\",\"pic\":\"http://i0.hdslb.com/bfs/archive/fake.jpg\",\"owner\":{\"name\":\"Fixture owner\"},\"rights\":{\"pay\":0},\"pages\":[{\"cid\":10,\"page\":1,\"part\":\"Part 1\",\"duration\":60},{\"cid\":20,\"page\":2,\"part\":\"Part 2\",\"duration\":120}]}}";
    private static final String URL = "https://upos-fixture.bilivideo.com/audio.m4s?token=SECRET";
    private static String stream(int id, int bandwidth, String url) {
        return "{\"id\":" + id + ",\"bandwidth\":" + bandwidth + ",\"base_url\":\"" + url + "\",\"backup_url\":[\"https://backup.bilivideo.cn/audio.m4s\"],\"mime_type\":\"audio/mp4\",\"codecs\":\"mp4a.40.2\"}";
    }
    private static final String PLAY = "{\"code\":0,\"data\":{\"timelength\":120000,\"dash\":{\"audio\":[" + stream(30280, 192000, URL) + "]}}}";
    private static final String AUDIO_INFO = "{\"code\":0,\"data\":{\"id\":18112,\"uid\":396194,\"uname\":\"COPY\",\"author\":\"洛天依 · COPY\",\"title\":\"末世歌者\",\"cover\":\"http://i0.hdslb.com/bfs/music/fixture.jpg\",\"duration\":361,\"size\":8744963,\"vipInfo\":{\"type\":2,\"status\":1}}}";
    private static final String AUDIO_CDN = "https://upos-fixture.bilivideo.com/audio.m4a?token=SECRET";
    private static String audioStream(int type, long size, long timeout, List<String> cdns, String... qualities) {
        String urls = cdns.stream().map(url -> "\"" + url + "\"").collect(java.util.stream.Collectors.joining(","));
        return "{\"code\":0,\"data\":{\"sid\":18112,\"type\":" + type + ",\"timeout\":" + timeout + ",\"size\":" + size
                + ",\"qualities\":[" + String.join(",", qualities) + "],\"cdns\":[" + urls + "]}}";
    }
    private static String audioQuality(int type, String bps) {
        return "{\"type\":" + type + ",\"desc\":\"\",\"size\":8744963,\"bps\":\"" + bps + "\"}";
    }
    private static final String AUDIO_STREAM = audioStream(1, 8744963, 10800, List.of(AUDIO_CDN), audioQuality(0, "128kbit/s"), audioQuality(1, "192kbit/s"));
    private static final String AUDIO_LYRIC = "{\"code\":0,\"msg\":\"success\",\"data\":\"[00:23.77]\u8749\u65f6\u96e8\\r\\n\\r\\nplain untimed\\n[00:31.60] \\n[00:07.98]Second\"}";
    @FunctionalInterface interface Action { void run() throws Exception; }
    private static void check(boolean value) { checks++; if (!value) throw new AssertionError("Check " + checks); }
    private static void fails(Action action) throws Exception {
        try { action.run(); throw new AssertionError("Expected rejection"); }
        catch (IOException | IllegalArgumentException | CancellationException expected) { checks++; check(!String.valueOf(expected.getMessage()).contains("SECRET")); }
    }
    public static final class Response extends HttpURLConnection {
        final Map<String, String> headers;
        final InputStream input;
        boolean disconnected;
        int reads;
        Response(URI uri, int code, Map<String, String> headers, byte[] body) throws IOException {
            super(uri.toURL()); responseCode = code; this.headers = headers;
            input = new ByteArrayInputStream(body) {
                @Override public synchronized int read() { reads++; return super.read(); }
                @Override public synchronized int read(byte[] bytes, int off, int len) { int count = super.read(bytes, off, len); if (count > 0) reads += count; return count; }
            };
        }
        @Override public void connect() { connected = true; }
        @Override public int getResponseCode() { return responseCode; }
        @Override public String getHeaderField(String key) { return headers.get(key); }
        @Override public long getContentLengthLong() { return headers.containsKey("Content-Length") ? Long.parseLong(headers.get("Content-Length")) : -1; }
        @Override public InputStream getInputStream() { return input; }
        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
    }
    private static final class Fixture implements BiliClient.Opener {
        String nav = NAV, view = VIEW, play = PLAY, shadow = "{\"code\":0,\"data\":false}";
        String audioInfo = AUDIO_INFO, audioStream = AUDIO_STREAM, audioLyric = AUDIO_LYRIC;
        int apiStatus = 200;
        Map<String, String> apiHeaders = Map.of("Content-Type", "application/json; charset=utf-8");
        final List<Response> requests = new ArrayList<>();
        Function<URI, Integer> status = uri -> 206;
        Map<String, String> probeHeaders = Map.of("Content-Length", "1", "Content-Range", "bytes 0-0/4096");
        byte[] probeBody = new byte[]{42, 77};
        @Override public HttpURLConnection open(URI uri) throws IOException {
            String json = switch (uri.getPath()) {
                case "/x/web-interface/nav" -> nav;
                case "/x/v2/history/shadow" -> shadow;
                case "/x/web-interface/wbi/view" -> view;
                case "/x/player/wbi/playurl" -> play;
                case "/audio/music-service-c/web/song/info" -> audioInfo;
                case "/audio/music-service-c/url" -> audioStream;
                case "/audio/music-service-c/web/song/lyric" -> audioLyric;
                default -> null;
            };
            Response response = json == null ? new Response(uri, status.apply(uri), probeHeaders, probeBody)
                    : new Response(uri, apiStatus, apiHeaders, json.getBytes(StandardCharsets.UTF_8));
            requests.add(response); return response;
        }
        BiliClient client() { return new BiliClient(CLOCK, this); }
    }
    private static BiliClient.Resolved resolve(BiliClient client) throws IOException {
        try (RequestScope scope = new RequestScope(() -> true)) {
            return client.resolve(new BiliTarget(BV, 2), BiliAudioSelector.Quality.HIGH, "fixture-anonymous", scope);
        }
    }
    public static BiliClient.Resolved resolvedFixture() throws IOException { return resolve(new Fixture().client()); }
    public static BiliClient.Resolved audioResolvedFixture() throws IOException { return audioResolve(audioFixture()); }
    private static Fixture audioFixture() {
        Fixture fixture = new Fixture();
        fixture.probeHeaders = Map.of("Content-Length", "1", "Content-Range", "bytes 0-0/8744963");
        return fixture;
    }
    private static BiliClient.Resolved audioResolve(Fixture fixture) throws IOException {
        try (RequestScope scope = new RequestScope(() -> true)) {
            return fixture.client().resolve(new BiliTarget("au18112", 1), BiliAudioSelector.Quality.HIGH, "fixture-anonymous", scope);
        }
    }
    private static BiliClient.Resolved audioResolve(Fixture fixture, BiliAudioSelector.Quality quality) throws IOException {
        try (RequestScope scope = new RequestScope(() -> true)) {
            return fixture.client().resolve(new BiliTarget("au18112", 1), quality, "fixture-anonymous", scope);
        }
    }
    private static BiliClient.PlatformRejected rejected(Action action) throws Exception {
        try { action.run(); throw new AssertionError("Expected platform rejection"); }
        catch (BiliClient.PlatformRejected expected) { checks++; return expected; }
    }
    private static void rejectsIllegal(Action action) throws Exception {
        try { action.run(); throw new AssertionError("Expected illegal argument"); }
        catch (IllegalArgumentException expected) { checks++; }
    }
    private static void audioFixtures() throws Exception {
        var fixture = audioFixture();
        var result = audioResolve(fixture);
        check(result.key().isBilibiliAudio() && result.key().cid() == 0 && result.key().remoteId().equals("au18112")
                && result.key().stableId().equals("bilibili:audio:18112") && result.key().bilibiliAudioSid() == 18112);
        check(result.metadata().title().equals("末世歌者") && result.metadata().artist().equals("洛天依 · COPY")
                && result.metadata().album().equals("Bilibili") && result.metadata().albumArtist().equals("COPY"));
        check(result.durationMillis() == 361000 && result.bitrateKbps() == 192 && result.mimeType().equals("audio/mp4")
                && result.codec().equals("mp4a.40.2"));
        check(result.coverCandidate().toString().equals("https://i0.hdslb.com/bfs/music/fixture.jpg"));
        check(result.lease().length() == 8744963 && result.lease().belongsTo("fixture-anonymous"));
        check(result.expiresAt().equals(NOW.plusSeconds(1800)) && !result.toString().contains("SECRET") && !result.lease().toString().contains("SECRET"));
        check(fixture.requests.size() == 3 && fixture.requests.stream().allMatch(r -> r.disconnected));
        check(fixture.requests.get(0).getURL().getPath().equals("/audio/music-service-c/web/song/info")
                && fixture.requests.get(0).getURL().getQuery().equals("sid=18112"));
        check(fixture.requests.get(1).getURL().getPath().equals("/audio/music-service-c/url")
                && fixture.requests.get(1).getURL().getQuery().equals("songid=18112&quality=2&privilege=2&mid=0&platform=web"));
        Response media = fixture.requests.getLast();
        check(media.reads == 1 && media.getRequestProperty("Range").equals("bytes=0-0")
                && media.getURL().getHost().startsWith("upos-"));
        check(fixture.requests.stream().noneMatch(r -> r.getRequestProperty("Cookie") != null));

        // Explicit quality preference maps onto the public audio service's 0/1/2 parameter.
        for (var preference : List.of(BiliAudioSelector.Quality.LOW, BiliAudioSelector.Quality.MEDIUM,
                BiliAudioSelector.Quality.HIGH, BiliAudioSelector.Quality.DOLBY, BiliAudioSelector.Quality.HIRES, BiliAudioSelector.Quality.LOSSLESS)) {
            Fixture selected = audioFixture();
            audioResolve(selected, preference);
            String expected = preference == BiliAudioSelector.Quality.LOW ? "quality=0" : preference == BiliAudioSelector.Quality.MEDIUM ? "quality=1" : "quality=2";
            check(selected.requests.get(1).getURL().getQuery().contains(expected));
        }

        // Fallback bitrates when the qualities array is missing or unusable.
        for (int type : List.of(0, 1, 2)) {
            Fixture fallback = audioFixture();
            fallback.audioStream = audioStream(type, 8744963, 10800, List.of(AUDIO_CDN));
            int expected = type == 0 ? 128 : type == 1 ? 192 : 320;
            check(audioResolve(fallback).bitrateKbps() == expected);
        }
        Fixture badBps = audioFixture();
        badBps.audioStream = audioStream(2, 8744963, 10800, List.of(AUDIO_CDN), audioQuality(2, "invalid"));
        check(audioResolve(badBps).bitrateKbps() == 320);
        Fixture oversizedBps = audioFixture();
        oversizedBps.audioStream = audioStream(1, 8744963, 10800, List.of(AUDIO_CDN), audioQuality(0, "128kbit/s"), audioQuality(1, "99999kbit/s"));
        check(audioResolve(oversizedBps).bitrateKbps() == 192);
        Fixture hq = audioFixture();
        hq.audioStream = audioStream(2, 8744963, 10800, List.of(AUDIO_CDN), audioQuality(2, "320kbit/s"));
        check(audioResolve(hq).bitrateKbps() == 320);

        // Candidate normalization, ordering and fallback: unofficial/unusable URLs never leave the client.
        Fixture fallback = audioFixture();
        fallback.audioStream = audioStream(1, 8744963, 10800, List.of(
                "https://evil.invalid/audio.m4a", "http://cdn-fixture.bilivideo.com/audio.m4a", "https://cdn-fixture.bilivideo.com:8443/audio.m4a",
                "https://upos-fixture.bilivideo.com/audio.m4a", "http://upos-fixture.bilivideo.com/audio.m4a"), audioQuality(1, "192kbit/s"));
        fallback.status = uri -> uri.getHost().startsWith("upos-") ? 503 : 206;
        var fallbackResult = audioResolve(fallback);
        check(fallbackResult.lease().length() == 8744963 && fallback.requests.size() == 4);
        check(fallback.requests.get(2).getURL().getHost().startsWith("upos-") && fallback.requests.get(3).getURL().getHost().equals("cdn-fixture.bilivideo.com"));
        check(fallback.requests.get(3).getURL().getProtocol().equals("https"));
        check(fallback.requests.stream().noneMatch(r -> r.getURL().getHost().equals("evil.invalid") || r.getURL().getPort() == 8443));
        for (int status : List.of(403, 412, 429)) {
            Fixture denied = audioFixture(); denied.status = uri -> status;
            rejected(() -> audioResolve(denied));
            check(denied.requests.size() == 3);
        }
        Fixture allDenied = audioFixture(); allDenied.status = uri -> 503;
        fails(() -> audioResolve(allDenied)); check(allDenied.requests.size() == 3);
        for (String cdns : List.of("[]", "[\"https://evil.invalid/a\", \"https://cdn-fixture.bilivideo.com:8080/a\"]")) {
            Fixture noCandidate = audioFixture();
            noCandidate.audioStream = "{\"code\":0,\"data\":{\"sid\":18112,\"type\":1,\"timeout\":10800,\"size\":8744963,\"cdns\":" + cdns + "}}";
            fails(() -> audioResolve(noCandidate)); check(noCandidate.requests.size() == 2);
        }
        Fixture tooMany = audioFixture();
        tooMany.audioStream = audioStream(1, 8744963, 10800, Collections.nCopies(17, AUDIO_CDN));
        fails(() -> audioResolve(tooMany)); check(tooMany.requests.size() == 2);
        // Missing cdns key entirely.
        Fixture noCdns = audioFixture();
        noCdns.audioStream = "{\"code\":0,\"data\":{\"sid\":18112,\"type\":1,\"timeout\":10800,\"size\":8744963}}";
        fails(() -> audioResolve(noCdns)); check(noCdns.requests.size() == 2);
        Fixture failedProbe = audioFixture(); // API size 8744963, but probe returns 4096.
        failedProbe.probeHeaders = Map.of("Content-Length", "1", "Content-Range", "bytes 0-0/4096");
        fails(() -> audioResolve(failedProbe)); check(failedProbe.requests.size() == 3);
        Fixture noSize = audioFixture();
        noSize.audioStream = "{\"code\":0,\"data\":{\"sid\":18112,\"type\":1,\"timeout\":10800,\"cdns\":[\"" + AUDIO_CDN + "\"]}}";
        noSize.probeHeaders = Map.of("Content-Length", "1", "Content-Range", "bytes 0-0/4096");
        check(audioResolve(noSize).lease().length() == 4096);
        Fixture shortLived = audioFixture();
        shortLived.audioStream = audioStream(1, 8744963, 60, List.of(AUDIO_CDN));
        check(audioResolve(shortLived).expiresAt().equals(NOW.plusSeconds(60)));
        Fixture deadline = audioFixture();
        deadline.audioStream = audioStream(1, 8744963, 10800, List.of(AUDIO_CDN.replace("token=SECRET", "deadline=" + NOW.plusSeconds(90).getEpochSecond())));
        check(audioResolve(deadline).expiresAt().equals(NOW.plusSeconds(90)));
        Fixture expired = audioFixture();
        expired.audioStream = audioStream(1, 8744963, 10800, List.of(AUDIO_CDN.replace("token=SECRET", "deadline=" + NOW.minusSeconds(1).getEpochSecond())));
        fails(() -> audioResolve(expired)); check(expired.requests.size() == 2);
        for (long timeout : List.of(0L, -1L)) {
            Fixture invalidTimeout = audioFixture();
            invalidTimeout.audioStream = audioStream(1, 8744963, timeout, List.of(AUDIO_CDN));
            fails(() -> audioResolve(invalidTimeout)); check(invalidTimeout.requests.size() == 2);
        }
        for (String size : List.of("0", "-1", "1.5", "\"8744963\"")) {
            Fixture invalidSize = audioFixture();
            invalidSize.audioStream = audioStream(1, 8744963, 10800, List.of(AUDIO_CDN)).replace("\"size\":8744963", "\"size\":" + size);
            fails(() -> audioResolve(invalidSize)); check(invalidSize.requests.size() == 2);
        }

        // Platform error codes and permission/preview gates.
        for (String info : List.of(AUDIO_INFO.replace("\"code\":0", "\"code\":4511001"),
                AUDIO_INFO.replace("\"title\":", "\"is_preview\":true,\"title\":"),
                AUDIO_INFO.replace("\"title\":", "\"is_trial\":1,\"title\":"))) {
            Fixture deniedInfo = audioFixture(); deniedInfo.audioInfo = info;
            rejected(() -> audioResolve(deniedInfo)); check(deniedInfo.requests.size() == 1);
        }
        for (String stream : List.of(AUDIO_STREAM.replace("\"code\":0", "\"code\":7201006"),
                AUDIO_STREAM.replace("\"type\":1", "\"type\":1,\"is_preview\":true"),
                AUDIO_STREAM.replace("\"type\":1", "\"type\":1,\"is_trial\":1"))) {
            Fixture deniedStream = audioFixture(); deniedStream.audioStream = stream;
            rejected(() -> audioResolve(deniedStream)); check(deniedStream.requests.size() == 2);
        }
        for (String info : List.of(AUDIO_INFO.replace("\"id\":18112", "\"id\":18113"),
                AUDIO_INFO.replace("\"duration\":361", "\"duration\":0"),
                AUDIO_INFO.replace("\"duration\":361", "\"duration\":604801"),
                AUDIO_INFO.replace("\"title\":\"末世歌者\"", "\"title\":\" \""),
                AUDIO_INFO.replace("\"uname\":\"COPY\"", "\"uname\":\"bad\\u0001\""))) {
            Fixture invalidInfo = audioFixture(); invalidInfo.audioInfo = info;
            fails(() -> audioResolve(invalidInfo)); check(invalidInfo.requests.size() == 1);
        }
        for (String stream : List.of(audioStream(3, 8744963, 10800, List.of(AUDIO_CDN)),
                audioStream(-1, 8744963, 10800, List.of(AUDIO_CDN)),
                AUDIO_STREAM.replace("\"sid\":18112", "\"sid\":18113"),
                AUDIO_STREAM.replace("\"type\":1", "\"type\":1,\"qualities\":[1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17]"))) {
            Fixture invalidStream = audioFixture(); invalidStream.audioStream = stream;
            fails(() -> audioResolve(invalidStream)); check(invalidStream.requests.size() == 2);
        }
        Fixture nonStringCdn = audioFixture();
        nonStringCdn.audioStream = "{\"code\":0,\"data\":{\"sid\":18112,\"type\":1,\"timeout\":10800,\"size\":8744963,\"cdns\":[42]}}";
        fails(() -> audioResolve(nonStringCdn)); check(nonStringCdn.requests.size() == 2);

        // Signed-in video credentials are never attached to public audio APIs or their CDN probe.
        var jar = new io.github.yghfv.saltneri.plugin.auth.ScopedCookies(io.github.yghfv.saltneri.plugin.auth.AccountPlatform.BILIBILI, CLOCK);
        jar.accept(URI.create("https://passport.bilibili.com/"), List.of("SESSDATA=COOKIE_SECRET; Domain=.bilibili.com; Path=/; Secure; Max-Age=3600"));
        var account = new io.github.yghfv.saltneri.plugin.auth.AccountCredentials(io.github.yghfv.saltneri.plugin.auth.AccountPlatform.BILIBILI, "42", jar.snapshot(), CLOCK);
        try (RequestScope scope = new RequestScope(account::isActive)) {
            Fixture signed = audioFixture();
            var resolved = new BiliClient(CLOCK, signed, account).resolve(new BiliTarget("au18112", 1), BiliAudioSelector.Quality.HIGH, account.accountScope(), scope);
            check(resolved.lease().belongsTo(account.accountScope()) && signed.requests.size() == 3);
            check(signed.requests.stream().noneMatch(r -> r.getRequestProperty("Cookie") != null));
            check(signed.requests.stream().noneMatch(r -> r.getURL().getPath().equals("/x/web-interface/nav")));
            var post = (BiliClient.HeartbeatPost) (uri, body) -> { throw new AssertionError("Audio heartbeat posted"); };
            new BiliClient(CLOCK, signed, account).reportPlayHeartbeat(resolved.key(), 15, scope, post);
            fails(() -> new BiliClient(CLOCK, signed, account).pages("au18112", scope));
            fails(() -> new BiliClient(CLOCK, signed, account).resolveVideo(new BiliTarget("au18112", 1), account.accountScope(), scope));
        } finally { account.retire(); }
        failedAccount: {
            Fixture signed = audioFixture();
            try (RequestScope scope = new RequestScope(() -> true)) {
                fails(() -> new BiliClient(CLOCK, signed, account).resolve(new BiliTarget("au18112", 1), BiliAudioSelector.Quality.HIGH, account.accountScope(), scope));
            }
            check(signed.requests.isEmpty());
        }

        // Lyrics: normalized enhanced LRC, null for missing/blank, malformed payloads fail closed.
        Fixture lyricFixture = audioFixture();
        try (RequestScope scope = new RequestScope(() -> true)) {
            String lyric = lyricFixture.client().lyrics(18112, scope);
            check(lyric.equals("[00:07.980]Second\n[00:23.770]蝉时雨\n"));
            check(lyricFixture.requests.size() == 1 && lyricFixture.requests.getFirst().getURL().getPath().equals("/audio/music-service-c/web/song/lyric")
                    && lyricFixture.requests.getFirst().getURL().getQuery().equals("sid=18112"));
            check(lyricFixture.requests.getFirst().getRequestProperty("Cookie") == null);
            for (String data : List.of("null", "\"\"", "\" \\r\\n \"", "\"[00:00.00] \\n\\n\"")) {
                Fixture noLyric = audioFixture(); noLyric.audioLyric = "{\"code\":0,\"data\":" + data + "}";
                check(noLyric.client().lyrics(18112, scope) == null);
            }
            Fixture noLyricField = audioFixture(); noLyricField.audioLyric = "{\"code\":0,\"msg\":\"success\"}";
            check(noLyricField.client().lyrics(18112, scope) == null);
            for (String bad : List.of("{\"code\":4511001,\"data\":null}",
                    "{\"code\":0,\"data\":{\"lyric\":\"x\"}}", "{\"code\":0,\"data\":42}",
                    "{\"code\":0,\"data\":\"[00:01.00]bad\\u0000line\"}",
                    "{\"code\":0,\"data\":\"[00:01.00]bad\\ud800line\"}",
                    "{\"code\":0,\"data\":\"" + "a".repeat(70000) + "\"}")) {
                Fixture invalidLyric = audioFixture(); invalidLyric.audioLyric = bad;
                fails(() -> invalidLyric.client().lyrics(18112, scope));
                check(invalidLyric.requests.size() == 1 && invalidLyric.requests.getFirst().disconnected);
            }
            rejectsIllegal(() -> lyricFixture.client().lyrics(0, scope));
            check(lyricFixture.requests.size() == 1);
        }
        AtomicBoolean active = new AtomicBoolean(true);
        Fixture cancelled = audioFixture();
        BiliClient cancelClient = new BiliClient(CLOCK, uri -> { active.set(false); return cancelled.open(uri); });
        try (RequestScope scope = new RequestScope(active::get)) {
            fails(() -> cancelClient.resolve(new BiliTarget("au18112", 1), BiliAudioSelector.Quality.HIGH, "a", scope));
        } catch (CancellationException expected) { checks++; }
        check(cancelled.requests.size() == 1 && cancelled.requests.getFirst().disconnected);

        // Direct audio identity and space URL parsing.
        check(BiliTarget.parse("au18112").equals(new BiliTarget("au18112", 1)) && BiliTarget.parse("au18112").isAudio());
        check(BiliTarget.parse("https://www.bilibili.com/audio/au18112").audioSid() == 18112);
        check(BiliTarget.parse("https://www.bilibili.com/audio/au18112/").audioSid() == 18112);
        check(BiliTarget.parse("http://m.bilibili.com/audio/au754621?spm_id_from=333.999").id().equals("au754621"));
        check(BiliTarget.parse("https://bilibili.com/audio/au18112").id().equals("au18112"));
        for (String target : List.of("au0", "au", "auabc", "au99999999999999999999", "https://www.bilibili.com/audio/au18112?p=2",
                "https://www.bilibili.com/audio/au18112?%70=2", "https://www.bilibili.com/audio/au0", "https://b23.tv/au18112",
                "https://www.bilibili.com.evil/audio/au18112", "https://u@www.bilibili.com/audio/au18112", "https://www.bilibili.com:443/audio/au18112",
                "https://www.bilibili.com/video/au18112", "https://www.bilibili.com/audio/BV17x411w7KC", "file:///audio/au18112", "")) {
            fails(() -> BiliTarget.parse(target));
        }
        rejectsIllegal(() -> new BiliTarget("au18112", 2));
        check(new BiliSpace(396194).id().equals("space:396194"));
        for (String space : List.of("https://m.bilibili.com/space/396194", "https://www.bilibili.com/space/396194/", "http://bilibili.com/space/396194",
                "https://space.bilibili.com/396194", "https://space.bilibili.com/396194/", "  https://m.bilibili.com/space/396194  ")) {
            check(BiliSpace.parse(space).mid() == 396194);
        }
        for (String space : List.of("", "396194", "https://b23.tv/space/396194", "https://space.bilibili.com/0", "https://m.bilibili.com/space/0",
                "https://m.bilibili.com/space/abc", "https://m.bilibili.com/space/396194/video", "https://m.bilibili.com/396194",
                "https://space.bilibili.com/space/396194", "https://www.bilibili.com.evil/space/396194", "https://u@m.bilibili.com/space/396194",
                "https://m.bilibili.com:443/space/396194", "https://m.bilibili.com/space/396194#reply", "https://m.bilibili.com/space/1234567890123456789",
                "file:///space/396194", "x".repeat(4097))) {
            fails(() -> BiliSpace.parse(space));
        }
    }
    private static void linkedAudioFixtures() throws Exception {
        String linkedInfo = AUDIO_INFO.replace("\"id\":18112", "\"id\":18112,\"aid\":170001,\"bvid\":\"" + BV + "\",\"cid\":20");
        var audio = new BiliTarget("au18112", 1);
        try (var request = new RequestScope(() -> true)) {
            var fixture = new Fixture(); fixture.audioInfo = linkedInfo;
            var client = fixture.client();
            var linked = client.linkedVideo(audio, request);
            check(linked.target().equals(new BiliTarget(BV, 2)) && linked.key().cid() == 20 && linked.aid() == 170001);
            check(linked.videoId().equals("https://www.bilibili.com/video/" + BV + "?p=2"));
            check(fixture.requests.size() == 3 && fixture.requests.stream().noneMatch(r -> r.getURL().getPath().contains("playurl")));
            check(client.linkedVideo(audio, request).equals(linked) && fixture.requests.size() == 3);
            fixture.play = "{\"code\":0,\"data\":{\"cid\":20,\"timelength\":120000,\"dash\":{\"video\":[{\"height\":720,\"bandwidth\":1000000,\"mime_type\":\"video/mp4\",\"codecs\":\"avc1.640028\",\"base_url\":\"https://upos-fixture.bilivideo.com/linked.m4s\"}]}}}";
            var video = client.resolveVideo(audio, "fixture-anonymous", request);
            check(video.key().equals(linked.key()) && fixture.requests.getLast().getURL().getPath().equals("/linked.m4s"));
            check(fixture.requests.stream().noneMatch(r -> r.getURL().getPath().equals("/audio/music-service-c/url")));
            for (String info : List.of(AUDIO_INFO, linkedInfo.replace("\"cid\":20", "\"cid\":99"),
                    linkedInfo.replace("\"cid\":20", "\"cid\":0"))) {
                var absent = new Fixture(); absent.audioInfo = info;
                check(absent.client().linkedVideo(audio, request) == null);
            }
            for (String info : List.of(linkedInfo.replace("\"id\":18112", "\"id\":18113"),
                    linkedInfo.replace("\"aid\":170001", "\"aid\":170002"),
                    linkedInfo.replace("\"cid\":20", "\"cid\":-1"),
                    linkedInfo.replace(BV, "invalid"))) {
                var wrong = new Fixture(); wrong.audioInfo = info;
                fails(() -> wrong.client().linkedVideo(audio, request));
            }
            var aidOnly = new Fixture(); aidOnly.audioInfo = linkedInfo.replace("\"bvid\":\"" + BV + "\",", "");
            check(aidOnly.client().linkedVideo(audio, request).key().cid() == 20);
            var single = new Fixture(); single.audioInfo = linkedInfo.replace("\"cid\":20", "\"cid\":0");
            single.view = VIEW.replace("{\"cid\":10,\"page\":1,\"part\":\"Part 1\",\"duration\":60},", "");
            check(single.client().linkedVideo(audio, request).key().cid() == 20);
            var paid = new Fixture(); paid.audioInfo = linkedInfo; paid.view = VIEW.replace("\"pay\":0", "\"pay\":1");
            rejected(() -> paid.client().linkedVideo(audio, request));
            var duplicate = new Fixture(); duplicate.audioInfo = linkedInfo; duplicate.view = VIEW.replace("\"cid\":10", "\"cid\":20");
            fails(() -> duplicate.client().linkedVideo(audio, request));
        }
        var jar = new io.github.yghfv.saltneri.plugin.auth.ScopedCookies(io.github.yghfv.saltneri.plugin.auth.AccountPlatform.BILIBILI, CLOCK);
        jar.accept(URI.create("https://api.bilibili.com/"), List.of("SESSDATA=fixture; Path=/; Secure", "bili_jct=fixture; Path=/; Secure"));
        var account = new io.github.yghfv.saltneri.plugin.auth.AccountCredentials(io.github.yghfv.saltneri.plugin.auth.AccountPlatform.BILIBILI, "42", jar.snapshot(), CLOCK);
        try (var request = new RequestScope(() -> true)) {
            var fixture = new Fixture(); fixture.audioInfo = linkedInfo;
            fixture.nav = NAV.replace("-101", "0").replace("\"wbi_img\":", "\"isLogin\":true,\"mid\":42,\"wbi_img\":");
            var client = new BiliClient(CLOCK, fixture, account);
            var posts = new ArrayList<String>();
            BiliClient.HeartbeatPost post = (uri, body) -> {
                posts.add(new String(body, StandardCharsets.US_ASCII));
                return new Response(uri, 200, fixture.apiHeaders, "{\"code\":0}".getBytes(StandardCharsets.UTF_8));
            };
            fixture.shadow = "{\"code\":0,\"data\":true}";
            client.reportPlayHeartbeat(io.github.yghfv.saltneri.core.TrackKey.bilibiliAudio(18112), 15, request, post);
            check(posts.isEmpty() && fixture.requests.size() == 1);
            fixture.shadow = "{\"code\":0,\"data\":false}";
            client.reportPlayHeartbeat(io.github.yghfv.saltneri.core.TrackKey.bilibiliAudio(18112), 15, request, post);
            client.reportPlayHeartbeat(io.github.yghfv.saltneri.core.TrackKey.bilibiliAudio(18112), 361, request, post);
            client.reportPlayHeartbeat(io.github.yghfv.saltneri.core.TrackKey.bilibiliAudio(18112), -1, request, post);
            check(posts.equals(List.of("bvid=" + BV + "&cid=20&type=3&played_time=15&csrf=fixture",
                    "bvid=" + BV + "&cid=20&type=3&played_time=120&csrf=fixture", "bvid=" + BV + "&cid=20&type=3&played_time=-1&csrf=fixture")));
            check(fixture.requests.stream().filter(r -> r.getURL().getPath().equals("/audio/music-service-c/web/song/info")).count() == 1);
            check(fixture.requests.stream().filter(r -> r.getURL().getPath().equals("/audio/music-service-c/web/song/info"))
                    .allMatch(r -> r.getRequestProperty("Cookie") == null));
            var missing = new Fixture();
            new BiliClient(CLOCK, missing, account).reportPlayHeartbeat(io.github.yghfv.saltneri.core.TrackKey.bilibiliAudio(18112), 15, request, post);
            check(posts.size() == 3);
            account.retire();
            fails(() -> client.linkedVideo(audio, request));
        } finally { account.retire(); }
    }
    public static void main(String[] args) throws Exception {
        audioFixtures();
        linkedAudioFixtures();
        try(var request=new RequestScope(()->true)) {
            var fixture=new Fixture();
            fixture.play="{\"code\":0,\"data\":{\"cid\":20,\"timelength\":120000,\"dash\":{\"video\":["
                    +"{\"height\":720,\"bandwidth\":1000000,\"mime_type\":\"video/mp4\",\"codecs\":\"avc1.640028\",\"base_url\":\"https://upos-fixture.bilivideo.com/720.m4s\"},"
                    +"{\"height\":1080,\"bandwidth\":2000000,\"mime_type\":\"video/mp4\",\"codecs\":\"avc1.640028\",\"base_url\":\"https://upos-fixture.bilivideo.com/1080.m4s\"},"
                    +"{\"height\":2160,\"bandwidth\":4000000,\"mime_type\":\"video/mp4\",\"codecs\":\"avc1.640033\",\"base_url\":\"https://upos-fixture.bilivideo.com/4k.m4s\"}]}}}";
            var video=fixture.client().resolveVideo(new BiliTarget(BV,2),"fixture-anonymous",request);
            check(video.key().cid()==20 && video.durationMillis()==120000);
            check(fixture.requests.stream().anyMatch(r->r.getURL().getPath().equals("/1080.m4s")));
            check(fixture.requests.stream().noneMatch(r->r.getURL().getPath().equals("/4k.m4s")));
            check(!video.toString().contains("https"));
            fixture.requests.clear();
            fails(()->fixture.client().resolveVideo(new BiliTarget(BV,2),io.github.yghfv.saltneri.plugin.video.VideoResolution.P480,"fixture-anonymous",request));
            check(fixture.requests.stream().noneMatch(r->r.getURL().getPath().endsWith(".m4s")));
            fixture.client().resolveVideo(new BiliTarget(BV,2),io.github.yghfv.saltneri.plugin.video.VideoResolution.P1440,"fixture-anonymous",request);
            check(fixture.requests.stream().anyMatch(r->r.getURL().getPath().equals("/1080.m4s")));
            fixture.requests.clear();
            fixture.client().resolveVideo(new BiliTarget(BV,2),io.github.yghfv.saltneri.plugin.video.VideoResolution.P2160,"fixture-anonymous",request);
            check(fixture.requests.stream().anyMatch(r->r.getURL().getPath().equals("/4k.m4s")));
            fixture.requests.clear();
            fixture.play=fixture.play.replace("\"base_url\":\"https://upos-fixture.bilivideo.com/1080.m4s\"",
                    "\"base_url\":\"https://fixture.mcdn.bilivideo.cn:8082/1080.m4s\",\"backup_url\":[\"https://edge.mountaintoys.cn:4483/a\",\"https://upos-fixture.bilivideo.com/backup.m4s?token=SECRET%2FKEEP\"]");
            var backup=fixture.client().resolveVideo(new BiliTarget(BV,2),"fixture-anonymous",request);
            check(fixture.requests.getLast().getURL().getPath().equals("/backup.m4s"));
            String permitted=fixture.play;
            for(String slow:List.of("https://upos-sz-mirrorcoso1.bilivideo.com/mcdn.m4s?os=mcdn&token=SECRET%2FKEEP",
                    "https://upos-sz-mirrorcoso1.bilivideo.com/mcdn.m4s?%6fs=mc%64n",
                    "https://upos-sz-302.bilivideo.com/mcdn.m4s")) {
                fixture.play=permitted.replace("https://fixture.mcdn.bilivideo.cn:8082/1080.m4s",slow);
                fixture.requests.clear();
                fixture.client().resolveVideo(new BiliTarget(BV,2),"fixture-anonymous",request);
                check(fixture.requests.getLast().getURL().getPath().equals("/backup.m4s"));
                check(fixture.requests.getLast().getURL().getQuery().equals("token=SECRET%2FKEEP"));
                check(fixture.requests.stream().noneMatch(r->r.getURL().getPath().equals("/mcdn.m4s")));
            }
            fixture.play=permitted;
            check(fixture.requests.getLast().getURL().getQuery().equals("token=SECRET%2FKEEP"));
            check(fixture.requests.stream().noneMatch(r->r.getURL().getPort()>443));
            fixture.play=fixture.play.replace("\"height\":1080,","\"height\":1920,\"width\":1080,");
            fixture.requests.clear();
            fixture.client().resolveVideo(new BiliTarget(BV,2),"fixture-anonymous",request);
            check(fixture.requests.getLast().getURL().getPath().equals("/backup.m4s"));
            fixture.play=fixture.play.replace("\"cid\":20","\"cid\":10");
            fails(()->fixture.client().resolveVideo(new BiliTarget(BV,2),"fixture-anonymous",request));
            fixture.play=fixture.play.replace("\"cid\":10","\"cid\":20").replace("\"timelength\":120000","\"is_preview\":true,\"timelength\":120000");
            fails(()->fixture.client().resolveVideo(new BiliTarget(BV,2),"fixture-anonymous",request));
        }
        try(var request=new RequestScope(()->true)) {
            var fixture=new Fixture();
            var pages=fixture.client().pages(BV,request);
            check(pages.size()==2 && pages.getLast().target().page()==2 && pages.getLast().durationMillis()==120000);
            check(pages.getLast().title().equals("Part 2 Fixture title"));
        }
        check(BiliTarget.parse(BV).equals(new BiliTarget(BV, 1)));
        check(BiliTarget.parse("av170001").page() == 1);
        check(BiliTarget.parse("https://www.bilibili.com/video/" + BV + "/?p=2&spm_id_from=test#reply").page() == 2);
        check(BiliTarget.parse("http://m.bilibili.com/video/av170001?p=2").id().equals("av170001"));
        for (String target : List.of("https://b23.tv/abc", "https://www.bilibili.com.evil/video/" + BV, "https://u@www.bilibili.com/video/" + BV,
                "https://www.bilibili.com:443/video/" + BV, "https://www.bilibili.com/video/" + BV + "?p=0",
                "https://www.bilibili.com/video/" + BV + "?p=1&%70=2", "https://www.bilibili.com/video/" + BV + "?p=10001",
                "BVbroken", "av9223372036854775808", "file:///video/" + BV)) fails(() -> BiliTarget.parse(target));
        check(BiliWbi.mixin("https://x/abc.png", "https://x/def.png").equals("cdfabe"));
        String mixin = BiliWbi.mixin("https://x/7cd084941338484aae1ad9425b84077c.png", "https://x/4932caff0ff746eab6f01bf08b70ac45.png");
        check(mixin.equals("ea1db124af3c7062474693fa704f4ff8"));
        URI signed = BiliWbi.sign("https://api.bilibili.com/test", Map.of("foo", "114", "bar", "514", "zab", "1919810"), mixin, 1702204169);
        check(signed.getRawQuery().equals("bar=514&foo=114&wts=1702204169&zab=1919810&w_rid=8f6f2b5b3d485fe1886cec6a0be8c5d4"));
        check(BiliWbi.sign("https://api.bilibili.com/test", Map.of("v", "a !'()*b"), mixin, 1).getRawQuery().startsWith("v=a%20b&wts=1&"));
        List<URI> candidates = BiliAudioSelector.candidates(List.of("http://cdn.bilivideo.com/a?x=1%2F2", "https://upos-fixture.bilivideo.cn/a", "https://cdn.bilivideo.com/a?x=1%2F2",
                "https://evil/a", "https://cdn.bilivideo.com.evil/a", "https://u@cdn.bilivideo.com/a", "https://cdn.bilivideo.com/a#x", "https://mountaintoys.cn/a", "https://cdn.bilivideo.com:8080/a"));
        check(candidates.size() == 2 && candidates.getFirst().getHost().startsWith("upos-"));
        check(candidates.get(1).getRawQuery().equals("x=1%2F2"));
        List<BiliAudioSelector.Audio> audios = new ArrayList<>();
        for (int kbps : List.of(64, 128, 192, 800)) audios.add(new BiliAudioSelector.Audio(kbps, "audio/mp4", "mp4a", kbps, null, List.of(URI.create("https://cdn.bilivideo.com/" + kbps))));
        check(BiliAudioSelector.select(audios, BiliAudioSelector.Quality.HIGH).bitrateKbps() == 192);
        check(BiliAudioSelector.select(audios, BiliAudioSelector.Quality.MEDIUM).bitrateKbps() == 128);
        check(BiliAudioSelector.select(audios, BiliAudioSelector.Quality.LOW).bitrateKbps() == 64);
        check(BiliAudioSelector.select(audios, BiliAudioSelector.Quality.HIRES).bitrateKbps() == 800);
        audios.add(new BiliAudioSelector.Audio(1, "audio/flac", "flac", 1200, "hires", List.of(URI.create("https://cdn.bilivideo.com/hires"))));
        audios.add(new BiliAudioSelector.Audio(2, "audio/eac3", "eac3", 256, " DOLBY ", List.of(URI.create("https://cdn.bilivideo.com/dolby"))));
        check(BiliAudioSelector.select(audios, BiliAudioSelector.Quality.DOLBY).id() == 2);
        check(BiliAudioSelector.select(audios, BiliAudioSelector.Quality.LOSSLESS).id() == 1);
        check(BiliAudioSelector.select(audios, BiliAudioSelector.Quality.HIRES).id() == 1);
        check(BiliAudioSelector.select(List.of(), BiliAudioSelector.Quality.HIGH) == null);
        check(BiliAudioSelector.Quality.fromKey("unknown") == BiliAudioSelector.Quality.HIGH);
        check(BiliAudioSelector.select(List.of(new BiliAudioSelector.Audio(0, "audio/mp4", "", 192, null, List.of())), BiliAudioSelector.Quality.HIGH) == null);
        Fixture fixture = new Fixture(); BiliClient client = fixture.client();
        BiliClient.Resolved result = resolve(client);
        check(result.key().cid() == 20 && result.key().remoteId().equals(BV));
        check(result.metadata().title().equals("Fixture title / Part 2"));
        check(result.durationMillis() == 120000 && result.bitrateKbps() == 192 && result.codec().equals("mp4a.40.2"));
        check(result.coverCandidate().getScheme().equals("https"));
        check(result.lease().length() == 4096 && result.lease().belongsTo("fixture-anonymous"));
        check(result.expiresAt().equals(NOW.plusSeconds(1800)));
        check(!result.toString().contains("SECRET") && !result.lease().toString().contains("SECRET"));
        check(fixture.requests.size() == 4 && fixture.requests.stream().allMatch(r -> r.disconnected));
        check(fixture.requests.get(2).getURL().getQuery().contains("cid=20"));
        check(!fixture.requests.get(2).getURL().getQuery().contains("try_look"));
        Response media = fixture.requests.getLast(); check(media.reads == 1 && media.getRequestProperty("Range").equals("bytes=0-0"));
        check(fixture.requests.stream().noneMatch(r -> r.getRequestProperty("Cookie") != null));
        var jar = new io.github.yghfv.saltneri.plugin.auth.ScopedCookies(io.github.yghfv.saltneri.plugin.auth.AccountPlatform.BILIBILI, CLOCK);
        jar.accept(URI.create("https://passport.bilibili.com/"), List.of("SESSDATA=COOKIE_SECRET; Domain=.bilibili.com; Path=/; Secure; Max-Age=3600"));
        var logged = new io.github.yghfv.saltneri.plugin.auth.AccountCredentials(io.github.yghfv.saltneri.plugin.auth.AccountPlatform.BILIBILI, "42", jar.snapshot(), CLOCK);
        try (var request = new RequestScope(() -> true)) {
            var history = new Fixture();
            var track = io.github.yghfv.saltneri.core.TrackKey.bilibili(BV, 20);
            var posts = new ArrayList<String>();
            BiliClient.HeartbeatPost post = (uri, body) -> {
                var pinned = io.github.yghfv.saltneri.plugin.net.PinnedHttpsConnection.biliHistoryPost(uri, body);
                check(pinned.getRequestMethod().equals("POST"));
                pinned.disconnect();
                posts.add(new String(body, StandardCharsets.US_ASCII));
                return new Response(uri, 200, history.apiHeaders, "{\"code\":0}".getBytes(StandardCharsets.UTF_8));
            };
            new BiliClient(CLOCK, history, logged).reportPlayHeartbeat(track, 15, request, post);
            check(history.requests.isEmpty() && posts.isEmpty());
            jar.accept(URI.create("https://api.bilibili.com/"), List.of("bili_jct=fixture; Domain=.bilibili.com; Path=/; Secure"));
            var withCsrf = new io.github.yghfv.saltneri.plugin.auth.AccountCredentials(logged.platform(), "42", jar.snapshot(), CLOCK);
            var historyClient = new BiliClient(CLOCK, history, withCsrf);
            historyClient.reportPlayHeartbeat(track, 15, request, post);
            history.shadow = "{\"code\":0,\"data\":true}";
            historyClient.reportPlayHeartbeat(track, 30, request, post);
            history.shadow = "{\"code\":0}";
            historyClient.reportPlayHeartbeat(track, 40, request, post);
            history.shadow = "{\"code\":0,\"data\":false}";
            historyClient.reportPlayHeartbeat(track, -1, request, post);
            check(history.requests.size() == 4 && posts.equals(List.of("bvid=" + BV + "&cid=20&type=3&played_time=15&csrf=fixture",
                    "bvid=" + BV + "&cid=20&type=3&played_time=-1&csrf=fixture")));
        }
        Fixture authenticated = new Fixture(); authenticated.nav = NAV.replace("-101", "0").replace("\"wbi_img\":", "\"isLogin\":true,\"mid\":42,\"wbi_img\":");
        try (RequestScope request = new RequestScope(logged::isActive)) {
            var authorizedResult = new BiliClient(CLOCK, authenticated, logged).resolve(new BiliTarget(BV, 2), BiliAudioSelector.Quality.HIGH, logged.accountScope(), request);
            check(authorizedResult.lease().belongsTo(logged.accountScope()));
            check(authenticated.requests.subList(0, 3).stream().allMatch(r -> r.getRequestProperty("Cookie").contains("COOKIE_SECRET")));
            check(authenticated.requests.getLast().getRequestProperty("Cookie") == null);
            int first=authenticated.requests.size();
            new BiliClient(CLOCK,authenticated,logged).resolve(new BiliTarget(BV,2),BiliAudioSelector.Quality.HIGH,logged.accountScope(),request);
            check(authenticated.requests.size()==first+3 && authenticated.requests.get(first).getURL().getPath().endsWith("/wbi/view"));
        }
        var replacement = new io.github.yghfv.saltneri.plugin.auth.AccountCredentials(io.github.yghfv.saltneri.plugin.auth.AccountPlatform.BILIBILI, "42", jar.snapshot(), CLOCK);
        Fixture wrongAccount = new Fixture(); wrongAccount.nav = authenticated.nav.replace("\"mid\":42", "\"mid\":43");
        try (RequestScope request = new RequestScope(replacement::isActive)) {
            fails(() -> new BiliClient(CLOCK, wrongAccount, replacement).resolve(new BiliTarget(BV, 2), BiliAudioSelector.Quality.HIGH, replacement.accountScope(), request));
            check(wrongAccount.requests.size()==1);
        } finally {replacement.retire();}
        logged.retire();
        try (RequestScope request = new RequestScope(() -> true)) {
            fails(() -> new BiliClient(CLOCK, authenticated, logged).resolve(new BiliTarget(BV, 2), BiliAudioSelector.Quality.HIGH, logged.accountScope(), request));
        }
        resolve(client); check(fixture.requests.size() == 7); // Cached nav key.
        class MutableClock extends Clock {
            Instant value = NOW;
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return value; }
        }
        MutableClock time = new MutableClock(); Fixture refresh = new Fixture();
        BiliClient refreshing = new BiliClient(time, refresh);
        resolve(refreshing); time.value = NOW.plusSeconds(601); resolve(refreshing); check(refresh.requests.size() == 8);
        for (BiliAudioSelector.Quality preference : List.of(BiliAudioSelector.Quality.DOLBY, BiliAudioSelector.Quality.HIRES)) {
            Fixture tagged = new Fixture();
            String stream = stream(1, 1200000, URL).replace("audio/mp4", preference == BiliAudioSelector.Quality.HIRES ? "audio/flac" : "audio/eac3");
            tagged.play = "{\"code\":0,\"data\":{\"timelength\":120000,\"dash\":{\"audio\":[],\""
                    + (preference == BiliAudioSelector.Quality.HIRES ? "flac" : "dolby") + "\":{\"audio\":"
                    + (preference == BiliAudioSelector.Quality.DOLBY ? "[" + stream + "]" : stream) + "}}}}";
            try (RequestScope scope = new RequestScope(() -> true)) {
                var selected = tagged.client().resolve(new BiliTarget(BV, 2), preference, "a", scope);
                check(selected.bitrateKbps() == 1200 && selected.mimeType().equals(preference == BiliAudioSelector.Quality.HIRES ? "audio/flac" : "audio/eac3"));
            }
        }
        Fixture camel = new Fixture(); camel.play = PLAY.replace("base_url", "baseUrl").replace("backup_url", "backupUrl").replace("mime_type", "mimeType");
        check(resolve(camel.client()).bitrateKbps() == 192);
        for (Map<String, String> headers : List.of(Map.of("Content-Type", "text/html"), Map.of("Content-Type", "application/json", "Content-Encoding", "gzip"),
                Map.of("Content-Type", "application/json", "Content-Length", "2097153"))) {
            Fixture invalid = new Fixture(); invalid.apiHeaders = headers; fails(() -> resolve(invalid.client()));
            check(invalid.requests.size() == 1 && invalid.requests.getFirst().reads == 0);
        }
        Fixture risk = new Fixture(); risk.apiStatus = 412; fails(() -> resolve(risk.client())); check(risk.requests.size() == 1);
        Fixture av = new Fixture();
        try (RequestScope scope = new RequestScope(() -> true)) { check(av.client().resolve(new BiliTarget("av170001", 2), BiliAudioSelector.Quality.HIGH, "a", scope).key().cid() == 20); }
        Fixture fallback = new Fixture(); fallback.status = uri -> uri.getHost().startsWith("upos-") ? 503 : 206;
        check(resolve(fallback.client()).lease().length() == 4096); check(fallback.requests.size() == 5);
        for (int status : List.of(403, 412, 429)) {
            Fixture denied = new Fixture(); denied.status = uri -> status; fails(() -> resolve(denied.client())); check(denied.requests.size() == 4);
        }
        for (String view : List.of(VIEW.replace("\"pay\":0", "\"pay\":1"), VIEW.replace("\"code\":0", "\"code\":-412"),
                VIEW.replace("\"cid\":20", "\"cid\":0"), VIEW.replace("\"page\":2", "\"page\":3"), VIEW.replace(BV, "BV27x411w7KC"),
                VIEW.replace("\"title\":", "\"is_upower_exclusive\":true,\"title\":"))) {
            Fixture invalid = new Fixture(); invalid.view = view; fails(() -> resolve(invalid.client())); check(invalid.requests.size() <= 2);
        }
        for (String play : List.of(PLAY.replace("\"code\":0", "\"code\":-352"), PLAY.replace("120000", "30000"),
                PLAY.replace("\"dash\":", "\"is_preview\":1,\"dash\":"), "{\"code\":0,\"data\":{\"timelength\":120000,\"durl\":[]}}",
                PLAY.replace("audio/mp4", "video/mp4"), PLAY.replace("192000", "192000.5"))) {
            Fixture invalid = new Fixture(); invalid.play = play; fails(() -> resolve(invalid.client())); check(invalid.requests.size() == 3);
        }
        for (Map<String, String> headers : List.of(Map.of("Content-Length", "2", "Content-Range", "bytes 0-0/99"),
                Map.of("Content-Length", "1", "Content-Range", "bytes 1-1/99"), Map.of("Content-Length", "1", "Content-Range", "bytes 0-0/2147483649"),
                Map.of("Content-Length", "1", "Content-Range", "bytes 0-0/99", "Content-Encoding", "gzip"))) {
            Fixture invalid = new Fixture(); invalid.probeHeaders = headers; fails(() -> resolve(invalid.client()));
        }
        Fixture truncated = new Fixture(); truncated.probeBody = new byte[0]; fails(() -> resolve(truncated.client()));
        Fixture deadline = new Fixture(); deadline.play = PLAY.replace("token=SECRET", "deadline=" + NOW.plusSeconds(60).getEpochSecond());
        check(resolve(deadline.client()).expiresAt().equals(NOW.plusSeconds(60)));
        Fixture expired = new Fixture(); expired.play = PLAY.replace("token=SECRET", "deadline=" + NOW.minusSeconds(1).getEpochSecond())
                .replace("https://backup.bilivideo.cn/audio.m4s", "https://backup.bilivideo.cn/audio.m4s?deadline=" + NOW.minusSeconds(1).getEpochSecond());
        fails(() -> resolve(expired.client())); check(expired.requests.size() == 3);
        Fixture redirect = new Fixture();
        redirect.status = uri -> uri.getPath().equals("/audio.m4s") ? 302 : 206;
        redirect.probeHeaders = Map.of("Location", "/next", "Content-Length", "1", "Content-Range", "bytes 0-0/4096");
        check(resolve(redirect.client()).lease().length() == 4096); check(redirect.requests.size() == 5);
        for(String location:List.of("https://backup.bilivideo.cn/next","https://"+"a".repeat(32)+".v.smtcdns.com/next")) {
            Fixture edge=new Fixture();edge.status=uri->uri.getPath().equals("/audio.m4s")?302:206;
            edge.probeHeaders=Map.of("Location",location,"Content-Length","1","Content-Range","bytes 0-0/4096");
            check(resolve(edge.client()).lease().length()==4096 && edge.requests.size()==5);
        }
        for (String location : List.of("https://evil/media", "http://upos-fixture.bilivideo.com/next",
                "https://evil.v.smtcdns.com/next","https://"+"a".repeat(32)+".v.smtcdns.com.evil.test/next",
                "https://"+"a".repeat(32)+".v.smtcdns.com:444/next","https://127.0.0.1/next")) {
            Fixture invalid = new Fixture(); invalid.status = uri -> 302; invalid.probeHeaders = Map.of("Location", location); fails(() -> resolve(invalid.client()));
        }
        Fixture anonymousDenied = new Fixture(); anonymousDenied.nav = NAV.replace("-101", "-412");
        fails(() -> resolve(anonymousDenied.client())); check(anonymousDenied.requests.size() == 1);
        AtomicBoolean active = new AtomicBoolean(true); Fixture cancelled = new Fixture();
        BiliClient cancelClient = new BiliClient(CLOCK, uri -> { active.set(false); return cancelled.open(uri); });
        try (RequestScope scope = new RequestScope(active::get)) { fails(() -> cancelClient.resolve(new BiliTarget(BV, 2), BiliAudioSelector.Quality.HIGH, "a", scope)); }
        check(cancelled.requests.size() == 1 && cancelled.requests.getFirst().disconnected);
        System.out.println("PASS: " + checks + " anonymous Bilibili checks (fake API/CDN, no playback)");
    }
}
