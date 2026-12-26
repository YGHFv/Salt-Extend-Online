package io.github.yghfv.saltneri.core;

import java.util.Objects;
import java.util.regex.Pattern;

/** A logical identity, never an expiring CDN URL or a Salt database ID. */
public record TrackKey(Platform platform, String remoteId, long cid) {
    private static final Pattern BVID = Pattern.compile("BV[0-9A-Za-z]{10}");
    private static final Pattern AUDIO_ID = Pattern.compile("au[1-9][0-9]{0,18}");
    private static final Pattern SONG_ID = Pattern.compile("[1-9][0-9]*");

    public enum Platform { NETEASE, BILIBILI, QQMUSIC, KUGOU, APPLEMUSIC }

    public TrackKey {
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(remoteId, "remoteId");
        if(platform==Platform.APPLEMUSIC && (!remoteId.matches("[a-z]{2}:[1-9][0-9]{0,18}") || cid!=0))
            throw new IllegalArgumentException("Apple Music requires storefront and catalog song ID");
        if(platform==Platform.KUGOU && (!remoteId.matches("[A-F0-9]{32}") || cid!=0))throw new IllegalArgumentException("Kugou requires an audio hash");
        if (platform == Platform.QQMUSIC && (!remoteId.matches("[A-Za-z0-9]{14}") || cid != 0)) {
            throw new IllegalArgumentException("QQ Music requires a song MID and no cid");
        }
        if (platform == Platform.NETEASE && (!SONG_ID.matcher(remoteId).matches() || cid != 0)) {
            throw new IllegalArgumentException("NetEase requires a positive song ID and no cid");
        }
        if (platform == Platform.BILIBILI) {
            boolean video = BVID.matcher(remoteId).matches() && cid > 0;
            boolean audio = AUDIO_ID.matcher(remoteId).matches() && cid == 0;
            if (!video && !audio) {
                throw new IllegalArgumentException("Bilibili requires a BVID with positive cid or an audio ID with no cid");
            }
            if (audio) { try { Long.parseLong(remoteId.substring(2)); } catch (NumberFormatException failure) { throw new IllegalArgumentException("Invalid Bilibili audio ID", failure); } }
        }
    }

    public static TrackKey netease(String songId) {
        return new TrackKey(Platform.NETEASE, songId, 0);
    }

    public static TrackKey bilibili(String bvid, long cid) {
        return new TrackKey(Platform.BILIBILI, bvid, cid);
    }

    public static TrackKey bilibiliAudio(String audioId) {
        if (audioId == null || !AUDIO_ID.matcher(audioId).matches()) throw new IllegalArgumentException("Bilibili audio requires an au<sid> ID");
        return new TrackKey(Platform.BILIBILI, audioId, 0);
    }

    public static TrackKey bilibiliAudio(long sid) {
        if (sid <= 0) throw new IllegalArgumentException("Bilibili audio requires a positive sid");
        return new TrackKey(Platform.BILIBILI, "au" + sid, 0);
    }

    public boolean isBilibiliAudio() { return platform == Platform.BILIBILI && cid == 0; }
    /** Numeric sid for a Bilibili audio key; throws for video or other platforms. */
    public long bilibiliAudioSid() {
        if (!isBilibiliAudio()) throw new IllegalStateException("Not a Bilibili audio key");
        return Long.parseLong(remoteId.substring(2));
    }

    public static TrackKey qqmusic(String mid) { return new TrackKey(Platform.QQMUSIC, mid, 0); }
    public static TrackKey kugou(String hash) {return new TrackKey(Platform.KUGOU,hash.toUpperCase(java.util.Locale.ROOT),0);}
    public static TrackKey appleMusic(String target) {return new TrackKey(Platform.APPLEMUSIC,target,0);}

    public String stableId() {
        return switch (platform) {
            case NETEASE -> "netease:song:" + remoteId;
            case BILIBILI -> cid == 0
                    ? "bilibili:audio:" + remoteId.substring(2)
                    : "bilibili:video:" + remoteId + ":cid:" + cid;
            case QQMUSIC -> "qqmusic:song:" + remoteId;
            case KUGOU -> "kugou:song:" + remoteId;
            case APPLEMUSIC -> "applemusic:song:" + remoteId;
        };
    }
}
