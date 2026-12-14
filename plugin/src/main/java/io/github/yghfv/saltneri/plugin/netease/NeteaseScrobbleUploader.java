package io.github.yghfv.saltneri.plugin.netease;

import io.github.yghfv.saltneri.plugin.auth.AccountCredentials;
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import io.github.yghfv.saltneri.plugin.auth.ScopedCookies;
import io.github.yghfv.saltneri.plugin.net.BoundedJson;
import io.github.yghfv.saltneri.plugin.net.JsonResponse;
import io.github.yghfv.saltneri.plugin.net.PinnedHttpsConnection;
import io.github.yghfv.saltneri.plugin.net.RequestScope;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.spec.ChaCha20ParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class NeteaseScrobbleUploader {
    private static final URI UPLOAD = URI.create("https://clientlog3.music.163.com/api/clientlog/encrypt/upload?multiupload=true");
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 Safari/537.36 "
            + "Chrome/91.0.4472.164 NeteaseMusicDesktop/3.1.35";
    private static final String SEPARATOR = "\u0001";
    private static final String DEVICE_NAME = "Salt Extend Online";
    private static final String RSA_MODULUS = "fd90bd466ff9bc8a3fec2fbcf263b90d5c564879fa5d7aab89b31c1d5cb4139d";
    interface Post { HttpURLConnection open(URI uri, byte[] body, String boundary) throws IOException; }
    private final Post post;
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;

    public NeteaseScrobbleUploader() { this(PinnedHttpsConnection::neteaseClientLogPost, Clock.systemUTC()); }
    NeteaseScrobbleUploader(Post post, Clock clock) {
        this.post = Objects.requireNonNull(post);
        this.clock = Objects.requireNonNull(clock);
    }

    public void upload(AccountCredentials account, long songId, long listenedSec, long durationSec,
                       boolean completed, RequestScope scope) throws IOException {
        if (account == null || account.platform() != AccountPlatform.NETEASE || songId <= 0 || listenedSec <= 0)
            throw new IllegalArgumentException("Verified NetEase listen required");
        scope.check();
        var cookies = new ScopedCookies(AccountPlatform.NETEASE, clock);
        cookies.restore(account.cookieSnapshot());
        String musicU = cookies.value(UPLOAD, "MUSIC_U");
        if (musicU.isBlank()) throw new IOException("NetEase session is not authenticated");
        long now = clock.millis();
        String deviceId = deviceId(musicU, DEVICE_NAME);
        Map<String, String> profile = profile(cookies, musicU, deviceId, now);
        long listened = Math.max(1L, durationSec > 0 ? Math.min(listenedSec, durationSec) : listenedSec);
        long resourceTime = Math.max(1L, durationSec > 0 ? durationSec : listened);
        List<String> records = List.of(
                record(now / 1000L, "_plv", fields(songId, resourceTime, listened, completed, true)),
                record(now / 1000L, "_pld", fields(songId, resourceTime, listened, completed, false)));
        for (String record : records) {
            scope.check();
            if (!account.isActive()) throw new IOException("NetEase session expired");
            uploadRecord(scope, profile, record);
        }
    }

    private void uploadRecord(RequestScope scope, Map<String, String> profile, String record) throws IOException {
        String fileName = "op_" + (10000 + random.nextInt(90000)) + "_0_" + (1L + random.nextLong(0xffffffffL));
        byte[] payload = encrypt(BoundedJson.encode(profile), record.getBytes(StandardCharsets.UTF_8), random);
        byte[] boundaryBytes = new byte[16];
        random.nextBytes(boundaryBytes);
        String boundary = "saltneri-" + HexFormat.of().formatHex(boundaryBytes);
        byte[] body = multipart(boundary, fileName, payload);
        var connection = post.open(UPLOAD, body, boundary);
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("Referer", "https://music.163.com/di");
        connection.setRequestProperty("Cookie", cookieHeader(profile));
        scope.attach(connection);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("NetEase history upload rejected");
            var result = JsonResponse.read(connection, scope, false);
            if (BoundedJson.integer(result.get("code")) != 200) throw new IOException("NetEase history upload not accepted");
            var data = BoundedJson.object(result.get("data"));
            var accepted = BoundedJson.array(data.get("successfiles"));
            if (accepted.stream().noneMatch(fileName::equals)) throw new IOException("NetEase history log not accepted");
        } finally {
            scope.release(connection);
        }
    }

    private static Map<String, String> profile(ScopedCookies cookies, String musicU, String deviceId, long now) throws IOException {
        Map<String, String> session = new LinkedHashMap<>();
        for (String name : List.of("JSESSIONID-WYYY", "NMTID", "__csrf", "_ntes_nnid", "_ntes_nuid"))
            session.put(name, cookies.value(UPLOAD, name));
        if (session.get("_ntes_nnid").isEmpty()) session.put("_ntes_nnid", ",");
        session.put("MUSIC_U", musicU);
        session.put("WEVNSM", "1.0.0");
        String deviceCookie = cookies.value(UPLOAD, "WNMCID");
        session.put("WNMCID", deviceCookie.isBlank()
                ? deviceId.substring(0, 6).toLowerCase(Locale.ROOT) + "." + now + ".01.0" : deviceCookie);
        session.put("_iuqxldmzr_", "33");
        session.put("appver", "3.1.35.205293");
        session.put("channel", "netease");
        session.put("clientSign", "");
        session.put("deviceId", deviceId);
        session.put("mode", DEVICE_NAME);
        session.put("ntes_kaola_ad", "1");
        session.put("os", "pc");
        session.put("osver", "Microsoft-Windows-10-Professional-build-19045-64bit");
        return session;
    }

    static Map<String, Object> fields(long id, long duration, long listened, boolean completed, boolean view) {
        var fields = new LinkedHashMap<String, Object>();
        fields.put("mode", "circulation"); fields.put("download", 0); fields.put("alg", ""); fields.put("status", "front");
        fields.put("id", Long.toString(id)); fields.put("type", "song"); fields.put("is_listentogether", 0);
        fields.put("source", "list"); fields.put("is_heart", 0); fields.put("resource_ratio", "");
        fields.put("resource_time", duration); fields.put("musiceffect_id", ""); fields.put("file", 4);
        fields.put("rightSource", 0); fields.put("sourceId", Long.toString(id)); fields.put("sourcetype", "track");
        fields.put("libra_abt", ""); fields.put("channel", "netease"); fields.put("curStartChannel", "");
        fields.put("app_mode", view ? 2 : 1);
        if (!view) {
            fields.put("time", listened); fields.put("realtime", listened);
            fields.put("end", completed ? "playend" : "interrupt");
        }
        return fields;
    }

    private static String record(long now, String action, Map<String, Object> data) throws IOException {
        return now + SEPARATOR + action + SEPARATOR + new String(BoundedJson.encode(data), StandardCharsets.UTF_8);
    }

    private static String deviceId(String musicU, String deviceName) throws IOException {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(("salt-extend-history:" + deviceName + '\0' + musicU).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().withUpperCase().formatHex(hash, 0, 16);
        } catch (java.security.GeneralSecurityException failure) { throw new IOException("NetEase device identity unavailable"); }
    }

    private static String cookieHeader(Map<String, String> profile) {
        var values = new LinkedHashMap<>(profile);
        values.put("__remember_me", "true");
        return values.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue().replace(" ", "%20"))
                .collect(java.util.stream.Collectors.joining("; "));
    }

    private static byte[] multipart(String boundary, String fileName, byte[] payload) throws IOException {
        var body = new ByteArrayOutputStream(payload.length + 256);
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                + fileName + "\"\r\nContent-Type: multipart/form-data\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        body.write(payload);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return body.toByteArray();
    }

    private static byte[] encrypt(byte[] meta, byte[] body, SecureRandom random) throws IOException {
        byte[] key = new byte[32], uuid = new byte[16];
        random.nextBytes(key); random.nextBytes(uuid);
        uuid[6] = (byte) ((uuid[6] & 0x0f) | 0x40); uuid[8] = (byte) ((uuid[8] & 0x3f) | 0x80);
        return encode(meta, body, key, uuid, random.nextInt(0x10000));
    }

    static byte[] encode(byte[] meta, byte[] body, byte[] key, byte[] uuid, int sequence) throws IOException {
        if (meta.length > 16384 || body.length > 8192) throw new IOException("History record too large");
        if ((key[0] & 255) >= 0xa3) key[0] = (byte) 0xa2;
        byte[] wrapped = new java.math.BigInteger(1, key).modPow(java.math.BigInteger.valueOf(65537),
                new java.math.BigInteger(RSA_MODULUS, 16)).toByteArray();
        byte[] wrappedKey = new byte[32];
        System.arraycopy(wrapped, Math.max(0, wrapped.length - 32), wrappedKey, Math.max(0, 32 - wrapped.length), Math.min(32, wrapped.length));
        int counter = ByteBuffer.wrap(uuid).order(ByteOrder.LITTLE_ENDIAN).getInt(12) >>> 2;
        var params = new ChaCha20ParameterSpec(Arrays.copyOf(uuid, 12), counter);
        byte[] metaCipher = chacha20(wrappedKey, params, meta);
        byte[] frame = chacha20(key, params, zstdRawFrame(body));
        int headerSize = 74 + metaCipher.length, tailSize = 6 + frame.length;
        return ByteBuffer.allocate(headerSize + tailSize).order(ByteOrder.LITTLE_ENDIAN)
                .put("NCBL".getBytes(StandardCharsets.US_ASCII)).putInt(3).putShort((short) headerSize)
                .put(uuid).put(wrappedKey).putInt(sequence).putInt(sequence).putInt(tailSize)
                .putShort((short) 0x4343).putShort((short) metaCipher.length).put(metaCipher)
                .putShort((short) frame.length).putInt(sequence).put(frame).array();
    }

    private static byte[] zstdRawFrame(byte[] input) {
        int lastBlock = (input.length << 3) | 1;
        return ByteBuffer.allocate(12 + input.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0xfd2fb528).put((byte) 0xa0).putInt(input.length)
                .putShort((short) lastBlock).put((byte) (lastBlock >>> 16)).put(input).array();
    }

    private static byte[] chacha20(byte[] key, ChaCha20ParameterSpec params, byte[] input) throws IOException {
        try {
            var cipher = Cipher.getInstance("ChaCha20");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "ChaCha20"), params);
            return cipher.doFinal(input);
        } catch (java.security.GeneralSecurityException failure) { throw new IOException("History encoding unavailable", failure); }
    }
}
