package io.github.yghfv.saltneri.plugin.library;

import io.github.yghfv.saltneri.plugin.auth.*;
import io.github.yghfv.saltneri.plugin.net.RequestScope;
import java.net.URI;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static io.github.yghfv.saltneri.plugin.library.Catalog.*;
import static io.github.yghfv.saltneri.plugin.library.CatalogContractTest.*;

/** Reproduces heterogeneous playlist metadata and artwork-only recovery using synthetic HTTP. */
public final class NeteaseCatalogCompatibilityTest {
    private static int checks;
    private static void check(boolean ok) {checks++;if(!ok)throw new AssertionError("NetEase compatibility "+checks);}
    private static final URI COVER=URI.create("https://p2.music.126.net/fixture.jpg");
    private static String song(int id,String picture) {
        return "{\"id\":"+id+",\"name\":\"Song\",\"fee\":0,\"dt\":120000,\"ar\":[{\"name\":\"Artist\"}],\"al\":{\"picUrl\":\""+picture+"\"}}";
    }
    public static void main(String[] args) throws Exception {
        personal(); collectionTransport(); albums(); albumSongStatus(); inline(); radar(); artwork(); revoke();
        System.out.println("PASS: "+checks+" NetEase collected albums/partial creator/labels/paging/radar duplicate alg/inline metadata/artwork-only recovery and revocation checks; fake HTTP only");
    }
    private static void collectionTransport() throws Exception {
        var account=account(AccountPlatform.NETEASE);
        var fixture=new Fixture();
        fixture.albums="{\"code\":200,\"count\":1,\"hasMore\":false,\"data\":[{\"id\":10,\"name\":\"Album\"}]}";
        try(var request=new RequestScope(()->true)) {
            var client=new CatalogClient(account,CLOCK,(uri,form)->{
                var connection=CatalogHttp.openPinned(uri,form);
                try {
                    check(connection.getRequestMethod().equals(form==null?"GET":"POST"));
                } finally {connection.disconnect();}
                return fixture.open(uri,form);
            });
            check(client.load(new Query(AccountPlatform.NETEASE,View.MINE,0,1),request).items().size()==2);
            check(client.load(new Query(AccountPlatform.NETEASE,View.ALBUMS,0,1),request).items().getFirst().target().equals("albums/10"));
            check(client.load(new Query(AccountPlatform.NETEASE,View.SAVED,0,1),request).items().getFirst().target().equals("12"));
            check(client.load(new Query(AccountPlatform.NETEASE,View.SEARCH,0,1,0,"fixture"),request).items().size()==3);
            check(fixture.requests.stream().noneMatch(r->r.getURL().getPath().equals("/")));
            check(fixture.requests.stream().filter(r->"csrf_token=".equals(r.getURL().getQuery()))
                    .filter(r->r.getRequestProperty("Cookie").contains("MUSIC_U")).count()==4);
            var detail=new Query(AccountPlatform.NETEASE,View.FOLDER,10,1,0,"",false,Sort.DEFAULT,"albums/10");
            check(client.load(detail,request).title().equals("Album"));
            fails(()->CatalogHttp.openPinned(URI.create("https://music.163.com/weapi/album/subscribe"),new byte[]{42}));
            fails(()->CatalogHttp.openPinned(URI.create("https://example.invalid/weapi/album/sublist"),new byte[]{42}));
        } finally {account.retire();}
    }
    private static void albums() throws Exception {
        var account=account(AccountPlatform.NETEASE);Fixture f=new Fixture();
        Query shelf=new Query(AccountPlatform.NETEASE,View.ALBUMS,0,1);
        Query contents=new Query(AccountPlatform.NETEASE,View.FOLDER,10,1,0,"",false,Sort.DEFAULT,"albums/10");
        try {
            safeFailure(()->f.load(shelf,null),CatalogFailure.Stage.NET_ALBUMS,CatalogFailure.Reason.LOGIN_REQUIRED,null);checks++;
            check(f.requests.isEmpty());
            f.albums="""
                {"code":200,"count":21,"hasMore":true,"data":[
                  {"id":10,"name":"Album","size":25,"artists":[{"name":"A"},{"name":"B"}],"picUrl":"https://p2.music.126.net/fixture.jpg"},
                  {"id":10,"name":"Duplicate"},null,{"id":0,"name":"Deleted"}]}
                """;
            var page=f.load(shelf,account);
            check(page.items().size()==1 && page.hasMore() && page.totalPages()==2);
            Item album=page.items().getFirst();check(album.target().equals("albums/10") && album.subtitle().equals("A / B") && album.count()==25 && COVER.equals(album.cover()));
            f.albums=f.albums.replace("\"hasMore\":true","\"hasMore\":false");
            check(!f.load(new Query(AccountPlatform.NETEASE,View.ALBUMS,0,2),account).hasMore());
            var songs=new ArrayList<String>();for(int i=1;i<=25;i++)songs.add(song(i,""));
            f.album="{\"code\":200,\"album\":{\"id\":10,\"name\":\"Album\",\"size\":25,\"picUrl\":\""+COVER+"\"},\"songs\":["+String.join(",",songs)+"]}";
            var first=f.load(contents,account);
            check(first.items().size()==20 && first.hasMore() && first.totalCount()==25 && COVER.equals(first.items().getFirst().cover()));
            var last=f.load(new Query(AccountPlatform.NETEASE,View.FOLDER,10,2,0,"",false,Sort.DEFAULT,"albums/10"),account);
            check(last.items().size()==5 && !last.hasMore() && last.items().getFirst().target().equals("21"));
            try(var request=new RequestScope(()->true)) {
                var client=new CatalogClient(account,CLOCK,f);
                var all=client.loadAll(contents,request);check(all.items().size()==25 && all.items().getLast().target().equals("25"));
                check(COVER.equals(client.neteaseCover(album,request)));
            }
            try(var library=new LibraryController(p->p==AccountPlatform.NETEASE?account:null,()->true,t->{},()->{},CLOCK,
                    a->(q,k,s,r)->new CatalogClient(a,CLOCK,f).load(q,r))) {
                library.pageLimit(20);library.browse(AccountPlatform.NETEASE,View.ALBUMS);String token=row(library);
                check(Boolean.TRUE.equals(((Map<?,?>)((List<?>)library.snapshot().get("items")).getFirst()).get("album")));
                library.choose(token);row(library);check(library.snapshot().get("view").equals("FOLDER"));
                library.turn(1);row(library);check(((List<?>)library.snapshot().get("items")).size()==5);
                library.requestPlaylist();LibraryController.Playlist queue=null;
                for(int i=0;i<400 && queue==null;i++){queue=library.takePlaylist();Thread.sleep(5);}
                check(queue!=null && queue.items().size()==25);
                library.back();row(library);check(library.snapshot().get("view").equals("ALBUMS"));
                library.accountChanged(AccountPlatform.NETEASE);fails(()->library.choose(token));checks++;
            }
            check(f.requests.stream().noneMatch(r->r.getURL().getPath().equals("/api/v6/playlist/detail")));
            f.album=f.album.replace("\"size\":25","\"size\":26");
            safeFailure(()->f.load(contents,account),CatalogFailure.Stage.NET_CONTENTS,CatalogFailure.Reason.RESPONSE,null);checks++;
            f.album=f.album.replace("\"id\":10","\"id\":11");fails(()->f.load(contents,account));checks++;
            f.albums="{\"code\":200,\"data\":null,\"count\":0}";check(f.load(shelf,account).items().isEmpty());
            f.albums="{\"code\":200}";safeFailure(()->f.load(shelf,account),CatalogFailure.Stage.NET_ALBUMS,CatalogFailure.Reason.RESPONSE,null);checks++;
            f.albums="{\"code\":301,\"message\":\"SECRET\"}";safeFailure(()->f.load(shelf,account),CatalogFailure.Stage.NET_ALBUMS,CatalogFailure.Reason.API,301L);checks++;
            fails(()->new Query(AccountPlatform.BILIBILI,View.ALBUMS,0,1));checks++;
            fails(()->new Query(AccountPlatform.NETEASE,View.FOLDER,10,1,0,"",false,Sort.DEFAULT,"albums/11"));checks++;
        } finally {account.retire();}
    }
    private static void personal() throws Exception {
        var account=account(AccountPlatform.NETEASE);
        try {
            Fixture f=new Fixture(); f.personal="""
                {"code":200,"more":"1","playlist":[
                  {"id":1,"name":"Missing creator","trackCount":"bad"},
                  {"id":2,"name":"  Multi\\nline\\tplaylist  ","userId":"42","creator":{"nickname":"A\\r\\nB"},"coverImgUrl":"","picUrl":"https://p2.music.126.net/fixture.jpg"},
                  {"id":3,"name":"Liked","creator":{},"specialType":5,"subscribed":false},
                  {"id":4,"name":"Saved","creator":null,"subscribed":1},
                  {"id":5,"name":"Other owner","creator":{"userId":99}},
                  {"id":2,"name":"Duplicate"},{"id":0,"name":"Deleted"},null,{"id":6,"name":{}},
                  {"id":7,"name":"Owned","creator":{"userId":42},"subscribed":true}]}
                """;
            var mine=f.load(new Query(AccountPlatform.NETEASE,View.MINE,0,1),account);
            check(mine.items().stream().map(Item::target).toList().equals(List.of("1","2","3","7")));
            check(mine.items().get(1).title().equals("Multi line playlist") && mine.items().get(1).subtitle().equals("A B"));
            check(mine.items().getFirst().count()==-1 && mine.items().get(1).cover().equals(COVER) && mine.hasMore());
            var saved=f.load(new Query(AccountPlatform.NETEASE,View.SAVED,0,1),account);
            check(saved.items().stream().map(Item::target).toList().equals(List.of("4","5")));
            f.personal=f.personal.replace("\"playlist\":","\"playlists\":");
            check(f.load(new Query(AccountPlatform.NETEASE,View.MINE,0,1),account).items().size()==4);
            f.personal="{\"code\":200,\"more\":false,\"playlist\":null}";
            check(f.load(new Query(AccountPlatform.NETEASE,View.MINE,0,1),account).items().isEmpty());
            f.personal="{\"code\":200}";
            safeFailure(()->f.load(new Query(AccountPlatform.NETEASE,View.MINE,0,1),account),CatalogFailure.Stage.NET_PLAYLISTS,CatalogFailure.Reason.RESPONSE,null); checks++;
            f.personal="{\"code\":301,\"message\":\"SECRET\",\"playlist\":[]}";
            safeFailure(()->f.load(new Query(AccountPlatform.NETEASE,View.MINE,0,1),account),CatalogFailure.Stage.NET_PLAYLISTS,CatalogFailure.Reason.API,301L);checks++;
            var values=new ArrayList<String>();for(int i=1;i<=21;i++)values.add("{\"id\":"+i+",\"name\":\"List\"}");
            f.personal="{\"code\":200,\"more\":false,\"playlist\":["+String.join(",",values)+"]}";
            var overfilled=f.load(new Query(AccountPlatform.NETEASE,View.MINE,0,1),account);
            check(overfilled.items().size()==20 && overfilled.hasMore() && overfilled.totalPages()==0);
            f.personal="{\"code\":200,\"count\":21,\"playlist\":[{\"id\":21,\"name\":\"Last\"}]}";
            var last=f.load(new Query(AccountPlatform.NETEASE,View.MINE,0,2),account);check(!last.hasMore() && last.totalPages()==2);
        } finally {account.retire();}
    }
    private static void albumSongStatus() throws Exception {
        var account=account(AccountPlatform.NETEASE);
        var fixture=new Fixture();
        fixture.album="""
                {"code":200,"album":{"id":10,"name":"Album","size":3,"picUrl":"https://p2.music.126.net/fixture.jpg"},
                 "songs":[
                   {"id":1,"name":"Inline album song","fee":0,"st":-1,"dt":120000,"ar":[]},
                   {"id":2,"name":"Unavailable song","fee":0,"st":-1,"dt":120000,"ar":[]},
                   {"id":3,"name":"Playable inline song","fee":0,"st":0,"dt":120000,"ar":[]}]}
                """;
        fixture.songs="""
                {"code":200,"songs":[
                   {"id":2,"name":"Unavailable song","fee":0,"status":-1,"duration":120000,"artists":[]},
                   {"id":1,"name":"Recovered song","fee":0,"status":0,"duration":120000,"artists":[]}]}
                """;
        var query=new Query(AccountPlatform.NETEASE,View.FOLDER,10,1,0,"",false,Sort.DEFAULT,"albums/10");
        try(var request=new RequestScope(()->true)) {
            var client=new CatalogClient(account,CLOCK,fixture);
            var page=client.load(query,request);
            check(page.totalCount()==3 && page.items().stream().map(Item::target).toList().equals(List.of("1","2","3")));
            check(page.items().getFirst().enabled() && page.items().getFirst().title().equals("Recovered song")
                    && COVER.equals(page.items().getFirst().cover()));
            check(!page.items().get(1).enabled() && page.items().getLast().enabled());
            check(fixture.requests.getLast().getURL().getQuery().equals("ids=%5B1%2C2%5D"));
            var all=client.loadAll(query,request);
            check(all.items().equals(page.items()));
        } finally {account.retire();}
    }
    private static void inline() throws Exception {
        Query query=new Query(AccountPlatform.NETEASE,View.FOLDER,10,1);
        for(String missing:List.of("","https://evil.example/SECRET.jpg")) {
            Fixture f=new Fixture();f.detail="{\"code\":200,\"playlist\":{\"id\":10,\"name\":\"List\",\"trackIds\":[{\"id\":1}],\"tracks\":["+song(1,missing)+"]}}";
            f.songs="{\"code\":200,\"songs\":["+song(1,COVER.toString())+"]}";
            check(f.load(query,null).items().getFirst().cover().equals(COVER) && f.requests.size()==2);
        }
        Fixture f=new Fixture(); var ids=new ArrayList<String>();var songs=new ArrayList<String>();
        for(int i=1;i<=25;i++){ids.add("{\"id\":"+i+"}");songs.add(song(i,COVER.toString()));}
        f.detail="{\"code\":200,\"playlist\":{\"id\":10,\"name\":\"List\",\"trackIds\":["+String.join(",",ids)+"],\"tracks\":["+String.join(",",songs)+"]}}";
        var first=f.load(query,null);check(first.items().size()==20 && first.hasMore() && f.requests.size()==1);
        var last=f.load(new Query(AccountPlatform.NETEASE,View.FOLDER,10,2),null);
        check(last.items().size()==5 && last.items().getFirst().target().equals("21") && f.requests.size()==2);
    }
    private static void artwork() throws Exception {
        Fixture f=new Fixture(); var client=new CatalogClient(null,CLOCK,f);
        Item track=new Item(Kind.TRACK,"1","Song","",120000,true);
        Item folder=new Item(Kind.FOLDER,"10","List","",1,true);
        f.songs="{\"code\":200,\"songs\":["+song(1,"").replace("\"al\":{\"picUrl\":\"\"}","\"al\":{},\"album\":{\"picUrl\":\""+COVER+"\"}")+"]}";
        f.detail="{\"code\":200,\"playlist\":{\"id\":10,\"coverImgUrl\":\"\",\"picUrl\":\""+COVER+"\"}}";
        try(var request=new RequestScope(()->true)) {
            check(client.neteaseCover(track,request).equals(COVER));check(f.requests.size()==1 && f.requests.getFirst().getURL().getPath().equals("/api/song/detail"));
            check(client.neteaseCover(folder,request).equals(COVER));check(new String(f.playlistForm,java.nio.charset.StandardCharsets.US_ASCII).contains("n=0"));
            f.detail=f.detail.replace("\"id\":10","\"id\":11"); fails(()->client.neteaseCover(folder,request));checks++;
            f.songs=f.songs.replace("\"id\":1","\"id\":2");fails(()->client.neteaseCover(track,request));checks++;
            f.songs="{\"code\":200,\"songs\":[]}";check(client.neteaseCover(track,request)==null);
        }
    }
    private static void radar() throws Exception {
        var account=account(AccountPlatform.NETEASE);
        Query query=new Query(AccountPlatform.NETEASE,View.FOLDER,3136952023L,1);
        var ids=new ArrayList<String>();var inline=new ArrayList<String>();var remaining=new ArrayList<String>();
        for(int i=1;i<=55;i++) {
            ids.add("{\"id\":"+i+"}");
            if(i<=10)inline.add(song(i,COVER.toString()).replace("\"name\":\"Song\"","\"alg\":null,\"name\":\"Song\",\"alg\":\"radar_fixture\""));
            else remaining.add(song(i,COVER.toString()));
        }
        String detail="{\"code\":200,\"playlist\":{\"id\":3136952023,\"name\":\"Radar\",\"trackCount\":55,\"trackIds\":["+
                String.join(",",ids)+"],\"tracks\":["+String.join(",",inline)+"]}}";
        try {
            Fixture f=new Fixture();f.detail=detail;
            f.songs="{\"code\":200,\"songs\":["+String.join(",",remaining.subList(0,10))+"]}";
            var first=f.load(query,account);
            check(first.items().size()==20 && first.totalCount()==55 && first.hasMore());
            check(first.items().getFirst().target().equals("1") && first.items().getLast().target().equals("20"));
            check(first.items().stream().allMatch(i->i.enabled() && COVER.equals(i.cover())));
            check(f.requests.getLast().getURL().getQuery().equals("ids=%5B11%2C12%2C13%2C14%2C15%2C16%2C17%2C18%2C19%2C20%5D"));
            f.songs="{\"code\":200,\"songs\":["+String.join(",",remaining.subList(30,45))+"]}";
            var last=f.load(new Query(AccountPlatform.NETEASE,View.FOLDER,3136952023L,3),account);
            check(last.items().size()==15 && !last.hasMore() && last.items().getFirst().target().equals("41"));
            f.songs="{\"code\":200,\"songs\":["+String.join(",",remaining)+"]}";
            try(var request=new RequestScope(()->true)) {
                var all=new CatalogClient(account,CLOCK,f).loadAll(query,request);
                check(all.totalCount()==55 && all.items().size()==55 && all.items().getLast().target().equals("55"));
            }
            // An explicit empty list is valid; malformed metadata must not be silently dropped.
            f.detail="{\"code\":200,\"playlist\":{\"id\":3136952023,\"name\":\"Radar\",\"trackIds\":[],\"tracks\":[]}}";
            check(f.load(query,account).items().isEmpty());
            for(String invalid:List.of(
                    detail.replace("\"alg\":null","\"alg\":\"other\""),
                    detail.replace("\"alg\":\"radar_fixture\"","\"alg\":{}"),
                    detail.replace("\"alg\":\"radar_fixture\"","\"alg\":\"radar_fixture\",\"alg\":\"third\""),
                    detail.replace("\"code\":200","\"code\":200,\"code\":200"),
                    detail.replace("\"id\":1}","\"id\":1,\"id\":1}"),
                    detail.replace("\"id\":2}","\"id\":1}"))) {
                f.detail=invalid;
                safeFailure(()->f.load(query,account),CatalogFailure.Stage.NET_CONTENTS,CatalogFailure.Reason.RESPONSE,null);checks++;
            }
        } finally {account.retire();}
    }
    private static String row(LibraryController library) throws Exception {
        for(int i=0;i<400;i++){var rows=(List<?>)library.snapshot().get("items");if(!rows.isEmpty())return (String)((Map<?,?>)rows.getFirst()).get("token");Thread.sleep(5);}throw new AssertionError("Timeout");
    }
    private static void revoke() throws Exception {
        var calls=new AtomicInteger();var started=new CountDownLatch(1);var release=new CountDownLatch(1);var blocked=new AtomicBoolean();
        try(var library=new LibraryController(p->null,()->true,t->{throw new AssertionError("No playback");},()->{},Clock.systemUTC(),a->(q,k,s,r)->
                new Page("List",List.of(new Item(Kind.TRACK,"1","Song","",1000,true,q.page()==1?null:COVER)),true,Instant.MAX),
                (a,q,r)->{throw new AssertionError("Not Bili");},(a,item,r)->{
                    calls.incrementAndGet(); if(blocked.get()){started.countDown();try{release.await();}catch(InterruptedException e){throw new java.io.IOException(e);}}return COVER;
                });var request=new RequestScope(()->true)) {
            library.browse(AccountPlatform.NETEASE,View.DISCOVER);String token=row(library);
            check(calls.get()==0);check(library.resolveCover(token,request).equals(COVER) && calls.get()==1);
            check(library.resolveCover(token,request,true)==null && calls.get()==1);
            library.turn(1);token=row(library);check(library.resolveCover(token,request).equals(COVER) && calls.get()==1);
            check(library.resolveCover(token,request,true).equals(COVER) && calls.get()==2);
            blocked.set(true);String active=token;var result=new AtomicReference<URI>();var error=new AtomicReference<Throwable>();
            Thread worker=Thread.ofPlatform().start(()->{try{result.set(library.resolveCover(active,request,true));}catch(Throwable e){error.set(e);}});
            try {check(started.await(2,TimeUnit.SECONDS));library.accountChanged(AccountPlatform.NETEASE);}finally{release.countDown();worker.join(2000);}
            check(!worker.isAlive() && result.get()==null && error.get()==null);
        } finally {release.countDown();}
    }
}
