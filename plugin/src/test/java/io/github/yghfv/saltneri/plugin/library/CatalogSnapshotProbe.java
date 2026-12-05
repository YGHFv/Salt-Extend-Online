package io.github.yghfv.saltneri.plugin.library;

import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import java.time.*;
import java.util.*;
import static io.github.yghfv.saltneri.plugin.library.Catalog.*;

/** Synthetic allocation/timing probe; no network, account, UI or playback access. */
public final class CatalogSnapshotProbe {
    static volatile Object sink;
    public static void main(String[] args) throws Exception {
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        try(var c=new LibraryController(p->null,()->true,t->{},()->{},Clock.systemUTC(),a->(q,k,s,r)->{
            var items=new ArrayList<Item>();
            for(int i=(q.page()-1)*20;i<Math.min(q.page()*20,3000);i++)
                items.add(new Item(Kind.TRACK,""+i,"Song "+i,"Artist",125000,true,null,42,12345,1700000000));
            return new Page("Fixture",items,q.page()<150,Instant.MAX,150,3000);
        })) {
            c.pageLimit(0);c.browse(AccountPlatform.NETEASE,View.DISCOVER);
            for(int size=30;size<=3000;size+=30) {
                long deadline=System.nanoTime()+5_000_000_000L;
                while(((List<?>)c.snapshot().get("items")).size()!=size) {
                    if(System.nanoTime()>deadline)throw new AssertionError("Timeout");Thread.sleep(1);
                }
                if(size==30 || size==300 || size==3000) {
                    for(int i=0;i<100;i++)sink=c.snapshot();
                    long bytes=bean.getCurrentThreadAllocatedBytes(),start=System.nanoTime();
                    for(int i=0;i<100;i++)sink=c.snapshot();
                    long elapsed=System.nanoTime()-start,allocated=bean.getCurrentThreadAllocatedBytes()-bytes;
                    System.out.printf(Locale.ROOT,"rows=%d polls=100 ms=%.3f bytes/poll=%d%n",size,elapsed/1e6,allocated/100);
                }
                if(size<3000)c.loadMore(AccountPlatform.NETEASE,(String)c.snapshot().get("loadToken"));
            }
        }
    }
}
