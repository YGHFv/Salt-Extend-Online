package io.github.yghfv.saltneri.plugin.host;

import java.lang.reflect.Method;
import kotlinx.coroutines.flow.StateFlow;

final class NativePlaybackMonitor {
    record State(Object item, String[] fields, long durationMs, long positionMs, boolean playing) { }
    private final Salt1193Probe.MediaFactory media;
    private final StateFlow<?> selection, progress, playing;
    private final Method position, duration;

    NativePlaybackMonitor(ClassLoader loader, Salt1193Probe.MediaFactory media) throws ReflectiveOperationException {
        this.media = media;
        Class<?> monitor = Class.forName("com.xuncorp.pisces.\u0795", false, loader);
        selection = (StateFlow<?>) monitor.getMethod("\u0528").invoke(null);
        progress = (StateFlow<?>) monitor.getMethod("\u052a").invoke(null);
        playing = (StateFlow<?>) monitor.getMethod("\u0529").invoke(null);
        Class<?> progressType = Class.forName("com.xuncorp.pisces.\u0794$\u0528", false, loader);
        position = progressType.getMethod("\u037f");
        duration = progressType.getMethod("\u0528");
    }

    Object selected() { return selection.getValue(); }

    State read() throws ReflectiveOperationException {
        Object item = selected();
        if (item == null) return null;
        Object clock = progress.getValue();
        var state = new State(item, media.read(item), (long) duration.invoke(clock), (long) position.invoke(clock),
                Boolean.TRUE.equals(playing.getValue()));
        return selected() == item ? state : null;
    }
}
