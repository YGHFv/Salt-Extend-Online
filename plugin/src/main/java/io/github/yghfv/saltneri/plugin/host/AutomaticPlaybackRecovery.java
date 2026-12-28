package io.github.yghfv.saltneri.plugin.host;

import com.xuncorp.spw.workshop.api.hook.*;
import java.util.*;
import java.util.function.*;

/** Recover only a failed owned stream attempt; explicit player commands invalidate its ticket. */
public final class AutomaticPlaybackRecovery implements AutoCloseable {
    public record Selection(String id,String path,String state,boolean error,NativePlaylistOrder.Plan plan) { }
    public interface Host {
        Selection selection() throws Exception;
        void retry() throws Exception;
        void next() throws Exception;
    }
    private record Failure(String id,long ticket,String reason,long at) { }
    private final Host host;
    private final BooleanSupplier active;
    private final BiPredicate<String,String> owned;
    private final Consumer<String> toast;
    private final List<HookHandle> hooks=new ArrayList<>();
    private final java.util.concurrent.ScheduledExecutorService worker;
    private final ThreadLocal<Boolean> internal=ThreadLocal.withInitial(()->false);
    private long generation;
    private Failure pending;
    private String failedId;
    private String watchedId;
    private long healthySince;
    private int retries,skips;
    private boolean noticeShown;
    private boolean enabled=true;
    private volatile boolean closed;
    public AutomaticPlaybackRecovery(Host host,Salt1193EngineLink.HookInstaller installer,BooleanSupplier active,
                                     BiPredicate<String,String> owned,Consumer<String> toast) {
        this.host=host;this.active=active;this.owned=owned;this.toast=toast;
        try {
            MethodHook cancel=new MethodHook() {
                @Override public void before(MethodHookParam call) {if(!internal.get()) cancel(false);}
            };
            MethodHook start=new MethodHook() {
                @Override public void before(MethodHookParam call) {if(!internal.get()) cancel(true);}
            };
            MethodHook nativeStart=new MethodHook() {
                @Override public void before(MethodHookParam call) {if(!internal.get()) cancel(true,false);}
            };
            MethodHook nativePlay=new MethodHook() {
                @Override public void before(MethodHookParam call) {
                    if(!internal.get()) synchronized(AutomaticPlaybackRecovery.this) {
                        String watched=watchedId;cancel(true,false);watchedId=watched;
                    }
                }
            };
            String controller="com.xuncorp.voxzen.service.PlaybackController";
            for(String name:List.of("pause","stop","releaseAudioEngine","clearPlaybackQueue"))
                hooks.add(installer.install(controller,name,List.of(),cancel));
            for(String name:List.of("previous","next","play"))
                hooks.add(installer.install(controller,name,List.of(),start));
            hooks.add(installer.install(controller,"setPlaybackQueue",List.of("java.util.List","int"),start));
            hooks.add(installer.install(controller,"addToPlay",List.of("com.xuncorp.pisces.PiscesMediaItem"),start));
            hooks.add(installer.install(controller,"playMusicAt",List.of("int","boolean"),start));
            hooks.add(installer.install(controller,"seekTo",List.of("long"),cancel));
            hooks.add(installer.install(controller,"seekToQueued",List.of("long"),cancel));
            for(String name:List.of("\u07ff","\u0860","\u0861"))
                hooks.add(installer.install(Salt1193EngineLink.PLAYER,name,List.of(),cancel));
            // releaseAndAwait is a suspend method: Salt's ordinary-method resolver rejects it.
            // The synchronous release/stop commands above already invalidate recovery.
            hooks.add(installer.install(Salt1193EngineLink.PLAYER,"\u07fe",List.of(),nativePlay));
            for(String name:List.of("\u0862","\u0863"))
                hooks.add(installer.install(Salt1193EngineLink.PLAYER,name,List.of(),nativeStart));
            hooks.add(installer.install(Salt1193EngineLink.PLAYER,"\u052a",List.of("long"),cancel));
            hooks.add(installer.install(Salt1193EngineLink.PLAYER,"\u0529",List.of("com.xuncorp.pisces.PiscesMediaItem"),nativeStart));
        } catch(RuntimeException | LinkageError failure) {
            hooks.forEach(HookHandle::close);throw failure;
        }
        worker=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{
            Thread t=new Thread(r,"salt-online-playback-recovery");t.setDaemon(true);return t;
        });
        worker.scheduleWithFixedDelay(this::tick,250,250,java.util.concurrent.TimeUnit.MILLISECONDS);
    }
    public synchronized long started(String id) {if(enabled)watchedId=id;return enabled?generation:-1;}
    public synchronized void failed(String id,long ticket,String reason) {
        if(!closed && enabled && ticket==generation) pending=new Failure(id,ticket,reason,System.nanoTime());
    }
    public synchronized void succeeded(String id,long ticket) {
        if(ticket!=generation)return;
        pending=null;healthySince=0;
    }
    private synchronized void cancel(boolean enable) {cancel(enable,true);}
    private synchronized void cancel(boolean enable,boolean resetBudget) {
        generation++;enabled=enable;pending=null;watchedId=null;healthySince=0;
        // Native selection/play commands can execute asynchronously after our next/retry.
        // Preserve the failure budget until sustained Ready playback or an explicit controller action.
        if(resetBudget) {failedId=null;retries=0;skips=0;}
    }
    void tick() {
        try {
            Failure failure;
            synchronized(this) {if(closed || !enabled)return;failure=pending;}
            if(!active.getAsBoolean()) return;
            Selection selected=host.selection();
            if(selected==null || !owned.test(selected.id(),selected.path())) return;
            synchronized(this) {
                if(closed || !enabled || !selected.id().equals(watchedId))return;
                if(selected.state().equals("Ready") && !selected.error()) {
                    if(healthySince==0)healthySince=System.nanoTime();
                    // A handle opening successfully is not proof of sustained playback.
                    if(System.nanoTime()-healthySince>=10_000_000_000L) {failedId=null;retries=0;skips=0;noticeShown=false;}
                    return;
                }
                healthySince=0;
                if(pending==null && selected.state().equals("Idle") && selected.error())
                    pending=new Failure(selected.id(),generation,"NATIVE_PLAYBACK",System.nanoTime());
                failure=pending;
            }
            if(failure==null || !selected.id().equals(failure.id()))return;
            if(!selected.state().equals("Idle") || !selected.error()) return;
            if(System.nanoTime()-failure.at()<750_000_000L) return;
            synchronized(this) {
                if(closed || pending!=failure || generation!=failure.ticket() || !active.getAsBoolean()) return;
                Selection current=host.selection();
                if(!selected.equals(current)) return;
                pending=null;
                if(!failure.id().equals(failedId)) {failedId=failure.id();retries=0;}
                internal.set(true);
                try {
                    if(++retries<=2 && !failure.reason().startsWith("REJECTED")) {
                        host.retry();
                    } else if(skips<5 && !selected.plan().next().isEmpty()
                            && !selected.plan().next().getFirst().equals(selected.id())) {
                        skips++;notifyOnce("\u6b4c\u66f2\u64ad\u653e\u5931\u8d25\uff0c\u5df2\u8df3\u8fc7 ["+failure.reason()+"]");
                        host.next();
                    } else {
                        enabled=false; // One terminal notice; do not rediscover the same native error forever.
                        notifyOnce("\u64ad\u653e\u5931\u8d25\uff0c\u5df2\u505c\u6b62\u81ea\u52a8\u91cd\u8bd5 ["+failure.reason()+"]");
                    }
                } finally {internal.remove();}
            }
        } catch(Exception | LinkageError ignored) { /* Never let a recovery worker mutate an unknown native state. */ }
    }
    private void notifyOnce(String message) { if (!noticeShown) { noticeShown=true; toast.accept(message); } }
    public static Host nativeHost(ClassLoader loader,Salt1193Probe.Result profile) throws ReflectiveOperationException {
        var access=Salt1193EngineLink.nativeHost(loader,profile);
        var type=Class.forName(Salt1193EngineLink.PLAYER,false,loader);
        var current=type.getMethod("\u0796");var state=type.getMethod("\u0798");var error=type.getMethod("\u0799");
        var next=type.getMethod("\u0863");
        var service=Class.forName(Salt1193EngineLink.SERVICE,false,loader);
        var prepare=type.getMethod("\u0529",long.class);var play=type.getMethod("\u07fe");var queue=service.getMethod("getPlaybackQueueState");
        return new Host() {
            public Selection selection() throws Exception {
                Object s=access.service(),p=access.player(s),item=current.invoke(p);
                if(item==null) return null;String[] fields=profile.mediaFactory().read(item);
                var snapshot=((kotlinx.coroutines.flow.StateFlow<?>)queue.invoke(s)).getValue();
                return new Selection(fields[0],fields[5],((Enum<?>)state.invoke(p)).name(),error.invoke(p)!=null,NativePlaylistOrder.read(snapshot));
            }
            public void retry() throws Exception {Object p=access.player(access.service());prepare.invoke(p,0L);play.invoke(p);}
            public void next() throws Exception {next.invoke(access.player(access.service()));}
        };
    }
    @Override public synchronized void close() {
        if(closed)return;closed=true;cancel(false);worker.shutdownNow();hooks.forEach(HookHandle::close);hooks.clear();
    }
}
