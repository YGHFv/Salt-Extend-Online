package io.github.yghfv.saltneri.plugin.library;

import io.github.yghfv.saltneri.plugin.auth.*;
import io.github.yghfv.saltneri.plugin.net.RequestScope;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static io.github.yghfv.saltneri.plugin.library.Catalog.*;

/** Fixture-only batch/read cache and in-plugin uploader navigation. */
public final class CatalogPresentationContractTest {
    private static int checks;
    private static void check(boolean ok) {checks++;if(!ok)throw new AssertionError("Catalog presentation "+checks);}
    private static void ready(LibraryController library) throws Exception {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
        while(System.nanoTime()<until) {var s=library.snapshot();if(s.get("loaded").equals(true) && s.get("loadingAll").equals(false))return;Thread.sleep(5);}
        throw new AssertionError("Catalog timeout");
    }
    @SuppressWarnings("unchecked") private static List<Map<String,Object>> rows(LibraryController library) {return (List<Map<String,Object>>)library.snapshot().get("items");}
    public static void main(String[] args) throws Exception {
        batches(); authors(); navigation(); remoteOrder(); authorOrder(); audioPresentation();
        check(Catalog.duration(125000).equals("02:05") && Catalog.duration(3661000).equals("1:01:01") && Catalog.duration(0).equals("--:--"));
        check(Catalog.duration(-1).equals("--:--") && Catalog.duration(1).equals("00:00"));
        check(Catalog.duration(3599999).equals("59:59") && Catalog.duration(3600000).equals("1:00:00"));
        check(Catalog.duration(360609000).equals("100:10:09"));
        check(Catalog.plays(-1).equals("--") && Catalog.plays(0).equals("0") && Catalog.plays(12345).equals("1.2\u4e07"));
        check(Catalog.updated(1700000000).equals("2023-11-15") && Catalog.updated(0).equals("--"));
        System.out.println("PASS: "+checks+" cached bounded parallel catalog, uploader APIs/navigation, duration and no redundant sort checks; fixtures only");
    }
    private static void authorOrder() throws Exception {
        var account=CatalogContractTest.account(AccountPlatform.BILIBILI); var fixture=new CatalogContractTest.Fixture();
        var calls=new ArrayList<String>();
        try(var request=new RequestScope(()->true)) {
            var client=new CatalogClient(account,CatalogContractTest.CLOCK,(uri,form)->{
                if(uri.getPath().endsWith("nav"))return fixture.open(uri,form);
                var params=new HashMap<String,String>(); for(String part:uri.getQuery().split("&")){var pair=part.split("=",2);params.put(pair[0],pair[1]);}
                int pn=Integer.parseInt(params.get("pn"));calls.add(pn+":"+params.get("order"));
                var rows=new ArrayList<String>();
                for(int i=(pn-1)*20+1;i<=Math.min(45,pn*20);i++) rows.add("{\"bvid\":\"BV17x411w7"+String.format("%02d",i)+"\",\"title\":\"Video "+i+"\",\"length\":\"02:05\",\"play\":12345,\"created\":1700000000}");
                return new CatalogContractTest.Response(uri,"{\"code\":0,\"data\":{\"page\":{\"pn\":"+pn+",\"count\":45},\"list\":{\"vlist\":["+String.join(",",rows)+"]}}}",List.of());
            });
            var reverse=client.load(new Query(AccountPlatform.BILIBILI,View.AUTHOR_VIDEOS,0,1,99,"",true),request);
            check(reverse.items().size()==20 && reverse.items().getFirst().title().equals("Video 45") && reverse.items().getLast().title().equals("Video 26"));
            check(calls.equals(List.of("1:pubdate","2:pubdate","3:pubdate")) && reverse.totalPages()==3 && reverse.hasMore());calls.clear();
            reverse=client.load(new Query(AccountPlatform.BILIBILI,View.AUTHOR_VIDEOS,0,2,99,"",true),request);
            check(reverse.items().getFirst().title().equals("Video 25") && reverse.items().getLast().title().equals("Video 6"));
            reverse=client.load(new Query(AccountPlatform.BILIBILI,View.AUTHOR_VIDEOS,0,3,99,"",true),request);
            check(reverse.items().size()==5 && reverse.items().getLast().title().equals("Video 1") && !reverse.hasMore());
            var byPlays=client.load(new Query(AccountPlatform.BILIBILI,View.AUTHOR_VIDEOS,0,1,99,"",false,Sort.PLAY_COUNT),request);
            check(calls.getLast().equals("1:click") && byPlays.items().getFirst().playCount()==12345 && byPlays.items().getFirst().updatedAt()==1700000000);
        } finally {account.retire();}
        var queries=new ArrayList<Query>();
        try(var library=new LibraryController(p->null,()->true,t->{},()->{},Clock.systemUTC(),a->(q,k,s,r)->{
            synchronized(queries){queries.add(q);}
            if(k.equals("all")) throw new AssertionError("Author order fetched whole catalog");
            return new Page("Videos",List.of(new Item(Kind.TRACK,"BV17x411w7KC","Video","Uploader",125000,true,null,99,12345,1700000000)),true,Instant.MAX,3,45);
        })) {
            library.pageLimit(20); library.browse(AccountPlatform.BILIBILI,View.DISCOVER);ready(library);library.author((String)rows(library).getFirst().get("token"));ready(library);
            library.sort(Sort.PLAY_COUNT);ready(library);check(queries.getLast().order()==Sort.PLAY_COUNT);
            library.turn(1);ready(library);check(queries.getLast().page()==2 && queries.getLast().order()==Sort.PLAY_COUNT);
            library.sort(Sort.REVERSE);ready(library);check(queries.getLast().reverse() && library.snapshot().get("loadingAll").equals(false));
            check(rows(library).getFirst().get("updated").equals("2023-11-15") && rows(library).getFirst().get("playCount").equals("1.2\u4e07"));
            library.sort(Sort.DEFAULT);ready(library);check(!queries.getLast().reverse() || library.snapshot().get("sort").equals("DEFAULT"));
        }
    }
    private static void remoteOrder() throws Exception {
        var queries=new CopyOnWriteArrayList<Query>();
        try(var library=new LibraryController(p->null,()->true,t->{},()->{},Clock.systemUTC(),a->(q,k,s,r)->{
            queries.add(q); if(k.equals("all"))throw new AssertionError("Default/reverse fetched complete catalog");
            if(q.view()!=View.COLLECTION) return new Page("Sets",List.of(new Item(Kind.COLLECTION,"30","Set","Uploader",606,true,null,99)),false,Instant.MAX,1,1);
            return new Page("Set",List.of(new Item(Kind.TRACK,"BV17x411w7KC",q.reverse()?"Last":"First","Uploader",125000,true,null,99)),true,Instant.MAX,31,606);
        })) {
            library.pageLimit(20); library.browse(AccountPlatform.BILIBILI,View.SAVED);ready(library);library.choose((String)rows(library).getFirst().get("token"));ready(library);
            int before=queries.size();library.sort(Sort.REVERSE);ready(library);
            check(queries.size()==before+1 && queries.getLast().reverse() && rows(library).getFirst().get("title").equals("Last"));
            library.turn(1);ready(library);check(queries.getLast().page()==2 && queries.getLast().reverse());
            before=queries.size();library.sort(Sort.DEFAULT);ready(library);
            check(queries.size()==before && rows(library).getFirst().get("title").equals("First"));
            check(library.snapshot().get("loadingAll").equals(false));
        }
    }
    private static void batches() throws Exception {
        var account=CatalogContractTest.account(AccountPlatform.BILIBILI);
        var fixture=new CatalogContractTest.Fixture();
        var cache=new CatalogPageCache(CatalogContractTest.CLOCK);
        var gate=new CountDownLatch(3); var active=new AtomicInteger(); var peak=new AtomicInteger();
        var pages=new ConcurrentLinkedQueue<Integer>(); var progress=new ArrayList<Integer>();
        var query=new Query(AccountPlatform.BILIBILI,View.COLLECTION,30,1,99);
        try(var request=new RequestScope(()->true)) {
            var client=new CatalogClient(account,CatalogContractTest.CLOCK,(uri,form)->{
                if(uri.getPath().endsWith("nav"))return fixture.open(uri,form);
                if(uri.getPath().equals("/x/web-interface/view"))return new CatalogContractTest.Response(uri,"{\"code\":0,\"data\":{}}",List.of());
                var params=new HashMap<String,String>();for(String pair:uri.getQuery().split("&")){var parts=pair.split("=",2);params.put(parts[0],parts[1]);}
                int page=Integer.parseInt(params.get("page_num")); pages.add(page);
                int concurrent=active.incrementAndGet();peak.accumulateAndGet(concurrent,Math::max);
                try {
                    if(page>=2 && page<=4) {gate.countDown();if(!gate.await(3,TimeUnit.SECONDS))throw new AssertionError("Batch serialized");}
                    String json="{\"code\":0,\"data\":{\"meta\":{\"season_id\":30,\"mid\":99,\"name\":\"Set\",\"total\":81},\"page\":{\"total\":81},\"archives\":[{\"aid\":"+page+",\"bvid\":\"BV17x411w7K"+page+"\",\"title\":\"Track "+page+"\",\"duration\":60}]}}";
                    return new CatalogContractTest.Response(uri,json,List.of());
                } catch(InterruptedException error){Thread.currentThread().interrupt();throw new java.io.IOException("Interrupted");}
                finally {active.decrementAndGet();}
            });
            cache.load(account,query,"read","scope",request,(q,k,s,r)->client.load(q,r));
            var result=cache.all(account,query,request,()->client.loadAll(query,request,cache,(done,total)->progress.add(done)));
            check(result.items().size()==5 && result.items().getFirst().target().endsWith("1") && result.items().getLast().target().endsWith("5"));
            check(pages.size()==5 && Collections.frequency(new ArrayList<>(pages),1)==1 && peak.get()==3);
            check(progress.equals(List.of(1,2,3,4,5)) && fixture.requests.size()==2);
            check(cache.all(account,query,request,()->{throw new AssertionError("Warm collection refetched");})==result);
            cache.clear();
            var calls=new AtomicInteger();cache.all(account,query,request,()->{calls.incrementAndGet();return result;});check(calls.get()==1);
        } finally {account.retire();}
    }
    private static void authors() throws Exception {
        var account=CatalogContractTest.account(AccountPlatform.BILIBILI);var fixture=new CatalogContractTest.Fixture();
        try(var request=new RequestScope(()->true)) {
            var client=new CatalogClient(account,CatalogContractTest.CLOCK,(uri,form)->{
                if(uri.getPath().endsWith("nav"))return fixture.open(uri,form);
                if(!uri.getQuery().contains("mid=99") || !uri.getQuery().contains("w_rid="))throw new AssertionError("Unsigned uploader");
                String json=uri.getPath().endsWith("arc/search")
                    ? "{\"code\":0,\"data\":{\"page\":{\"pn\":1,\"count\":21},\"list\":{\"vlist\":[{\"bvid\":\"BV17x411w7KC\",\"title\":\"Video\",\"author\":\"Uploader\",\"length\":\"02:05\"}]}}}"
                    : "{\"code\":0,\"data\":{\"items_lists\":{\"page\":{\"page_num\":1,\"total\":1},\"seasons_list\":[{\"meta\":{\"season_id\":30,\"mid\":99,\"name\":\"Set\",\"total\":81}}]}}}";
                return new CatalogContractTest.Response(uri,json,List.of());
            });
            var videos=client.load(new Query(AccountPlatform.BILIBILI,View.AUTHOR_VIDEOS,0,1,99),request);
            check(videos.hasMore() && videos.items().getFirst().owner()==99 && videos.items().getFirst().count()==125000);
            var collections=client.load(new Query(AccountPlatform.BILIBILI,View.AUTHOR_COLLECTIONS,0,1,99),request);
            check(!collections.hasMore() && collections.items().getFirst().kind()==Kind.COLLECTION && collections.items().getFirst().owner()==99);
        } finally {account.retire();}
    }
    private static void audioPresentation() throws Exception {
        var queries=new CopyOnWriteArrayList<Query>();
        var account=CatalogContractTest.account(AccountPlatform.BILIBILI);
        var all=new ArrayList<Item>();
        for(int i=1;i<=22;i++) all.add(new Item(Kind.TRACK,"au"+(18100+i),"Song "+String.format(Locale.ROOT,"%02d",i),"COPY",361000,true,null,396194,1000L*i,1518282000L+i));
        try(var library=new LibraryController(p->p==AccountPlatform.BILIBILI?account:null,()->true,t->{},()->{},Clock.systemUTC(),a->(q,k,s,r)->{
            synchronized(queries){queries.add(q);}
            if(k.equals("all")) {
                int start=(q.page()-1)*20,end=Math.min(all.size(),start+20);
                return new Page("音频",all.subList(start,end),end<all.size(),Instant.MAX,2,all.size());
            }
            return switch(q.view()) {
                case AUTHOR_AUDIO -> {
                    int start=(q.page()-1)*20;
                    int end=Math.min(all.size(),start+20);
                    if(q.reverse()) {
                        // Reverse slices the oldest records first, matching CatalogClient's upstream slicing.
                        var page=new ArrayList<Item>();
                        for(int i=Math.max(0,all.size()-end);i<Math.max(0,all.size()-start);i++) page.add(all.get(i));
                        Collections.reverse(page);
                        yield new Page("音频",page,start+20<all.size(),Instant.MAX,2,all.size());
                    }
                    var page=new ArrayList<>(q.order()==Sort.PLAY_COUNT?all.stream().sorted(Comparator.comparingLong(Item::playCount).reversed()).toList():all);
                    yield new Page("音频",page.subList(start,end),end<all.size(),Instant.MAX,2,all.size());
                }
                case AUDIO -> new Page("音频",List.of(all.getFirst()),false,Instant.MAX,1,1);
                case AUTHOR_VIDEOS -> new Page("Videos",List.of(new Item(Kind.TRACK,"BV17x411w7KC","Video","Uploader",60000,true,null,396194)),false,Instant.MAX,1,1);
                case AUTHOR_COLLECTIONS -> new Page("Collections",List.of(new Item(Kind.COLLECTION,"30","Season","Uploader",2,true,null,396194)),false,Instant.MAX,1,1);
                case SEARCH -> new Page("搜索：x",List.of(new Item(Kind.TRACK,"BV17x411w7KC","Video","Uploader",60000,true,null,99)),false,Instant.MAX,1,1);
                default -> throw new AssertionError("Unexpected audio query "+q.view());
            };
        })) {
            library.pageLimit(20);
            failsBrowse(library);
            // Pasted official space URL opens the uploader's audio tab directly.
            library.search(AccountPlatform.BILIBILI,"https://m.bilibili.com/space/396194");ready(library);
            check(library.snapshot().get("view").equals("AUTHOR_AUDIO") && library.snapshot().get("authorName").equals("COPY"));
            check(queries.getLast().owner()==396194 && queries.getLast().keyword().isEmpty() && queries.getLast().page()==1);
            var first=rows(library).getFirst();
            check(first.get("audio").equals(true) && first.get("author").equals(true) && first.get("kind").equals("TRACK"));
            check(first.get("title").equals("Song 01") && first.get("subtitle").equals("COPY") && first.get("duration").equals("06:01"));
            check(first.get("updated").equals("2018-02-11") && first.get("playCount").equals("1000"));
            check(library.snapshot().get("canPlayAll").equals(true) && rows(library).size()==20);
            // Sort by play count and reverse use the author-audio query contract.
            library.sort(Sort.PLAY_COUNT);ready(library);
            check(queries.getLast().order()==Sort.PLAY_COUNT && queries.getLast().reverse()==false && queries.getLast().page()==1);
            check(rows(library).getFirst().get("title").equals("Song 22"));
            library.sort(Sort.REVERSE);ready(library);
            check(queries.getLast().reverse() && queries.getLast().order()==Sort.DEFAULT
                    && rows(library).getFirst().get("title").equals("Song 22") && rows(library).getLast().get("title").equals("Song 03"));
            library.sort(Sort.DEFAULT);ready(library);
            // The default order is served from the bounded page cache, so no new upstream query is expected.
            check(library.snapshot().get("sort").equals("DEFAULT") && rows(library).getFirst().get("title").equals("Song 01"));
            try {library.sort(Sort.TITLE);throw new AssertionError("Unsupported audio sort");}catch(IllegalArgumentException expected){checks++;}
            // Play-all loads all pages in the selected order, not only the visible page.
            library.sort(Sort.PLAY_COUNT);ready(library);
            library.requestPlaylist();ready(library);
            var playlist=library.takePlaylist();
            check(playlist!=null && playlist.items().size()==22 && playlist.items().getFirst().target().equals("au18122")
                    && playlist.items().getLast().target().equals("au18101") && library.takePlaylist()==null);
            library.sort(Sort.REVERSE);ready(library);
            library.requestPlaylist();ready(library);
            var reversed=library.takePlaylist();
            check(reversed!=null && reversed.items().getFirst().target().equals("au18122") && reversed.items().getLast().target().equals("au18101"));
            // Author tabs switch among videos, collections and audio for the same uploader.
            library.authorTab(false);ready(library);check(library.snapshot().get("view").equals("AUTHOR_VIDEOS") && rows(library).getFirst().get("audio").equals(false));
            library.authorAudio();ready(library);check(library.snapshot().get("view").equals("AUTHOR_AUDIO"));
            library.authorTab(true);ready(library);check(library.snapshot().get("view").equals("AUTHOR_COLLECTIONS"));
            library.authorAudio();ready(library);
            // Clicking an audio row's author opens the audio tab rather than the video tab.
            var audioToken=(String)rows(library).getFirst().get("token");
            library.author(audioToken);ready(library);
            check(library.snapshot().get("view").equals("AUTHOR_AUDIO") && library.snapshot().get("authorName").equals("COPY"));
            library.back();ready(library);check(library.snapshot().get("view").equals("AUTHOR_AUDIO"));
            // Pasted audio URL opens the single-track audio catalog and allows play-all for that track.
            library.search(AccountPlatform.BILIBILI,"https://www.bilibili.com/audio/au18112");ready(library);
            check(library.snapshot().get("view").equals("AUDIO") && queries.getLast().keyword().equals("au18112") && rows(library).size()==1);
            check(rows(library).getFirst().get("audio").equals(true) && rows(library).getFirst().get("title").equals("Song 01"));
            library.requestPlaylist();ready(library);
            var single=library.takePlaylist();
            check(single!=null && single.items().size()==1 && single.items().getFirst().target().equals("au18101"));
            // Ordinary text (and non-audio Bilibili URLs) still search videos.
            library.search(AccountPlatform.BILIBILI,"COPY");ready(library);
            check(library.snapshot().get("view").equals("SEARCH") && queries.getLast().keyword().equals("COPY"));
            library.search(AccountPlatform.BILIBILI,"https://www.bilibili.com/video/BV17x411w7KC");ready(library);
            check(library.snapshot().get("view").equals("SEARCH") && queries.getLast().keyword().startsWith("https://www.bilibili.com/video/"));
        } finally {account.retire();}
    }
    private static void failsBrowse(LibraryController library) {
        try {library.browse(AccountPlatform.BILIBILI,View.AUDIO);throw new AssertionError("AUDIO browse accepted");}
        catch(IllegalArgumentException expected){checks++;}
        try {library.authorAudio();throw new AssertionError("authorAudio accepted without author page");}
        catch(IllegalStateException expected){checks++;}
    }
    private static void navigation() throws Exception {
        var requests=new AtomicInteger();
        try(var library=new LibraryController(p->null,()->true,t->{throw new AssertionError("Navigation played");},()->{},Clock.systemUTC(),a->(q,k,s,r)->{
            requests.incrementAndGet();
            var item=q.view()==View.AUTHOR_COLLECTIONS?new Item(Kind.COLLECTION,"30","Set","Uploader",2,true,null,99)
                    :q.view()==View.FOLDER || q.view()==View.AUTHOR_VIDEOS || q.view()==View.COLLECTION?new Item(Kind.TRACK,"BV17x411w7KC","Video","Uploader",125000,true,null,99)
                    :new Item(Kind.FOLDER,"10","Folder","Uploader",1,true);
            return new Page("Fixture",List.of(item),false,Instant.MAX,1,1);
        })) {
            library.pageLimit(20); library.browse(AccountPlatform.BILIBILI,View.MINE);ready(library);library.choose((String)rows(library).getFirst().get("token"));ready(library);
            int before=requests.get(); library.sort(Sort.DEFAULT);library.sort(Sort.TITLE);ready(library);check(requests.get()==before);
            var row=rows(library).getFirst(); check(row.get("duration").equals("02:05") && row.get("author").equals(true) && row.get("collection").equals(""));
            String old=(String)row.get("token"); library.author(old);ready(library);
            check(library.snapshot().get("view").equals("AUTHOR_VIDEOS") && library.snapshot().get("authorName").equals("Uploader"));
            library.authorTab(true);ready(library);check(rows(library).getFirst().get("kind").equals("COLLECTION"));
            library.choose((String)rows(library).getFirst().get("token"));ready(library);check(library.snapshot().get("view").equals("COLLECTION"));
            library.back();ready(library);check(library.snapshot().get("view").equals("AUTHOR_COLLECTIONS"));
            library.back();ready(library);check(library.snapshot().get("view").equals("FOLDER") && library.snapshot().get("sort").equals("TITLE"));
            library.accountChanged(AccountPlatform.BILIBILI);check(library.snapshot().get("back").equals(false) && !library.currentRow(old));
        }
    }
}
