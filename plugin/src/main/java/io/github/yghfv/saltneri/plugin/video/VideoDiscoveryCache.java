package io.github.yghfv.saltneri.plugin.video;

import io.github.yghfv.saltneri.plugin.auth.*;
import io.github.yghfv.saltneri.plugin.library.OnlinePlaybackController.Target;
import io.github.yghfv.saltneri.plugin.net.RequestScope;
import java.io.IOException;
import java.time.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.*;

/** Short-lived exact song-to-MV identities shared by selection and queue prefetch. No media URLs. */
public final class VideoDiscoveryCache implements AutoCloseable {
    @FunctionalInterface public interface Discovery {
        MusicVideoClient.Source discover(Target target,AccountCredentials account,RequestScope request) throws Exception;
    }
    private record Key(Target target,AccountCredentials account) { }
    private record Entry(MusicVideoClient.Source source,Instant expires) { }
    private final LinkedHashMap<Key,Entry> entries=new LinkedHashMap<>(8,0.75f,true);
    private final Function<AccountPlatform,AccountCredentials> accounts;
    private final BooleanSupplier active;
    private final Discovery discovery;
    private final Clock clock;
    private boolean closed;

    public VideoDiscoveryCache(Function<AccountPlatform,AccountCredentials> accounts,BooleanSupplier active,Discovery discovery) {
        this(accounts,active,discovery,Clock.systemUTC());
    }
    VideoDiscoveryCache(Function<AccountPlatform,AccountCredentials> accounts,BooleanSupplier active,Discovery discovery,Clock clock) {
        this.accounts=accounts;this.active=active;this.discovery=discovery;this.clock=clock;
    }
    private boolean valid(Key key) {
        return accounts.apply(key.target().platform())==key.account()
                && (key.account()==null || key.account().platform()==key.target().platform() && key.account().isActive());
    }
    private void check(Key key,RequestScope request) {
        request.check();
        if(closed || !active.getAsBoolean() || !valid(key))throw new CancellationException();
    }
    public MusicVideoClient.Source discover(Target target,AccountCredentials account,RequestScope request) throws Exception {
        var key=new Key(target,account);
        synchronized(this) {
            check(key,request);
            entries.entrySet().removeIf(row->!clock.instant().isBefore(row.getValue().expires()) || !valid(row.getKey()));
            var hit=entries.get(key);
            if(hit!=null)return hit.source();
        }
        // Do not make a foreground selection wait for a slow speculative discovery.
        var result=discovery.discover(target,account,request);
        synchronized(this) {
            check(key,request);
            if(result!=null) {
                if(!target.equals(result.track()) || result.videoId()==null || result.videoId().isBlank())
                    throw new IOException("Invalid exact MV identity");
                entries.put(key,new Entry(result,clock.instant().plusSeconds(60)));
                while(entries.size()>8)entries.pollFirstEntry();
            }
            // Missing MVs and failures remain retryable; they do not poison later playback.
            return result;
        }
    }
    @Override public synchronized void close() {closed=true;entries.clear();}
}
