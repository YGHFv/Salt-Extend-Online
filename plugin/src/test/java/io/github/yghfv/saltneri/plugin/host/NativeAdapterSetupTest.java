package io.github.yghfv.saltneri.plugin.host;

import com.xuncorp.spw.workshop.api.hook.ComposableHook;
import com.xuncorp.spw.workshop.api.hook.ContentHook;
import com.xuncorp.spw.workshop.api.hook.HookHandle;
import com.xuncorp.spw.workshop.api.hook.HookRegistrar;
import com.xuncorp.spw.workshop.api.hook.MethodHook;
import com.xuncorp.voxzen.service.PlaybackController;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Initializes Salt's own audio engine in the isolated contract JVM. */
public final class NativeAdapterSetupTest {
    public static void main(String[] args) throws Exception {
        AmllPlaybackSourceTest.configureNativeLibraries();
        var loader = NativeAdapterSetupTest.class.getClassLoader();
        var profile = Salt1193Probe.inspect(loader, "1.21.0", "Steam");
        require(profile.matched(), profile.detail());
        var host = Salt1193EngineLink.nativeHost(loader, profile);
        Object player = host.player(host.service());
        Object properties = read(player, "\u0528");
        Object morvanium = read(read(player, "\u0788"), "\u0528");
        Object hash = read(player, "\u078b");
        Object originalPlayback = read(properties, "\u052f");
        Object originalMorvanium = read(morvanium, "\u0529");
        Object originalHash = read(hash, "\u052a");
        var hooks = new ResolvingHooks();
        var monitor = new NativePlaybackMonitor(loader, profile.mediaFactory());
        var controller = PlaybackController.INSTANCE;
        controller.changeVolume(0f);
        try (var runtime = Salt1193DiagnosticRuntime.open(loader, profile, hooks, () -> true)) {
            require(hooks.count >= 17, "Native startup hooks were not prepared");
            var playback = (List<?>) read(properties, "\u052f");
            require(playback != originalPlayback && !playback.isEmpty(), "Playback interceptor missing");
            Object interceptor = playback.getFirst();
            var preview = (List<?>) read(morvanium, "\u0529");
            var hashing = (List<?>) read(hash, "\u052a");
            require(preview != originalMorvanium && preview.getFirst() == interceptor, "Morvanium interceptor missing");
            require(hashing != originalHash && hashing.getFirst() == interceptor, "Audio hash interceptor missing");
            runtime.playTone();
            awaitDiagnosticPlayback(monitor);
        } finally {
            controller.stop();
        }
        require(read(properties, "\u052f") == originalPlayback, "Playback interceptors were not restored");
        require(read(morvanium, "\u0529") == originalMorvanium, "Morvanium interceptors were not restored");
        require(read(hash, "\u052a") == originalHash, "Audio hash interceptors were not restored");
        System.out.println("PASS: real Salt adapter setup, local diagnostic playback and interceptor restoration");
    }

    private static void awaitDiagnosticPlayback(NativePlaybackMonitor monitor) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        while (System.nanoTime() < end) {
            var state = monitor.read();
            if (state != null && state.fields()[5].startsWith("saltneri://diagnostic/")
                    && state.playing() && state.positionMs() > 0) return;
            Thread.sleep(25);
        }
        throw new AssertionError("Salt did not play the local diagnostic tone");
    }

    private static Object read(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    /** Uses Salt's real resolver while leaving class transformation to the Workshop tests. */
    private static final class ResolvingHooks extends HookRegistrar {
        private final Object resolver;
        private final Method resolve;
        private int count;

        ResolvingHooks() throws ReflectiveOperationException {
            Class<?> type = Class.forName("com.xuncorp.voxzen.workshop.hooks.\u052a");
            resolver = type.getField("\u037f").get(null);
            resolve = type.getMethod("\u037f", String.class, String.class, List.class);
        }

        @Override public HookHandle hookMethod(String owner, String name, List<String> types, MethodHook callback) {
            try {
                resolve.invoke(resolver, owner, name, types);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError("Salt could not resolve a playback hook", failure);
            }
            count++;
            return () -> {};
        }

        @Override public HookHandle afterComposable(String c, String m, String i, List<String> t, int p, ComposableHook h) {
            throw new AssertionError("Unexpected Compose hook");
        }

        @Override public HookHandle replaceComposable(String c, String m, String i, List<String> t, int p, ComposableHook h) {
            throw new AssertionError("Unexpected Compose hook");
        }

        @Override public <S> HookHandle appendContent(String c, String m, String i, String a, Class<S> s,
                                                      List<String> t, int p, ContentHook<S> h) {
            throw new AssertionError("Unexpected Compose hook");
        }
    }
}
