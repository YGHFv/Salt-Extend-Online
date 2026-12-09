package io.github.yghfv.saltneri.plugin.host;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import javax.management.JMException;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import javax.management.StandardMBean;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.flow.StateFlow;

/** Salt's native queue, exposed through the AMLL rebuilt player's documented panel API. */
final class AmllQueuePanel implements AutoCloseable {
    public interface EndpointMBean {
        Map<String, Object> getDescriptor();
        List<Map<String, Object>> render(String session, Map<String, String> context);
        void action(String session, Map<String, String> context, String action, int value);
        void close(String session);
    }

    private static final int PAGE_SIZE = 20;
    private static final String QUEUE_ICON = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2" stroke-linecap="round"><path d="M4 6h.01M4 12h.01M4 18h.01M8 6h12M8 12h12M8 18h12"/></svg>
            """;
    private static final String REMOVE_ICON = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                 stroke-width="2" stroke-linecap="round"><path d="m7 7 10 10M17 7 7 17"/></svg>
            """;
    private static final Map<String, Object> DESCRIPTOR =
            Map.of("label", "Salt 播放列表", "svg", QUEUE_ICON, "width", 480);

    private record Row(String key, String title, String artist) { }
    private record View(long revision, Object selection, Object state, String mode, int current, List<Row> rows) {
        int lastPage() { return Math.max(0, rows.size() - 1) / PAGE_SIZE; }
    }

    private final MBeanServer server;
    private final ObjectName name;
    private final Salt1193Probe.MediaFactory media;
    private final Executor executor;
    private final Supplier<Object> selection, owner;
    private final Object controller, service;
    private final StateFlow<?> states;
    private final Method item, key, select, remove, changeMode;
    private final Map<String, Integer> pages = new ConcurrentHashMap<>();
    private volatile View view;
    private volatile boolean closed;
    private long revision;

    AmllQueuePanel(ClassLoader loader, Salt1193Probe.MediaFactory media, Object controller, MBeanServer server,
                   String provider, Supplier<Object> selection, Supplier<Object> owner, Executor executor)
            throws ReflectiveOperationException, JMException {
        this.media = media;
        this.controller = controller;
        this.server = server;
        this.selection = selection;
        this.owner = owner;
        this.executor = executor;
        var type = controller.getClass();
        states = (StateFlow<?>) type.getMethod("getPlaybackQueueState").invoke(controller);
        service = type.getMethod("getService$Voxzen_composeApp").invoke(controller);
        select = type.getMethod("selectQueueEntry$Voxzen_composeApp", String.class, Continuation.class);
        remove = service.getClass().getMethod("removeQueueEntries$Voxzen_composeApp", List.class, Continuation.class);
        changeMode = type.getMethod("changePlaybackMode");
        var entry = Class.forName("androidx.compose.ui.\u0196", false, loader);
        item = entry.getMethod("\u0528");
        var move = Class.forName("com.xuncorp.voxzen.service.PlaybackCommand$MoveBefore", false, loader);
        key = move.getDeclaredMethod("applyTo$lambda$0", entry);
        if (!key.trySetAccessible()) throw new IllegalAccessException("Native queue entry identity unavailable");
        name = new ObjectName("io.github.gaboron.amllspw:type=PlayerPanel,version=1,provider=" + provider);
        server.registerMBean(new StandardMBean(new EndpointMBean() {
            @Override public Map<String, Object> getDescriptor() { return visible() == null ? Map.of() : DESCRIPTOR; }
            @Override public List<Map<String, Object>> render(String session, Map<String, String> context) {
                return AmllQueuePanel.this.render(session);
            }
            @Override public void action(String session, Map<String, String> context, String action, int value) {
                AmllQueuePanel.this.action(session, action);
            }
            @Override public void close(String session) { pages.remove(session); }
        }, EndpointMBean.class), name);
    }

    void refresh() {
        Object selected = owner.get();
        if (closed || selected == null) {
            view = null;
            pages.clear();
            return;
        }
        Object state = states.getValue();
        View previous = view;
        if (previous != null && previous.state() == state && previous.selection() == selected) return;
        try {
            String mode = NativePlaylistOrder.mode(state);
            boolean shuffled = mode.equals("Random");
            var rows = new ArrayList<Row>();
            for (Object entry : NativePlaylistOrder.entries(state, shuffled)) {
                String[] fields = media.read(item.invoke(entry));
                rows.add(new Row((String) key.invoke(null, entry), fields[1], fields[2]));
            }
            int current = NativePlaylistOrder.index(state, shuffled);
            if (!closed && selection.get() == selected)
                view = new View(++revision, selected, state, mode, current, List.copyOf(rows));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            view = null;
        }
    }

    private View visible() {
        View current = view;
        return !closed && current != null && selection.get() == current.selection() ? current : null;
    }

    private List<Map<String, Object>> render(String session) {
        View current = visible();
        if (current == null || session == null) return List.of();
        int page = Math.min(current.lastPage(),
                pages.computeIfAbsent(session, ignored -> Math.max(0, current.current()) / PAGE_SIZE));
        int start = page * PAGE_SIZE;
        var controls = new ArrayList<Map<String, Object>>();
        controls.add(Map.of("type", "button", "id", "mode", "text", "播放模式 · " + modeLabel(current.mode()),
                "action", actionId(current, "mode", 0), "pageKey", "salt-queue", "scrollKey", "salt-queue-" + page));
        if (current.rows().isEmpty()) controls.add(Map.of("type", "text", "id", "empty", "text", "播放列表为空"));
        for (int i = start; i < Math.min(current.rows().size(), start + PAGE_SIZE); i++) {
            Row row = current.rows().get(i);
            String title = row.title().isBlank() ? "未知曲目" : row.title();
            String label = (i == current.current() ? "当前 · " : "") + title
                    + (row.artist().isBlank() ? "" : " · " + row.artist());
            var play = Map.of("type", "button", "id", "play", "text", label,
                    "action", actionId(current, "play", i), "fill", true);
            var removeButton = Map.of("type", "button", "id", "remove", "text", "移除 " + title,
                    "action", actionId(current, "remove", i), "svg", REMOVE_ICON);
            controls.add(Map.of("type", "row", "id", "track-" + row.key(), "children", List.of(play, removeButton)));
        }
        if (current.lastPage() > 0) {
            controls.add(Map.of("type", "row", "id", "pages", "children", List.of(
                    pageButton(current, "previous", "上一页", page - 1),
                    Map.of("type", "text", "id", "page", "text", (page + 1) + " / " + (current.lastPage() + 1)),
                    pageButton(current, "next", "下一页", page + 1))));
        }
        return controls;
    }

    private static Map<String, Object> pageButton(View view, String id, String label, int page) {
        return Map.of("type", "button", "id", id, "text", label, "style", "chip",
                "action", actionId(view, "page", page), "enabled", page >= 0 && page <= view.lastPage());
    }

    private static String actionId(View view, String action, int index) {
        return view.revision() + ":" + action + ":" + index;
    }

    private static String modeLabel(String mode) {
        return switch (mode) {
            case "CircleEnd" -> "顺序播放";
            case "Circle" -> "列表循环";
            case "RepeatOne" -> "单曲循环";
            case "Random" -> "随机播放";
            default -> mode;
        };
    }

    private void action(String session, String action) {
        View current = visible();
        if (current == null || session == null || !pages.containsKey(session) || action == null) return;
        String[] parts = action.split(":", 3);
        if (parts.length != 3 || !parts[0].equals(Long.toString(current.revision()))) return;
        int index;
        try { index = Integer.parseInt(parts[2]); }
        catch (NumberFormatException invalid) { return; }
        switch (parts[1]) {
            case "page" -> {
                if (index >= 0 && index <= current.lastPage()) pages.replace(session, index);
            }
            case "mode", "play", "remove" -> {
                try { executor.execute(() -> dispatch(current, parts[1], index)); }
                catch (RejectedExecutionException stopped) { }
            }
        }
    }

    private void dispatch(View expected, String action, int index) {
        if (visible() != expected || owner.get() != expected.selection() || states.getValue() != expected.state()) return;
        try {
            if (action.equals("mode")) {
                changeMode.invoke(controller);
            } else if (index >= 0 && index < expected.rows().size()) {
                String entry = expected.rows().get(index).key();
                switch (action) {
                    case "play" -> select.invoke(controller, entry, COMPLETION);
                    case "remove" -> remove.invoke(service, List.of(entry), COMPLETION);
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            // The panel follows the native queue, including when Salt rejects a command.
        }
    }

    private static final Continuation<Unit> COMPLETION = new Continuation<>() {
        @Override public CoroutineContext getContext() { return EmptyCoroutineContext.INSTANCE; }
        @Override public void resumeWith(Object result) { }
    };

    @Override public void close() {
        closed = true;
        view = null;
        pages.clear();
        try { server.unregisterMBean(name); }
        catch (JMException ignored) { }
    }
}
