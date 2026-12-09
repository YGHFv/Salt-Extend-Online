package io.github.yghfv.saltneri.plugin.host;

import com.xuncorp.spw.workshop.api.WorkshopApi;
import com.xuncorp.voxzen.data.entity.Track;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.util.function.Function;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.jvm.functions.Function2;

/** Supplies a missing Workshop library row for the currently selected virtual track. */
final class WorkshopPlaybackMetadata implements AutoCloseable {
    private final WorkshopApi.Library library;
    private final Field lookup;
    private final Function2<String, Continuation<? super Track>, Object> original;
    private final Function2<String, Continuation<? super Track>, Object> installed = this::find;
    private volatile Function<String, Track> current;

    @SuppressWarnings("unchecked")
    WorkshopPlaybackMetadata(WorkshopApi.Library library, Function<String, Track> current)
            throws ReflectiveOperationException {
        this.library = library;
        this.current = current;
        // On Steam 1.20.0 getCurrentMediaItem and getCoverById use this same suspend lookup
        // inside Workshop's LIBRARY_READ checks. Enumeration has its own independent queries.
        Class<?> type = library.getClass();
        if (!type.getName().equals("androidx.compose.ui.\u0240"))
            throw new NoSuchFieldException("Unsupported Workshop library");
        lookup = type.getDeclaredField("\u052b");
        if (!(lookup.getGenericType() instanceof ParameterizedType signature)
                || signature.getRawType() != Function2.class || signature.getActualTypeArguments()[0] != String.class
                || !lookup.trySetAccessible()) throw new NoSuchFieldException("Unsupported Workshop track lookup");
        synchronized (library) {
            original = (Function2<String, Continuation<? super Track>, Object>) lookup.get(library);
            if (original == null || type.getMethod("\u037f", type).invoke(null, library) != original)
                throw new NoSuchFieldException("Workshop track lookup does not match its reader");
            lookup.set(library, installed);
        }
    }

    private Object find(String id, Continuation<? super Track> completion) {
        if (current == null || !id.startsWith("saltneri:saved:")) return original.invoke(id, completion);
        // A missing row can be returned directly or delivered after the database suspends.
        Object result = original.invoke(id, new Continuation<Track>() {
            @Override public CoroutineContext getContext() { return completion.getContext(); }
            @Override public void resumeWith(Object result) { completion.resumeWith(orCurrent(id, result)); }
        });
        return orCurrent(id, result);
    }

    private Object orCurrent(String id, Object result) {
        var read = current;
        return result == null && read != null ? read.apply(id) : result;
    }

    @Override public void close() {
        current = null;
        synchronized (library) {
            try {
                if (lookup.get(library) == installed) lookup.set(library, original);
            } catch (IllegalAccessException failure) {
                throw new IllegalStateException("Could not restore Workshop track lookup", failure);
            }
        }
    }
}
