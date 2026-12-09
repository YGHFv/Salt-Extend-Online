package io.github.yghfv.saltneri.plugin.host;

import io.github.yghfv.saltneri.plugin.net.RequestScope;
import io.github.yghfv.saltneri.plugin.transport.LoopbackRangeServer;
import java.net.URI;
import java.util.*;
import java.util.function.*;

/** Full next-three downloads follow the native order, with bounded retries for failed speculation. */
final class PlaylistPrefetch implements AutoCloseable {
    interface Source {
        boolean contains(String id);
        URI resolve(String id,BooleanSupplier valid) throws Exception;
        Object revision();
    }
    private static final class Attempt { int count; long retryAt; URI prepared, complete; }
    private final Supplier<NativePlaylistOrder.Plan> order;
    private final Source source;
    private final LoopbackRangeServer transport;
    private final BooleanSupplier active;
    private final java.util.concurrent.ScheduledExecutorService worker;
    private final Map<String,Attempt> attempts=new HashMap<>();
    private Object lastPlan;
    private volatile boolean closed;
    private volatile RequestScope request;
    PlaylistPrefetch(Supplier<NativePlaylistOrder.Plan> order,Source source,LoopbackRangeServer transport,BooleanSupplier active) {
        this.order=order;this.source=source;this.transport=transport;this.active=active;
        worker=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{
            Thread t=new Thread(r,"salt-online-playlist-prefetch");t.setDaemon(true);return t;
        });
        worker.scheduleWithFixedDelay(this::tick,250,500,java.util.concurrent.TimeUnit.MILLISECONDS);
    }
    private boolean permitted() {return !closed && active.getAsBoolean();}
    void tick() {
        try {
            if(!permitted()) return;
            var plan=order.get();
            if(!source.contains(plan.current())) return;
            Object revision=source.revision();
            long cacheRevision=transport.cacheRevision();
            Object key=Arrays.asList(plan,revision,cacheRevision);
            if(!key.equals(lastPlan)) {lastPlan=key;attempts.clear();}
            // LRU pressure can evict a completed track without changing the playback plan.
            for(Attempt attempt:attempts.values())
                if(attempt.complete!=null && (!transport.isAvailable(attempt.complete)
                        || transport.cacheLimitBytes()>0 && !transport.isFullyCached(attempt.complete))) {
                    attempt.complete=null;attempt.count=0;attempt.retryAt=0;
                }
            BooleanSupplier sameSession=()->permitted() && Objects.equals(revision,source.revision()) && cacheRevision==transport.cacheRevision();
            BooleanSupplier valid=()->sameSession.getAsBoolean() && plan.equals(order.get());
            for(String id:plan.next()) {
                if(!valid.getAsBoolean()) return;
                if(!source.contains(id) || id.equals(plan.current())) continue;
                Attempt attempt=attempts.computeIfAbsent(id,ignored->new Attempt());
                if(attempt.complete!=null) continue;
                if(attempt.count>=3 || System.nanoTime()<attempt.retryAt) continue;
                try {
                    if(!transport.isAvailable(attempt.prepared)) attempt.prepared=source.resolve(id,()->{
                        if(!sameSession.getAsBoolean())return false;
                        var current=order.get();
                        // A native open for this same track joins the in-flight resolver on its binding.
                        return plan.equals(current) || id.equals(current.current());
                    });
                    try(RequestScope scope=new RequestScope(valid)) {
                        request=scope;
                        transport.prefetchAudioStart(attempt.prepared,scope);
                    } finally {request=null;}
                } catch(Exception failure) { failed(attempt,failure); }
            }
            // All three native opens get their header and tail before one large track takes the worker.
            for(String id:plan.next()) {
                if(!valid.getAsBoolean()) return;
                Attempt attempt=attempts.get(id);
                if(attempt==null || attempt.prepared==null || attempt.complete!=null || attempt.count>=3
                        || System.nanoTime()<attempt.retryAt) continue;
                try {
                    try(RequestScope scope=new RequestScope(valid,300000)) {
                        request=scope;
                        transport.prefetch(attempt.prepared,scope);
                    } finally {request=null;}
                    attempt.complete=attempt.prepared;
                } catch(Exception failure) { failed(attempt,failure); }
            }
        } catch(RuntimeException ignored) { /* Revocation or a replaced queue cancels speculation only. */ }
    }
    private static void failed(Attempt attempt,Exception failure) {
        attempt.count++;
        if(failure instanceof io.github.yghfv.saltneri.plugin.bilibili.BiliClient.PlatformRejected
                || failure instanceof io.github.yghfv.saltneri.plugin.netease.NeteaseClient.PlatformRejected) attempt.count=3;
        attempt.retryAt=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(attempt.count==1?3:10);
    }
    @Override public void close() {
        closed=true;RequestScope scope=request;if(scope!=null)scope.close();worker.shutdownNow();
    }
}
