package io.github.yghfv.saltneri.plugin.host;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/** Passive profile check: never reads controller singletons or changes native state. */
public final class Salt1193Probe {
    private static final String RESOURCE = "/host-profiles/windows-steam-1.20.0.properties";
    private static final String ITEM = "com.xuncorp.pisces.PiscesMediaItem";
    private static final String CONTROLLER = "com.xuncorp.voxzen.service.PlaybackController";
    private static final String INTERCEPTOR = "com.xuncorp.pisces.bass.BassStreamInterceptor";
    private static final String STREAM = "com.xuncorp.voxzen.cast.HttpRangeBassStream";
    private static final String OWNER = "com.xuncorp.voxzen.cast.HttpRangeStreamOwner";
    private static final String TAGS = "com.xuncorp.voxzen.tag.TagParser";

    public record Result(boolean matched, String detail, MediaFactory mediaFactory) {}

    /** Validated constructor mapping only; creating an item does not enqueue it. */
    public static final class MediaFactory {
        private final Constructor<?> constructor;
        private final Method[] getters;

        private MediaFactory(Constructor<?> constructor, Method[] getters) {
            this.constructor = constructor;
            this.getters = getters.clone();
        }

        public Object create(String id, String title, String artist, String album, String albumArtist, String path)
                throws ReflectiveOperationException {
            return constructor.newInstance(id, title, artist, album, albumArtist, path);
        }

        public String[] read(Object item) throws ReflectiveOperationException {
            String[] values = new String[getters.length];
            for (int i = 0; i < getters.length; i++) values[i] = (String) getters[i].invoke(item);
            return values;
        }
    }

    private Salt1193Probe() {}

    public static Result inspect(ClassLoader hostLoader, String version, String channel) {
        try {
            Properties profile = new Properties();
            try (InputStream input = Salt1193Probe.class.getResourceAsStream(RESOURCE)) {
                if (input == null) throw new IOException("Missing host capability list");
                profile.load(input);
            }
            Map<String, Class<?>> classes = new HashMap<>();
            int verified = 0;
            for (String key : profile.stringPropertyNames()) {
                if (!key.startsWith("class.")) continue;
                String name = key.substring(6);
                // Initialization would start the audio service for PlaybackController.
                classes.put(name, Class.forName(name, false, hostLoader));
                verified++;
            }
            if (verified != 20) throw new IOException("Incomplete host profile");
            Class<?> item = classes.get(ITEM);
            Constructor<?> constructor = item.getConstructor(String.class, String.class, String.class,
                    String.class, String.class, String.class);
            String[] names = {"\u037f", "\u0528", "\u0529", "\u052a", "\u052b", "\u052c"};
            Method[] getters = new Method[names.length];
            for (int i = 0; i < names.length; i++) getters[i] = method(item, names[i], String.class);
            method(classes.get(CONTROLLER), "setPlaybackQueue", void.class, java.util.List.class, int.class);
            method(classes.get(CONTROLLER), "addToPlay", void.class, item);
            method(classes.get(CONTROLLER), "play", void.class);
            method(classes.get(CONTROLLER), "refreshCurrentCover", void.class);
            Class<?> service = classes.get("com.xuncorp.voxzen.service.PlaybackService");
            Class<?> simple = classes.get("androidx.compose.ui.\u0cbd");
            Class<?> player = classes.get("com.xuncorp.pisces.PiscesPlayer");
            // Obfuscated names can survive an update while referring to unrelated getters.
            // Validate command and selection return types before any playback hook is installed.
            method(player, "\u0796", item);
            if (!player.getMethod("\u0798").getReturnType().isEnum())
                throw new IllegalArgumentException("Unsupported player state");
            for (String command : new String[]{"\u07fe", "\u07ff", "\u0860", "\u0861", "\u0862", "\u0863"})
                method(player, command, Object.class);
            method(player, "\u0529", Object.class, long.class);
            method(player, "\u052a", Object.class, long.class);
            method(player, "\u0529", Object.class, item);
            method(player, "\u0588", Object.class, Class.forName("kotlin.coroutines.Continuation", false, hostLoader));
            Method loaded = player.getDeclaredMethod("\u07a3");
            if (loaded.getReturnType() != void.class || Modifier.isStatic(loaded.getModifiers()))
                throw new IllegalArgumentException("Unsupported loaded callback");
            if (service.getSuperclass() != simple) throw new IllegalArgumentException("Player service superclass changed");
            method(simple, "getPlayer", player);
            var serviceField = classes.get(CONTROLLER).getDeclaredField("service");
            if (serviceField.getType() != service || !Modifier.isStatic(serviceField.getModifiers())
                    || !Modifier.isFinal(serviceField.getModifiers())) throw new IllegalArgumentException("Controller service changed");
            var playerField = simple.getDeclaredField("player");
            if (playerField.getType() != player || !Modifier.isFinal(playerField.getModifiers())) {
                throw new IllegalArgumentException("Player lifetime changed");
            }
            Method onPlayerSet = service.getDeclaredMethod("onPlayerSet", player);
            if (onPlayerSet.getReturnType() != void.class || Modifier.isStatic(onPlayerSet.getModifiers())
                    || Modifier.isAbstract(onPlayerSet.getModifiers()) || Modifier.isNative(onPlayerSet.getModifiers())) {
                throw new IllegalArgumentException("Unsupported player callback");
            }
            Class<?> interceptor = classes.get(INTERCEPTOR);
            if (!interceptor.isInterface()) throw new IllegalArgumentException("Stream interceptor is not an interface");
            method(interceptor, "createStream-_2kQ-ls", Object.class,
                    Class.forName("com.xuncorp.pisces.PlatformContext", false, hostLoader), item,
                    long.class, long.class, int.class,
                    Class.forName("kotlin.coroutines.Continuation", false, hostLoader));
            method(classes.get(STREAM), "create-0E7RQCE", Object.class, String.class, int.class, classes.get(OWNER));
            method(classes.get(TAGS), "readImage-0E7RQCE", Object.class, String.class, int.class, int.class);
            method(classes.get(TAGS), "readImageToByteArray", byte[].class, classes.get("com.xuncorp.spc.v.Vri"));
            method(classes.get(TAGS), "readImageToByteArrayOrThrow$Voxzen_composeApp", byte[].class,
                    classes.get("com.xuncorp.spc.v.Vri"));
            return new Result(true, "Host " + channel + " " + version + ": required native entry signatures match (no version/hash lock); "
                    + "online playback is not connected", new MediaFactory(constructor, getters));
        } catch (ReflectiveOperationException | IOException | LinkageError | IllegalArgumentException | SecurityException failure) {
            return new Result(false, "Host probe failed: " + failure.getClass().getSimpleName(), null);
        }
    }

    private static Method method(Class<?> type, String name, Class<?> result, Class<?>... parameters)
            throws NoSuchMethodException {
        Method method = type.getMethod(name, parameters);
        if (method.getReturnType() != result || Modifier.isStatic(method.getModifiers())) {
            throw new IllegalArgumentException("Host method signature changed: " + name);
        }
        return method;
    }

}
