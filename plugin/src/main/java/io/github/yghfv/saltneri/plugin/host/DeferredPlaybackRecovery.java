package io.github.yghfv.saltneri.plugin.host;

import io.github.yghfv.saltneri.plugin.library.OnlinePlaybackController;
import java.util.Objects;
import java.util.function.Consumer;

/** Optional retry hooks must not gate publication of the stream adapter. One attempt per runtime. */
public final class DeferredPlaybackRecovery<T extends AutoCloseable> implements AutoCloseable {
    public enum Phase { IDLE, INSTALLING, READY, FAILED, CLOSED }
    public record Snapshot(Phase phase, OnlinePlaybackController.DiagnosticFailureDetail failure) { }
    @FunctionalInterface public interface Factory<T> { T open() throws Exception; }
    private volatile Snapshot snapshot=new Snapshot(Phase.IDLE,OnlinePlaybackController.DiagnosticFailureDetail.NONE);
    private T installed;

    public Snapshot snapshot() {return snapshot;}

    public synchronized void start(Factory<T> factory,Consumer<T> publish) {
        if(snapshot.phase()!=Phase.IDLE)return;
        snapshot=new Snapshot(Phase.INSTALLING,OnlinePlaybackController.DiagnosticFailureDetail.NONE);
        Thread worker=new Thread(()->install(factory,publish),"salt-online-recovery-setup");
        worker.setDaemon(true);
        try {worker.start();}
        catch(RuntimeException | LinkageError failure) {
            snapshot=new Snapshot(Phase.FAILED,OnlinePlaybackController.failureDetail(failure));
        }
    }

    private void install(Factory<T> factory,Consumer<T> publish) {
        T candidate=null;
        try {
            candidate=Objects.requireNonNull(factory.open());
            synchronized(this) {
                if(snapshot.phase()!=Phase.CLOSED) {
                    publish.accept(candidate);
                    installed=candidate;
                    candidate=null;
                    snapshot=new Snapshot(Phase.READY,OnlinePlaybackController.DiagnosticFailureDetail.NONE);
                }
            }
        } catch(Exception | LinkageError failure) {
            synchronized(this) {
                if(snapshot.phase()!=Phase.CLOSED)
                    snapshot=new Snapshot(Phase.FAILED,OnlinePlaybackController.failureDetail(failure));
            }
        } finally {dispose(candidate);}
    }

    @Override public void close() {
        T previous;
        synchronized(this) {
            snapshot=new Snapshot(Phase.CLOSED,snapshot.failure());
            previous=installed;installed=null;
        }
        // An in-progress host transformation cannot safely be interrupted. Its result is disposed
        // by install(), and is never published into a retired adapter.
        dispose(previous);
    }
    private static void dispose(AutoCloseable value) {
        if(value!=null)try {value.close();}catch(Exception | LinkageError ignored) { }
    }
}
