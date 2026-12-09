package io.github.yghfv.saltneri.plugin.host;

import java.net.URI;

/** Session port; native attachment and its offline test double share the same lifecycle. */
public interface StreamBinding extends AutoCloseable {
    @FunctionalInterface interface Deferred {
        URI resolve(java.util.function.BooleanSupplier active) throws Exception;
        default URI resolve() throws Exception { return resolve(() -> true); }
    }
    void register(String path, URI localUri);
    default void registerDeferred(String path, Deferred source) { throw new UnsupportedOperationException("Deferred streams unavailable"); }
    void unregister(String path);
    default void revoke(URI localUri) { }
    ReversibleInterceptorLists attach(Object engine) throws ReflectiveOperationException;
    boolean isAttached();
    @Override void close();
}
