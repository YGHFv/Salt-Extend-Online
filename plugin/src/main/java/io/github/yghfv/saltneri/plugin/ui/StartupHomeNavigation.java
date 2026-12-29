package io.github.yghfv.saltneri.plugin.ui;

import androidx.compose.runtime.Composer;
import androidx.compose.runtime.MutableState;
import androidx.compose.runtime.SnapshotStateKt;
import com.xuncorp.voxzen.ui.navigation.AppNavigationKt;
import com.xuncorp.voxzen.ui.navigation.Navigator;
import com.xuncorp.voxzen.ui.navigation.ScreenRoute;
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import io.github.yghfv.saltneri.plugin.host.SaltPlaylistGateway;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import kotlin.Unit;
import kotlin.jvm.functions.Function2;

/** Choose the initial entry before Salt composes its navigation display or starts a transition. */
public final class StartupHomeNavigation implements AutoCloseable {
    static final String SINGLETON = "com.xuncorp.voxzen.ui.navigation.ComposableSingletons$AppNavigationKt";
    static final String GETTER = "getLambda$1545829164$Voxzen_composeApp";
    private final SaltPageContentBinding binding;
    private final BooleanSupplier active;
    private final Predicate<String> playlistExists;
    private final MutableState<ScreenRoute> destination = SnapshotStateKt.mutableStateOf(null, SnapshotStateKt.structuralEqualityPolicy());
    private final MutableState<SaltNativeUi> pages = SnapshotStateKt.mutableStateOf(null, SnapshotStateKt.referentialEqualityPolicy());
    private final MutableState<Boolean> finished = SnapshotStateKt.mutableStateOf(false, SnapshotStateKt.structuralEqualityPolicy());
    private ExecutorService lookup;
    private volatile NavigationPreferences preferences;
    private volatile boolean closed;
    private Navigator initialNavigator;
    private List<?> initialStack;

    public StartupHomeNavigation(ClassLoader host, BooleanSupplier active) throws ReflectiveOperationException {
        this(host, active, id -> {
            try { return new SaltPlaylistGateway(host).choices(3000).stream().anyMatch(p -> id.equals(p.id())); }
            catch (Exception unavailable) { return false; }
        });
    }
    StartupHomeNavigation(ClassLoader host, BooleanSupplier active, Predicate<String> playlistExists) throws ReflectiveOperationException {
        this.active = active;
        this.playlistExists = playlistExists;
        var provider = Class.forName("io.github.yghfv.saltneri.plugin.ui.SaltNativeContent")
                .getMethod("startupProvider", StartupHomeNavigation.class, Object.class);
        binding = new SaltPageContentBinding(host, SINGLETON, GETTER, Function2.class, original -> {
            try { return provider.invoke(null, this, original); }
            catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
        }, active);
        binding.install();
    }
    public void configure(NavigationPreferences preferences) {
        this.preferences = preferences;
        String home = preferences.initial();
        if (home.startsWith("playlist:")) {
            String id = home.substring("playlist:".length());
            lookup = Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "salt-extend-home");
                thread.setDaemon(true);
                return thread;
            });
            lookup.execute(() -> {
                ScreenRoute route = ScreenRoute.Track.INSTANCE;
                try {
                    if (active.getAsBoolean() && playlistExists.test(id)) route = new ScreenRoute.PlaylistContent(id);
                } finally {
                    if (!closed) destination.setValue(route);
                }
            });
            lookup.shutdown();
        } else if (NavigationPreferences.TRACK.equals(home)) {
            destination.setValue(ScreenRoute.Track.INSTANCE);
        } else {
            destination.setValue(new ScreenRoute.ModConfigContent(SaltNativeUi.PLUGIN_ID + "/native/" + AccountPlatform.valueOf(home).name()));
        }
    }
    public void pagesReady(SaltNativeUi ui) { pages.setValue(ui); }

    public Navigator navigator(Composer composer) { return composer.consume(AppNavigationKt.getLocalNavigator()); }

    public void remember(Navigator navigator, Object route) {
        NavigationPreferences config = preferences;
        if (closed || config == null || !active.getAsBoolean()) return;
        List<?> stack = navigator.getNavBackStack();
        if (stack.isEmpty() || !stack.getLast().equals(route)) return;
        if (route == ScreenRoute.Track.INSTANCE) config.remember(NavigationPreferences.TRACK);
        else if (route instanceof ScreenRoute.PlaylistContent playlist) config.remember("playlist:" + playlist.getId());
        else if (route instanceof ScreenRoute.ModConfigContent mod) {
            String prefix = SaltNativeUi.PLUGIN_ID + "/native/";
            if (mod.getPluginId().startsWith(prefix)) {
                String name = mod.getPluginId().substring(prefix.length());
                for (var platform : AccountPlatform.values()) if (platform.name().equals(name)) config.remember(name);
            }
        }
    }

    public boolean showContent(Navigator navigator, Composer composer) {
        if (closed || finished.getValue() || !active.getAsBoolean()) return true;
        List<?> stack = navigator.getNavBackStack();
        if (initialNavigator == null) {
            initialNavigator = navigator;
            initialStack = List.copyOf(stack);
        }
        if (navigator != initialNavigator || !initialStack.equals(stack) || stack.size() > 1
                || !stack.isEmpty() && stack.getFirst() != ScreenRoute.Track.INSTANCE && stack.getFirst() != ScreenRoute.MusicLibrary.INSTANCE) {
            finished.setValue(true);
            return true;
        }
        ScreenRoute route = destination.getValue();
        if (route == null) return false;
        if (!stack.isEmpty() && stack.getFirst().equals(route)) {
            finished.setValue(true);
            return true;
        }
        SaltNativeUi ui = pages.getValue();
        if (route instanceof ScreenRoute.ModConfigContent && ui == null) return false;
        // Apply only after successful composition. Until then the old root has never been drawn.
        composer.recordSideEffect(() -> {
            SaltPageContentBinding.onUiThread(() -> apply(navigator, route, ui));
            return Unit.INSTANCE;
        });
        return false;
    }
    private void apply(Navigator navigator, ScreenRoute route, SaltNativeUi ui) {
        if (finished.getValue()) return;
        var stack = navigator.getNavBackStack();
        try {
            if (!closed && active.getAsBoolean() && initialStack.equals(stack)) {
                if (route instanceof ScreenRoute.ModConfigContent) ui.requirePageContent();
                navigator.replace(route);
            }
        } catch (RuntimeException | LinkageError unavailable) {
            // Let Salt render its own entry if the plugin page binding was retired or replaced.
        } finally { finished.setValue(true); }
    }
    @Override public void close() {
        closed = true;
        finished.setValue(true);
        if (lookup != null) lookup.shutdownNow();
        binding.close();
    }
}
