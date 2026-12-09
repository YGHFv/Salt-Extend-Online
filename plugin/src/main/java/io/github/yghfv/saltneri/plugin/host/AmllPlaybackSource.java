package io.github.yghfv.saltneri.plugin.host;

import com.xuncorp.spw.workshop.api.WorkshopApi;
import io.github.yghfv.saltneri.plugin.transport.LoopbackRangeServer;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import javax.management.JMException;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import javax.management.StandardMBean;
import javax.management.openmbean.CompositeData;
import javax.management.openmbean.CompositeDataSupport;
import javax.management.openmbean.CompositeType;
import javax.management.openmbean.OpenDataException;
import javax.management.openmbean.OpenType;
import javax.management.openmbean.SimpleType;
import kotlinx.coroutines.flow.StateFlow;

/** Exposes the current virtual track to AMLL's ExternalPlayback v1 client. */
public final class AmllPlaybackSource implements AutoCloseable {
    private static final String PROVIDER = "io.github.yghfv.saltneri.online";
    private static final ObjectName SOURCE = objectName(
            "dev.gaboron.spw:type=ExternalPlayback,version=1,provider=" + ObjectName.quote(PROVIDER));
    private static final ObjectName SOURCES = objectName("dev.gaboron.spw:type=ExternalPlayback,version=1,*");
    private static final ObjectName PLAYER = objectName("io.github.gaboron.amllspw:type=RebuiltPlayer,version=2");
    private static final Set<String> COMMANDS = Set.of("play", "pause", "previous", "next", "seek", "volume");
    private static final long LEASE_NANOS = TimeUnit.SECONDS.toNanos(15);
    private static final String[] SNAPSHOT_FIELDS = {
            "provider", "sessionId", "uri", "revision", "trackRevision", "active", "playing", "title", "artist", "album",
            "coverUrl", "durationMs", "positionMs", "sampledAtNanos", "volumePercent", "playbackSpeed",
            "activatedAtNanos", "updatedAtNanos", "usesHostQueue"};
    private static final String[] LYRIC_FIELDS = {
            "sessionId", "trackRevision", "uri", "format", "content", "spl", "offsetMs", "revision"};
    private static final CompositeType SNAPSHOT = type("Snapshot", SNAPSHOT_FIELDS);
    private static final CompositeType LYRICS = type("Lyrics", LYRIC_FIELDS);

    public interface EndpointMBean {
        int getProtocolVersion();
        CompositeData getSnapshot();
        CompositeData getLyrics();
        CompositeData getSourceLyrics();
        boolean control(String sessionId, long trackRevision, String uri, String command, long value);
    }

    private record Track(String id, String path, String title, String artist, String album, PlaybackCoverFile cover) { }
    private record Sample(Track track, Object selection, long durationMs, long positionMs, boolean playing,
                          int volumePercent, double speed) { }
    private record Published(Track track, Object selection, long trackRevision, long updatedAt,
                             CompositeData snapshot, CompositeData lyrics) { }

    private final MBeanServer server = ManagementFactory.getPlatformMBeanServer();
    private final String session = UUID.randomUUID().toString();
    private final LoopbackRangeServer transport;
    private final Executor commands;
    private final Supplier<Sample> current;
    private final Supplier<Object> activeSelection;
    private final BiConsumer<String, Long> command;
    private AmllQueuePanel queuePanel;
    private volatile Published published;
    private boolean closed;
    private long revision, trackRevision, activatedAt, artworkRevision;
    private Track artworkTrack;
    private URI artwork;
    private String lyricText;
    private long lyricRevision;

    private AmllPlaybackSource(LoopbackRangeServer transport, Executor commands, Supplier<Sample> current,
                               Supplier<Object> activeSelection, BiConsumer<String, Long> command) throws JMException {
        this.transport = transport;
        this.commands = commands;
        this.current = current;
        this.activeSelection = activeSelection;
        this.command = command;
        server.registerMBean(new StandardMBean(new EndpointMBean() {
            @Override public int getProtocolVersion() { return 1; }
            @Override public CompositeData getSnapshot() {
                var value = activePublication();
                return value == null ? null : value.snapshot();
            }
            @Override public CompositeData getLyrics() {
                var value = activePublication();
                return value == null ? null : value.lyrics();
            }
            @Override public CompositeData getSourceLyrics() { return getLyrics(); }
            @Override public boolean control(String sessionId, long trackRevision, String uri, String name, long value) {
                return accept(sessionId, trackRevision, uri, name, value);
            }
        }, EndpointMBean.class), SOURCE);
    }

    public static boolean rebuiltPlayerActive() {
        try {
            var server = ManagementFactory.getPlatformMBeanServer();
            return server.isRegistered(PLAYER) && Boolean.TRUE.equals(server.getAttribute(PLAYER, "Active"));
        } catch (JMException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    static AmllPlaybackSource nativeSource(ClassLoader loader, Salt1193Probe.MediaFactory media,
            Supplier<SavedTrackStore> tracks, LoopbackRangeServer transport, Executor commands)
            throws ReflectiveOperationException, JMException {
        Class<?> monitor = Class.forName("com.xuncorp.pisces.\u0795", false, loader);
        var selection = (StateFlow<?>) monitor.getMethod("\u0528").invoke(null);
        var progress = (StateFlow<?>) monitor.getMethod("\u052a").invoke(null);
        var playing = (StateFlow<?>) monitor.getMethod("\u0529").invoke(null);
        Class<?> progressType = Class.forName("com.xuncorp.pisces.\u0794$\u0528", false, loader);
        var position = progressType.getMethod("\u037f");
        var duration = progressType.getMethod("\u0528");
        Class<?> configType = Class.forName("com.xuncorp.voxzen.util.AppConfig", false, loader);
        Object config = configType.getField("INSTANCE").get(null);
        var getVolume = configType.getMethod("getVolume");
        var updateVolume = configType.getMethod("updateVolume", float.class);
        Class<?> controllerType = Class.forName("com.xuncorp.voxzen.service.PlaybackController", false, loader);
        Object controller = controllerType.getField("INSTANCE").get(null);
        var getSpeed = controllerType.getMethod("getPlaybackSpeed");
        var changeVolume = controllerType.getMethod("changeVolume", float.class);

        var source = new AmllPlaybackSource(transport, commands, () -> {
            var store = tracks.get();
            Object item = selection.getValue();
            if (store == null || item == null) return null;
            try {
                var fields = media.read(item);
                var entry = store.find(fields[0], fields[5]);
                if (entry == null) return null;
                var track = new Track(fields[0], fields[5], fields[1], fields[2], fields[3], entry.cover());
                Object clock = progress.getValue();
                long total = (long) duration.invoke(clock);
                var sample = new Sample(track, item, total > 0 ? total : entry.duration(), (long) position.invoke(clock),
                        Boolean.TRUE.equals(playing.getValue()), Math.round((float) getVolume.invoke(config) * 100),
                        ((Number) getSpeed.invoke(controller)).doubleValue());
                return selection.getValue() == item ? sample : null;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                return null;
            }
        }, () -> tracks.get() == null ? null : selection.getValue(), (name, value) -> {
            var playback = WorkshopApi.playback();
            switch (name) {
                case "play" -> playback.play();
                case "pause" -> playback.pause();
                case "previous" -> playback.previous();
                case "next" -> playback.next();
                case "seek" -> playback.seekTo(value);
                case "volume" -> {
                    float volume = value / 100f;
                    try {
                        updateVolume.invoke(config, volume);
                        changeVolume.invoke(controller, volume);
                    } catch (ReflectiveOperationException unavailable) {
                        throw new IllegalStateException("Host volume unavailable", unavailable);
                    }
                }
            }
        });
        try {
            source.queuePanel = new AmllQueuePanel(loader, media, controller, source.server, PROVIDER,
                    source::publishedSelection, source::queueOwner, commands);
        } catch (ReflectiveOperationException | JMException | RuntimeException | LinkageError unavailable) {
            // A player without compatible native queue bindings can still use the playback metadata.
        }
        return source;
    }

    // Called by the playback watchdog. Artwork extraction runs outside the publication lock.
    void refresh() {
        refreshPlayback();
        if (queuePanel != null) queuePanel.refresh();
    }

    private void refreshPlayback() {
        Sample sample = server.isRegistered(PLAYER) ? current.get() : null;
        if (sample == null) {
            synchronized (this) { clear(); }
            return;
        }
        Track track = sample.track();
        long pictureRevision = track.cover().pictureRevision();
        boolean reloadArtwork = !sameTrack(track, artworkTrack) || artworkRevision != pictureRevision
                || artwork != null && !transport.isAvailable(artwork);
        byte[] png = reloadArtwork ? readCover(track.cover()) : null;
        String text = OnlineLyrics.cached(track.id(), track.path());
        synchronized (this) {
            if (closed) return;
            Sample latest = current.get();
            if (latest == null || latest.selection() != sample.selection()) {
                clear();
                return;
            }
            long now = System.nanoTime();
            boolean activate = published == null || !leaseValid(published, now);
            if (activate || latest.selection() != published.selection()) {
                if (activate) activatedAt = now;
                trackRevision++;
                lyricText = null;
            }
            if (reloadArtwork) {
                releaseArtwork();
                artworkTrack = track;
                artworkRevision = pictureRevision;
                if (png != null) {
                    try { artwork = transport.registerArtwork(png); }
                    catch (RuntimeException unavailable) { /* Publish track metadata even without artwork. */ }
                }
            }
            if (!Objects.equals(text, lyricText)) {
                lyricText = text;
                lyricRevision++;
            }
            long total = Math.max(0, latest.durationMs());
            long position = Math.clamp(latest.positionMs(), 0, total == 0 ? Long.MAX_VALUE : total);
            double speed = latest.speed();
            if (!Double.isFinite(speed) || speed < 0.1 || speed > 8) speed = 1;
            String uri = uri(track);
            CompositeData snapshot = data(SNAPSHOT, SNAPSHOT_FIELDS, PROVIDER, session, uri, ++revision, trackRevision, true, latest.playing(),
                    latest.track().title(), latest.track().artist(), latest.track().album(), artwork == null ? "" : artwork.toString(),
                    total, position, now, Math.clamp(latest.volumePercent(), 0, 100), speed, activatedAt, now, true);
            CompositeData lyrics = text == null ? null
                    : data(LYRICS, LYRIC_FIELDS, session, trackRevision, uri, "lrc", text, text, 0L, lyricRevision);
            published = new Published(track, latest.selection(), trackRevision, now, snapshot, lyrics);
        }
    }

    private boolean accept(String expectedSession, long expectedRevision, String expectedUri, String name, long value) {
        Published expected = published;
        if (expected == null || !session.equals(expectedSession) || expected.trackRevision() != expectedRevision
                || !uri(expected.track()).equals(expectedUri) || name == null || !COMMANDS.contains(name)) return false;
        if (currentSelection(expected) == null) return false;
        try {
            commands.execute(() -> {
                var actual = currentSelection(expected);
                if (actual == null) return;
                long limit = actual.durationMs() > 0 ? actual.durationMs() : Long.MAX_VALUE;
                long argument = switch (name) {
                    case "seek" -> Math.clamp(value, 0, limit);
                    case "volume" -> Math.clamp(value, 0, 100);
                    default -> 0;
                };
                try { command.accept(name, argument); }
                catch (RuntimeException | LinkageError unavailable) { /* The next sample reports host state. */ }
            });
            return true;
        } catch (RejectedExecutionException stopped) {
            return false;
        }
    }

    private Sample currentSelection(Published expected) {
        var selected = activePublication();
        if (selected == null || selected.trackRevision() != expected.trackRevision()) return null;
        var actual = current.get();
        return actual != null && actual.selection() == expected.selection() ? actual : null;
    }

    private Published activePublication() {
        var value = published;
        // A queue action can arrive between the native selection change and the next watchdog tick.
        return value != null && leaseValid(value, System.nanoTime()) && server.isRegistered(PLAYER)
                && activeSelection.get() == value.selection() ? value : null;
    }

    private Object publishedSelection() {
        var value = activePublication();
        return value == null ? null : value.selection();
    }

    private Object queueOwner() {
        var value = activePublication();
        if (value == null || !rebuiltPlayerActive()) return null;
        long activated = (long) value.snapshot().get("activatedAtNanos");
        // AMLL uses the most recently activated source, with the canonical name as its tie-breaker.
        for (ObjectName other : server.queryNames(SOURCES, null)) {
            if (SOURCE.equals(other)) continue;
            try {
                if (!Integer.valueOf(1).equals(server.getAttribute(other, "ProtocolVersion"))
                        || !(server.getAttribute(other, "Snapshot") instanceof CompositeData snapshot)
                        || !Boolean.TRUE.equals(snapshot.get("active"))) continue;
                long updated = snapshot.get("updatedAtNanos") instanceof Number number ? number.longValue() : 0;
                long age = System.nanoTime() - updated;
                if (updated != 0 && (age < 0 || age > LEASE_NANOS)) continue;
                if (blank(snapshot, "provider") || blank(snapshot, "sessionId") || blank(snapshot, "uri")) continue;
                long priority = snapshot.get("activatedAtNanos") instanceof Number number ? number.longValue() : 0;
                if (priority > activated || priority == activated && other.getCanonicalName().compareTo(SOURCE.getCanonicalName()) > 0)
                    return null;
            } catch (JMException | RuntimeException unavailable) { /* A retired or invalid source cannot own playback. */ }
        }
        return publishedSelection() == value.selection() ? value.selection() : null;
    }

    private static boolean blank(CompositeData snapshot, String field) {
        return !(snapshot.get(field) instanceof String text) || text.isBlank();
    }

    private static boolean leaseValid(Published value, long now) {
        return now - value.updatedAt() <= LEASE_NANOS;
    }

    private static boolean sameTrack(Track first, Track second) {
        return second != null && first.id().equals(second.id()) && first.path().equals(second.path());
    }

    private static String uri(Track track) { return track.id(); }

    private static byte[] readCover(PlaybackCoverFile cover) {
        try {
            if (!cover.hasPicture()) return null;
            var location = com.xuncorp.spc.v.Vri.\u037f.\u037f(cover.path());
            return com.xuncorp.voxzen.tag.TagParser.INSTANCE.readImageToByteArray(location);
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private void releaseArtwork() {
        if (artwork != null) transport.revoke(artwork);
        artwork = null;
        artworkTrack = null;
    }

    private void clear() {
        published = null;
        lyricText = null;
        releaseArtwork();
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        clear();
        if (queuePanel != null) queuePanel.close();
        try { server.unregisterMBean(SOURCE); }
        catch (JMException ignored) { }
    }

    private static ObjectName objectName(String name) {
        try { return new ObjectName(name); }
        catch (JMException invalid) { throw new ExceptionInInitializerError(invalid); }
    }

    private static CompositeType type(String name, String... fields) {
        OpenType<?>[] types = new OpenType<?>[fields.length];
        for (int i = 0; i < fields.length; i++) {
            types[i] = switch (fields[i]) {
                case "active", "playing", "usesHostQueue" -> SimpleType.BOOLEAN;
                case "volumePercent" -> SimpleType.INTEGER;
                case "playbackSpeed" -> SimpleType.DOUBLE;
                case "revision", "trackRevision", "durationMs", "positionMs", "sampledAtNanos",
                        "activatedAtNanos", "updatedAtNanos", "offsetMs" -> SimpleType.LONG;
                default -> SimpleType.STRING;
            };
        }
        try { return new CompositeType(name, name, fields, fields, types); }
        catch (OpenDataException invalid) { throw new ExceptionInInitializerError(invalid); }
    }

    private static CompositeData data(CompositeType type, String[] fields, Object... values) {
        try { return new CompositeDataSupport(type, fields, values); }
        catch (OpenDataException invalid) { throw new IllegalStateException(invalid); }
    }
}
