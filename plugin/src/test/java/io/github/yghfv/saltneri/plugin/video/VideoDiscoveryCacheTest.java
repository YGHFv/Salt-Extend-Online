package io.github.yghfv.saltneri.plugin.video;

import io.github.yghfv.saltneri.plugin.auth.*;
import io.github.yghfv.saltneri.plugin.library.OnlinePlaybackController.Target;
import io.github.yghfv.saltneri.plugin.net.RequestScope;
import java.io.IOException;
import java.net.URI;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Controlled discovery only: no user accounts, platform network or image data. */
public final class VideoDiscoveryCacheTest {
    private static int checks;
    private static void check(boolean value) {checks++;if(!value)throw new AssertionError("Discovery cache check "+checks);}
    @FunctionalInterface private interface Action {void run() throws Exception;}
    private static void cancelled(Action action) throws Exception {
        try {action.run();throw new AssertionError("Expected cancellation");}catch(CancellationException expected) {checks++;}
    }
    private static Target target(String id) {return new Target(AccountPlatform.NETEASE,id);}
    private static MusicVideoClient.Source source(Target target) {return new MusicVideoClient.Source(target,"123");}
    private static final class TestClock extends Clock {
        Instant now=Instant.parse("2026-12-05T00:00:00Z");
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId zone){return this;}
        public Instant instant(){return now;}
    }
    private static AccountCredentials account(Clock clock) throws Exception {
        var jar=new ScopedCookies(AccountPlatform.NETEASE,clock);
        jar.accept(URI.create("https://music.163.com/"),List.of("MUSIC_U=fixture; Domain=.music.163.com; Path=/; Secure; Max-Age=3600"));
        return new AccountCredentials(AccountPlatform.NETEASE,"42",jar.snapshot(),clock);
    }
    private static void reuseAndBoundaries() throws Exception {
        var clock=new TestClock();var calls=new AtomicInteger();var active=new AtomicBoolean(true);
        var account=new AtomicReference<AccountCredentials>();
        try(var cache=new VideoDiscoveryCache(p->account.get(),active::get,(target,credentials,request)->{
            calls.incrementAndGet();return source(target);
        },clock);var request=new RequestScope(()->true)) {
            var first=cache.discover(target("1"),null,request);
            check(cache.discover(target("1"),null,request)==first && calls.get()==1);
            clock.now=clock.now.plusSeconds(59);
            check(cache.discover(target("1"),null,request)==first);
            clock.now=clock.now.plusSeconds(1);
            check(cache.discover(target("1"),null,request)!=first && calls.get()==2);
            for(int i=2;i<=9;i++)cache.discover(target(Integer.toString(i)),null,request);
            int before=calls.get();cache.discover(target("1"),null,request);check(calls.get()==before+1);
            // Access retains 3 across insertion; the earlier evicted 2 must be rediscovered.
            cache.discover(target("3"),null,request);cache.discover(target("10"),null,request);
            before=calls.get();cache.discover(target("3"),null,request);check(calls.get()==before);
            cache.discover(target("2"),null,request);check(calls.get()==before+1);
            var loggedIn=account(clock);account.set(loggedIn);
            cancelled(()->cache.discover(target("1"),null,request));
            before=calls.get();cache.discover(target("1"),loggedIn,request);check(calls.get()==before+1);
            var replacement=account(clock);account.set(replacement);
            cancelled(()->cache.discover(target("1"),loggedIn,request));
            before=calls.get();cache.discover(target("1"),replacement,request);check(calls.get()==before+1);
            replacement.retire();cancelled(()->cache.discover(target("1"),replacement,request));
            account.set(null);active.set(false);cancelled(()->cache.discover(target("3"),null,request));
            active.set(true);
            try(var stopped=new RequestScope(()->true)) {stopped.close();cancelled(()->cache.discover(target("3"),null,stopped));}
            cache.close();cancelled(()->cache.discover(target("3"),null,request));
        }
    }
    private static void retryAndIdentity() throws Exception {
        var calls=new AtomicInteger();
        try(var cache=new VideoDiscoveryCache(p->null,()->true,(target,account,request)->switch(calls.incrementAndGet()) {
            case 1 -> null;
            case 2 -> throw new IOException("Fixture unavailable");
            case 3 -> source(target("999"));
            default -> source(target);
        });var request=new RequestScope(()->true)) {
            check(cache.discover(target("1"),null,request)==null);
            for(int i=0;i<2;i++)try {cache.discover(target("1"),null,request);throw new AssertionError("Invalid discovery accepted");}
                catch(IOException expected) {checks++;}
            check(cache.discover(target("1"),null,request).track().equals(target("1")));
            cache.discover(target("1"),null,request);check(calls.get()==4);
        }
    }
    private static void slowDiscovery() throws Exception {
        for(boolean close:List.of(false,true)) {
            var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var calls=new AtomicInteger();
            try(var executor=Executors.newSingleThreadExecutor();var pending=new RequestScope(()->true);
                var foreground=new RequestScope(()->true);
                var cache=new VideoDiscoveryCache(p->null,()->true,(target,account,request)->{
                    if(calls.incrementAndGet()==1) {
                        entered.countDown();
                        if(!release.await(5,TimeUnit.SECONDS))throw new AssertionError("Foreground waited for speculative discovery");
                    }
                    return source(target); // Deliberately ignores cancellation; publication must still reject it.
                })) {
                var old=executor.submit(()->cache.discover(target("1"),null,pending));
                try {
                    check(entered.await(2,TimeUnit.SECONDS));
                    if(close)cache.close();
                    else {
                        check(cache.discover(target("1"),null,foreground)!=null);
                        pending.close();
                    }
                    release.countDown();
                    try {old.get(2,TimeUnit.SECONDS);throw new AssertionError("Late discovery published");}
                    catch(ExecutionException expected) {check(expected.getCause() instanceof CancellationException);}
                    if(!close) {cache.discover(target("1"),null,foreground);check(calls.get()==2);}
                } finally {release.countDown();}
            }
        }
    }
    public static void main(String[] args) throws Exception {
        reuseAndBoundaries();retryAndIdentity();slowDiscovery();
        System.out.println("PASS: "+checks+" video discovery reuse, expiry, bounded LRU, identity, account, cancellation and slow speculation checks");
    }
}
