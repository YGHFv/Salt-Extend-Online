package io.github.yghfv.saltneri.plugin.host;

import io.github.yghfv.saltneri.plugin.library.OnlinePlaybackController.DiagnosticFailureDetail;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** A stalled/failed optional host transform cannot prevent core playback from becoming available. */
public final class DeferredPlaybackRecoveryTest {
    private static int checks;
    private static void check(boolean value) {checks++;if(!value)throw new AssertionError("Recovery setup "+checks);}
    private static void await(CountDownLatch latch) throws InterruptedException {
        if(!latch.await(5,TimeUnit.SECONDS))throw new AssertionError("Recovery setup timeout");
    }
    private static void eventually(BooleanSupplier condition) throws InterruptedException {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!condition.getAsBoolean() && System.nanoTime()<until)Thread.sleep(5);
        check(condition.getAsBoolean());
    }
    public static void main(String[] args) throws Exception {
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var disposed=new CountDownLatch(1);
        var starts=new AtomicInteger();var published=new AtomicInteger();
        var pending=new DeferredPlaybackRecovery<AutoCloseable>();
        try {
            pending.start(()->{starts.incrementAndGet();entered.countDown();await(release);return disposed::countDown;},v->published.incrementAndGet());
            await(entered);
            check(pending.snapshot().phase()==DeferredPlaybackRecovery.Phase.INSTALLING);
            pending.start(()->{throw new AssertionError("Duplicate transform");},v->{});
            // Main thread reached here while the host factory remains blocked. Closing must also return.
            pending.close();check(pending.snapshot().phase()==DeferredPlaybackRecovery.Phase.CLOSED);
            release.countDown();await(disposed);
            check(starts.get()==1 && published.get()==0);
        } finally {release.countDown();pending.close();}

        try(var failed=new DeferredPlaybackRecovery<AutoCloseable>()) {
            failed.start(()->{throw new java.lang.reflect.InvocationTargetException(new NoSuchMethodException("private fixture path/token"));},v->{throw new AssertionError();});
            eventually(()->failed.snapshot().phase()==DeferredPlaybackRecovery.Phase.FAILED);
            check(failed.snapshot().failure()==DiagnosticFailureDetail.NO_SUCH_METHOD);
            failed.start(()->{throw new AssertionError("Failed optional setup retried");},v->{});
            check(failed.snapshot().phase()==DeferredPlaybackRecovery.Phase.FAILED);
        }
        var closed=new AtomicInteger();var ready=new DeferredPlaybackRecovery<AutoCloseable>();
        ready.start(()->closed::incrementAndGet,v->published.incrementAndGet());
        eventually(()->ready.snapshot().phase()==DeferredPlaybackRecovery.Phase.READY);
        ready.close();ready.close();check(closed.get()==1 && published.get()==1);
        ready.start(()->{throw new AssertionError("Retired setup restarted");},v->{});
        check(ready.snapshot().phase()==DeferredPlaybackRecovery.Phase.CLOSED);

        var rejectedClosed=new AtomicInteger();
        try(var rejected=new DeferredPlaybackRecovery<AutoCloseable>()) {
            rejected.start(()->rejectedClosed::incrementAndGet,v->{throw new IllegalStateException("publication rejected");});
            eventually(()->rejectedClosed.get()==1);
            check(rejected.snapshot().phase()==DeferredPlaybackRecovery.Phase.FAILED);
        }
        runtimeRemainsPlayable();
        System.out.println("PASS: "+checks+" optional playback hook stall, failure, single attempt, retirement and ownership checks");
    }

    private static void runtimeRemainsPlayable() throws Exception {
        var profile=Salt1193Probe.inspect(DeferredPlaybackRecoveryTest.class.getClassLoader(),"1.20.0","Steam");
        var prepared=new AtomicBoolean();var submitted=new AtomicInteger();var closed=new AtomicBoolean();
        var queue=new Salt1193PlaybackSession.QueueSink() {
            public void prepareStart() {prepared.set(true);}
            public void addToPlay(Object item) {check(prepared.get());submitted.incrementAndGet();}
            public void close() {closed.set(true);}
        };
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var runtime=new Salt1193DiagnosticRuntime(profile,new EngineLinkContractTest.FakeBinding(),
                new io.github.yghfv.saltneri.plugin.transport.LoopbackRangeServer(()->true),
                new EngineLinkContractTest.FakeHost(),new EngineLinkContractTest.Hooks(),queue,()->true)) {
            check(prepared.get() && submitted.get()==0);
            runtime.startRecovery(()->{entered.countDown();await(release);throw new NoSuchMethodException("fixture");},v->{throw new AssertionError();});
            await(entered);
            runtime.playTone();check(submitted.get()==1 && !runtime.isClosed());
            release.countDown();eventually(()->runtime.recoverySnapshot().phase()==DeferredPlaybackRecovery.Phase.FAILED);
            runtime.playTone();check(submitted.get()==2 && !runtime.isClosed());
        } finally {release.countDown();}
        check(closed.get());

        var binding=new EngineLinkContractTest.FakeBinding();var hooks=new EngineLinkContractTest.Hooks();var queueClosed=new AtomicBoolean();
        try(var transport=new io.github.yghfv.saltneri.plugin.transport.LoopbackRangeServer(()->true)) {
            try {
                new Salt1193DiagnosticRuntime(profile,binding,transport,new EngineLinkContractTest.FakeHost(),hooks,
                        new Salt1193PlaybackSession.QueueSink() {
                            public void prepareStart() throws ReflectiveOperationException {throw new NoSuchMethodException("required start hook");}
                            public void addToPlay(Object item) {throw new AssertionError();}
                            public void close() {queueClosed.set(true);}
                        },()->true);
                throw new AssertionError("Essential hook failure was ignored");
            } catch(NoSuchMethodException expected) {check(queueClosed.get() && hooks.unhooks==1 && !binding.isAttached());}
        }
    }
}
