package io.github.yghfv.saltneri.plugin.host;

import com.xuncorp.spw.workshop.api.WorkshopApi;
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import io.github.yghfv.saltneri.plugin.library.Catalog;
import io.github.yghfv.saltneri.plugin.library.OnlinePlaybackController.Target;
import io.github.yghfv.saltneri.plugin.transport.LoopbackRangeServer;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.management.ObjectName;
import javax.management.StandardMBean;
import javax.management.openmbean.CompositeData;

/** Drives the Steam host's actual playback monitor with an isolated saved-track fixture. */
public final class AmllPlaybackSourceTest {
    public interface RebuiltPlayerMBean { boolean isActive(); }

    private static final String SOURCE = "dev.gaboron.spw:type=ExternalPlayback,version=1,provider=\"io.github.yghfv.saltneri.online\"";
    private static final String[] CONTROL = {"java.lang.String", "long", "java.lang.String", "java.lang.String", "long"};
    private static int checks;

    public static void main(String[] args) throws Exception {
        System.setProperty("isAotTraining", "true");
        var resources = Path.of(System.getProperty("skiko.library.path"), "resources");
        System.setProperty("compose.application.resources.dir", resources.toString());
        var nativePaths = Class.forName("com.xuncorp.pisces.\u078f");
        String[] setters = {"\u037f", "\u0528", "\u0529", "\u052a", "\u052b", "\u052c"};
        String[] libraries = {"bass.dll", "bass_fx.dll", "bassmix.dll", "basswasapi.dll", "bassasio.dll", "basscd.dll"};
        for (int i = 0; i < setters.length; i++) {
            nativePaths.getMethod(setters[i], String.class).invoke(null, resources.resolve(libraries[i]).toString());
        }
        var host = AmllPlaybackSourceTest.class.getClassLoader();
        var profile = Salt1193Probe.inspect(host, "1.20.0", "Steam");
        check(profile.matched(), "Steam host profile");
        var monitor = Class.forName("com.xuncorp.pisces.\u0795");
        var itemType = Class.forName("com.xuncorp.pisces.PiscesMediaItem");
        var progressType = Class.forName("com.xuncorp.pisces.\u0794$\u0528");
        var progress = progressType.getConstructor(long.class, long.class);
        var select = monitor.getMethod("\u037f", itemType);
        var setProgress = monitor.getMethod("\u037f", progressType);
        var setPlaying = monitor.getMethod("\u037f", boolean.class);

        var commands = new ArrayList<String>();
        var pending = new ArrayDeque<Runnable>();
        var playback = Proxy.newProxyInstance(host, new Class<?>[]{WorkshopApi.Playback.class}, (p, method, values) -> {
            commands.add(values == null ? method.getName() : method.getName() + " " + values[0]);
            return null;
        });
        var api = Proxy.newProxyInstance(host, new Class<?>[]{WorkshopApi.class}, (p, method, values) ->
                method.getName().equals("getPlayback") ? playback : null);
        var instance = WorkshopApi.Companion.getClass().getDeclaredField("instance");
        instance.setAccessible(true);
        Object previousApi = instance.get(null);

        var server = ManagementFactory.getPlatformMBeanServer();
        var source = new ObjectName(SOURCE);
        var rebuiltPlayer = new ObjectName("io.github.gaboron.amllspw:type=RebuiltPlayer,version=2");
        var root = Files.createTempDirectory("salt-amll-playback-");
        try (var store = new SavedTrackStore(root); var transport = new LoopbackRangeServer(() -> true);
             var bridge = AmllPlaybackSource.nativeSource(host, profile.mediaFactory(), () -> store, transport, pending::add)) {
            instance.set(null, api);
            var track = store.save(new Target(AccountPlatform.NETEASE, "123"), new Catalog.Item(
                    Catalog.Kind.TRACK, "123", "Saved copy", "Saved artist", 72000, true));
            var owned = profile.mediaFactory().create(
                    track.trackId(), "在线歌曲", "Fixture artist", "Fixture album", "Fixture artist", track.path());
            var foreign = profile.mediaFactory().create(
                    track.trackId(), "Other file", "", "", "", root.resolve("other.flac").toString());
            select.invoke(null, owned);
            setPlaying.invoke(null, false);
            setProgress.invoke(null, progress.newInstance(1200L, 0L));
            bridge.refresh();
            check(snapshot("Snapshot") == null, "Source stays idle without AMLL");

            server.registerMBean(new StandardMBean((RebuiltPlayerMBean) () -> true, RebuiltPlayerMBean.class), rebuiltPlayer);
            var lyricFetches = new AtomicInteger();
            String lrc = "[00:01.00]One\n[00:02.00]Two";
            try (var lyrics = OnlineLyrics.bind(track.trackId(), track.path(), () -> true, request -> {
                lyricFetches.incrementAndGet();
                return lrc;
            })) {
                bridge.refresh();
                var initial = snapshot("Snapshot");
                check(server.getAttribute(source, "ProtocolVersion").equals(1), "Protocol version");
                check(initial != null && initial.get("active").equals(true) && initial.get("playing").equals(false),
                        "Paused online track remains active");
                check(initial.get("usesHostQueue").equals(true), "Online tracks use Salt's current playback queue");
                check(initial.get("uri").equals(track.trackId()) && initial.get("title").equals("在线歌曲")
                        && initial.get("artist").equals("Fixture artist") && initial.get("album").equals("Fixture album"),
                        "Native track metadata");
                check(initial.get("durationMs").equals(72000L) && initial.get("positionMs").equals(1200L),
                        "Saved duration while host duration is unknown");
                check(initial.get("coverUrl").equals("") && snapshot("Lyrics") == null && lyricFetches.get() == 0,
                        "Publication does not block on artwork or request lyrics");

                byte[] png = PlaybackCoverContractTest.png();
                track.cover().replace(png);
                setProgress.invoke(null, progress.newInstance(2345L, 65000L));
                setPlaying.invoke(null, true);
                check(lrc.equals(OnlineLyrics.load(track.trackId(), track.path())), "Native lyrics load");
                bridge.refresh();
                var updated = snapshot("Snapshot");
                var cover = URI.create((String) updated.get("coverUrl"));
                check(cover.getHost().equals("127.0.0.1") && picture(cover, png), "Actual FLAC cover delivered by loopback");
                check(updated.get("playing").equals(true) && updated.get("positionMs").equals(2345L)
                        && updated.get("durationMs").equals(65000L), "Live playback clock replaces saved duration");
                check(updated.get("trackRevision").equals(initial.get("trackRevision"))
                        && (long) updated.get("revision") > (long) initial.get("revision"), "Metadata update retains track identity");
                var text = snapshot("Lyrics");
                check(text.get("content").equals(lrc) && text.get("format").equals("lrc")
                        && text.get("uri").equals(updated.get("uri")) && text.get("trackRevision").equals(updated.get("trackRevision"))
                        && text.equals(snapshot("SourceLyrics")) && lyricFetches.get() == 1, "Cached lyrics match published selection");

                check(control(updated, "seek", 100000L) && commands.isEmpty(), "Seek is accepted and queued");
                pending.remove().run();
                check(commands.equals(List.of("seekTo 65000")), "Seek clamped to the native duration");
                check(control(updated, "pause", 0L), "Pause queued");
                select.invoke(null, foreign);
                check(snapshot("Snapshot") == null && snapshot("Lyrics") == null,
                        "The previous selection is unavailable between watchdog samples");
                check(!control(updated, "play", 0L), "Same native ID with a foreign path cannot accept commands");
                pending.remove().run();
                check(commands.size() == 1, "Queued pause was discarded after selection changed");
                bridge.refresh();
                check(snapshot("Snapshot") == null && snapshot("Lyrics") == null && status(cover) == 404,
                        "Foreign track retires source data and artwork");

                select.invoke(null, owned);
                bridge.refresh();
                var resumed = snapshot("Snapshot");
                var lastCover = URI.create((String) resumed.get("coverUrl"));
                check(!control(updated, "next", 0L) && control(resumed, "pause", 0L), "Reactivated track gets a fresh identity");
                pending.remove().run();
                check(commands.equals(List.of("seekTo 65000", "pause")), "Current transport reaches Salt");
                server.unregisterMBean(rebuiltPlayer);
                check(snapshot("Snapshot") == null, "Queue ownership is withdrawn immediately when AMLL exits");
                bridge.refresh();
                check(snapshot("Snapshot") == null && !control(resumed, "next", 0L) && status(lastCover) == 404,
                        "AMLL removal retires the selection and artwork");
            }
        } finally {
            if (server.isRegistered(rebuiltPlayer)) server.unregisterMBean(rebuiltPlayer);
            instance.set(null, previousApi);
        }
        check(!server.isRegistered(source), "Source unregisters on close");
        System.out.println("PASS: " + checks + " AMLL source checks against the native Steam playback monitor");
    }

    private static CompositeData snapshot(String attribute) throws Exception {
        return (CompositeData) ManagementFactory.getPlatformMBeanServer().getAttribute(new ObjectName(SOURCE), attribute);
    }

    private static boolean control(CompositeData snapshot, String command, long value) throws Exception {
        return Boolean.TRUE.equals(ManagementFactory.getPlatformMBeanServer().invoke(new ObjectName(SOURCE), "control",
                new Object[]{snapshot.get("sessionId"), snapshot.get("trackRevision"), snapshot.get("uri"), command, value}, CONTROL));
    }

    private static HttpURLConnection connection(URI url) throws Exception {
        var connection = (HttpURLConnection) url.toURL().openConnection(java.net.Proxy.NO_PROXY);
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(2000);
        return connection;
    }

    private static boolean picture(URI url, byte[] png) throws Exception {
        var connection = connection(url);
        try (var input = connection.getInputStream()) {
            return "image/png".equals(connection.getContentType()) && Arrays.equals(input.readAllBytes(), png);
        } finally {
            connection.disconnect();
        }
    }

    private static int status(URI url) throws Exception {
        var connection = connection(url);
        try { return connection.getResponseCode(); }
        finally { connection.disconnect(); }
    }

    private static void check(boolean condition, String detail) {
        checks++;
        if (!condition) throw new AssertionError(detail);
    }
}
