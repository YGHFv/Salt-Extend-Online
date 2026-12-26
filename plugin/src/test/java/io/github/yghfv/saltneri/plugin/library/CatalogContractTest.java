package io.github.yghfv.saltneri.plugin.library;

import io.github.yghfv.saltneri.plugin.auth.*;
import io.github.yghfv.saltneri.plugin.net.RequestScope;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static io.github.yghfv.saltneri.plugin.library.Catalog.*;
import static io.github.yghfv.saltneri.plugin.library.CatalogFailure.*;

/** Synthetic personal/public catalogs only; never reads an actual account or playlist. */
public final class CatalogContractTest {
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-07T00:00:00Z"), ZoneOffset.UTC);
    private static int checks;
    static void check(boolean v) { checks++; if (!v) throw new AssertionError("Catalog check " + checks); }
    @FunctionalInterface interface Action { void run() throws Exception; }
    static void fails(Action action) throws Exception { try { action.run(); throw new AssertionError("Expected rejection"); } catch (IOException | IllegalArgumentException | IllegalStateException | SecurityException expected) { check(!String.valueOf(expected.getMessage()).contains("SECRET")); } }
    static void safeFailure(Action action, Stage stage, Reason reason, Long code) throws Exception {
        try { action.run(); throw new AssertionError("Expected safe catalog rejection"); }
        catch (CatalogFailure expected) {
            check(expected.stage() == stage && expected.reason() == reason && Objects.equals(expected.code(), code));
            String diagnostic = CatalogFailure.diagnostic(expected);
            check(diagnostic.contains(stage.name() + "/" + reason.name()));
            check(!diagnostic.contains("SECRET") && !diagnostic.contains("https:") && !diagnostic.contains("COOKIE") && expected.getCause() == null);
        }
    }
    static AccountCredentials account(AccountPlatform platform) throws IOException {
        var jar = new ScopedCookies(platform, CLOCK); jar.accept(URI.create("https://" + platform.domain() + "/"), List.of(platform.loginCookie() + "=COOKIE_SECRET; Domain=." + platform.domain() + "; Path=/; Secure; Max-Age=3600"));
        return new AccountCredentials(platform, "42", jar.snapshot(), CLOCK);
    }
    static final class Response extends HttpURLConnection {
        final String json; final List<String> cookies; boolean disconnected;
        int status = 200; String contentType = "application/json";
        Response(URI uri, String json, List<String> cookies) throws IOException { super(uri.toURL()); this.json = json; this.cookies = cookies; }
        public void connect() { } public int getResponseCode() { return status; }
        public String getHeaderField(String name) { return name.equalsIgnoreCase("Content-Type") ? contentType : null; }
        public Map<String,List<String>> getHeaderFields() { return Map.of("Set-Cookie", cookies); }
        public InputStream getInputStream() { return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)); }
        public void disconnect() { disconnected = true; } public boolean usingProxy() { return false; }
    }
    static final class Fixture implements CatalogHttp.Opener {
        String discovery = "{\"code\":200,\"result\":[{\"id\":10,\"name\":\"Discovery\",\"trackCount\":22}]}";
        String personal = "{\"code\":200,\"more\":true,\"playlist\":[{\"id\":10,\"name\":\"Liked\",\"trackCount\":22,\"creator\":{\"userId\":42,\"nickname\":\"Fixture creator\"},\"specialType\":5},{\"id\":11,\"name\":\"Mine\",\"creator\":{\"userId\":42,\"nickname\":\"Fixture creator\"}},{\"id\":12,\"name\":\"Saved\",\"creator\":{\"userId\":99},\"subscribed\":true}]}";
        String detail = "{\"code\":200,\"playlist\":{\"id\":10,\"name\":\"Playlist\",\"trackIds\":[{\"id\":1},{\"id\":2},{\"id\":3}]}}";
        String songs = "{\"code\":200,\"songs\":[{\"id\":2,\"name\":\"Paid\",\"fee\":1,\"dt\":120000,\"ar\":[]},{\"id\":1,\"name\":\"Free\",\"fee\":0,\"duration\":120000,\"artists\":[{\"name\":\"Artist\"}]}]}";
        String albums="{\"code\":200,\"count\":0,\"hasMore\":false,\"data\":[]}";
        String album="{\"code\":200,\"album\":{\"id\":10,\"name\":\"Album\"},\"songs\":[]}";
        String netSearch = "{\"code\":200,\"result\":{\"songCount\":21,\"songs\":["
                + "{\"id\":1,\"name\":\"Free\",\"fee\":0,\"dt\":120000,\"ar\":[{\"name\":\"A\"},{\"name\":\"B\"}],\"al\":{\"picUrl\":\"http://p1.music.126.net/cover.jpg\"}},"
                + "{\"id\":2,\"name\":\"Paid\",\"fee\":1,\"duration\":180000,\"artists\":[{\"name\":\"Legacy artist\"}],\"album\":{\"picUrl\":\"https://p2.music.126.net/legacy.jpg\"}},"
                + "{\"id\":3,\"name\":\"Deleted\",\"fee\":0,\"dt\":120000,\"st\":-1},{\"id\":0,\"name\":\"Invalid\"},"
                + "{\"id\":1,\"name\":\"Duplicate\"},{\"id\":4,\"name\":\" \"}]}}";
        byte[] searchForm, playlistForm;
        String created = "{\"code\":0,\"data\":{\"count\":30,\"list\":[{\"id\":20,\"mid\":42,\"title\":\"Favorites\",\"media_count\":5},{\"season_id\":30,\"name\":\"Collection\",\"type\":21}]}}";
        String resources = "{\"code\":0,\"data\":{\"info\":{\"id\":20,\"title\":\"Favorites\"},\"has_more\":true,\"medias\":[{\"id\":1,\"type\":2,\"bvid\":\"BV17x411w7KC\",\"title\":\"Video\",\"duration\":60},{\"id\":2,\"type\":2,\"title\":\"Deleted\",\"duration\":0}]}}";
        String collection = "{\"code\":0,\"data\":{\"meta\":{\"season_id\":30,\"mid\":99,\"name\":\"Collection\",\"total\":21},\"page\":{\"total\":21},\"archives\":[{\"aid\":1,\"bvid\":\"BV17x411w7KC\",\"title\":\"Video\",\"duration\":60,\"pic\":\"//i0.hdslb.com/fixture.jpg\"},{\"aid\":2,\"title\":\"Deleted\",\"duration\":0}]}}";
        String identity = "42"; boolean issueCsrfOnVerify, verified;
        String nextCreated;
        String search = "{\"code\":0,\"data\":{\"page\":1,\"pagesize\":20,\"numResults\":21,\"numPages\":2,\"result\":["
                + "{\"type\":\"video\",\"bvid\":\"BV17x411w7KC\",\"title\":\"A <em class=\\\"keyword\\\">song</em> &amp; music\",\"author\":\"Artist\",\"duration\":\"04:16\",\"pic\":\"//i0.hdslb.com/song.jpg\"},"
                + "{\"type\":\"video\",\"bvid\":\"invalid\",\"title\":\"Deleted\",\"duration\":\"00:00\"},"
                + "{\"type\":\"bili_user\",\"title\":\"Not a video\"}]}}";
        String collectionArtwork = "{\"code\":0,\"data\":{\"meta\":{\"season_id\":30,\"mid\":99,\"cover\":\"\"},\"archives\":[{\"pic\":\"//i0.hdslb.com/first.jpg@96w.webp\"}]}}";
        String audioList = "{\"code\":0,\"data\":{\"curPage\":0,\"totalSize\":22,\"pageSize\":20,\"data\":[" + audioRow(18112, 396194, "末世歌者", "COPY", "洛天依 · COPY", 361, 1518282000, 1503024521000L, "http://i0.hdslb.com/bfs/music/18112.jpg", 474382) + "," + audioRow(754621, 396194, "世末歌者", "COPY", "洛天依 · COPY", 176, 0, 1551110400000L, "https://i0.hdslb.com/bfs/music/754621.jpg", 106000) + "]}}";
        String audioInfo = "{\"code\":0,\"data\":" + audioSong(18112, 396194, "末世歌者", "COPY", "洛天依 · COPY", 361, 1518282000, 1503024521000L, "http://i0.hdslb.com/bfs/music/18112.jpg", 474382, "") + "}";
        java.util.function.Function<URI, String> audioListResponse;
        String failPath = "", statusPath = "", htmlPath = ""; int status = 200; IOException failure;
        final List<Response> requests = new ArrayList<>();
        public HttpURLConnection open(URI uri, byte[] form) throws IOException {
            if (uri.getPath().equals("/api/v6/playlist/detail")) playlistForm=form.clone();
            if (uri.getPath().equals(failPath)) throw failure;
            String json = switch (uri.getPath()) {
                case "/" -> "<html></html>"; case "/weapi/w/nuser/account/get" -> "{\"code\":200,\"account\":{\"id\":" + identity + "},\"profile\":{\"userId\":" + identity + "}}";
                case "/x/web-interface/nav" -> "{\"code\":0,\"data\":{\"isLogin\":true,\"mid\":" + identity + ",\"wbi_img\":{\"img_url\":\"https://i0.hdslb.com/bfs/wbi/abcdefghijklmnopqrstuvwxyz012345.png\",\"sub_url\":\"https://i0.hdslb.com/bfs/wbi/012345abcdefghijklmnopqrstuvwxyz.png\"}}}";
                case "/weapi/personalized/playlist" -> discovery; case "/weapi/user/playlist" -> personal;
                case "/api/v6/playlist/detail" -> detail; case "/api/song/detail" -> songs;
                case "/weapi/album/sublist" -> albums; case "/api/v1/album/10" -> album;
                case "/weapi/cloudsearch/get/web" -> netSearch;
                case "/x/v3/fav/folder/created/list", "/x/v3/fav/folder/collected/list" -> created;
                case "/x/v3/fav/resource/list" -> resources;
                case "/x/polymer/web-space/seasons_archives_list" -> collection;
                case "/x/web-interface/wbi/search/type" -> search;
                case "/audio/music-service-c/web/song/upper" -> audioList;
                case "/audio/music-service-c/web/song/info" -> audioInfo;
                default -> throw new AssertionError("Unexpected endpoint");
            };
            if (uri.getPath().equals("/audio/music-service-c/web/song/upper") && audioListResponse != null) json = audioListResponse.apply(uri);
            if (uri.getPath().endsWith("/collected/list") && uri.getQuery().contains("pn=2") && nextCreated != null) json = nextCreated;
            if (uri.getPath().endsWith("/seasons_archives_list") && uri.getQuery().contains("page_size=1&")) json = collectionArtwork;
            List<String> cookies = List.of();
            if (uri.getPath().equals("/weapi/w/nuser/account/get") && issueCsrfOnVerify) {
                verified = true;
                cookies = List.of("__csrf=fixture_csrf; Path=/weapi; Secure");
            }
            if (uri.getPath().startsWith("/weapi/") && !uri.getPath().contains("account/get")) { check(form != null); check(uri.getRawQuery().equals("csrf_token="+(verified ? "fixture_csrf" : ""))); }
            if (uri.getPath().equals("/weapi/cloudsearch/get/web")) searchForm = form.clone();
            Response response = new Response(uri, json, cookies);
            if (uri.getPath().equals(statusPath)) response.status = status;
            if (uri.getPath().equals(htmlPath)) response.contentType = "text/html";
            requests.add(response); return response;
        }
        Page load(Query query, AccountCredentials account) throws IOException { try (RequestScope scope = new RequestScope(() -> true)) { return new CatalogClient(account, CLOCK, this).load(query, scope); } }
    }
    static String audioSong(long sid, long uid, String title, String uname, String author, long duration,
                            long passtime, long ctime, String cover, long plays, String extra) {
        return "{\"id\":" + sid + ",\"uid\":" + uid + ",\"uname\":\"" + uname + "\",\"author\":\"" + author
                + "\",\"title\":\"" + title + "\",\"cover\":\"" + cover + "\",\"duration\":" + duration
                + ",\"passtime\":" + passtime + ",\"ctime\":" + ctime + ",\"statistic\":{\"play\":" + plays + "}" + extra + "}";
    }
    static String audioRow(long sid, long uid, String title, String uname, String author, long duration,
                           long passtime, long ctime, String cover, long plays) {
        return audioSong(sid, uid, title, uname, author, duration, passtime, ctime, cover, plays, "");
    }
    static String audioList(int curPage, long totalSize, String... rows) {
        return "{\"code\":0,\"data\":{\"curPage\":" + curPage + ",\"totalSize\":" + totalSize + ",\"pageSize\":20,\"data\":[" + String.join(",", rows) + "]}}";
    }
    public static void main(String[] args) throws Exception {
        Fixture publicPage = new Fixture(); Page discovery = publicPage.load(new Query(AccountPlatform.NETEASE, View.DISCOVER, 0, 1), null);
        check(discovery.items().size() == 1 && !discovery.hasMore()); check(publicPage.requests.size() == 1); check(publicPage.requests.stream().noneMatch(r -> String.valueOf(r.getRequestProperty("Cookie")).contains("MUSIC_U")));
        check(publicPage.requests.stream().allMatch(r -> r.disconnected));
        Page publicSongs = new Fixture().load(new Query(AccountPlatform.NETEASE, View.FOLDER, 10, 1), null);
        check(publicSongs.items().size() == 3); check(publicSongs.items().get(0).target().equals("1") && publicSongs.items().get(0).enabled());
        check(!publicSongs.items().get(1).enabled() && !publicSongs.items().get(2).enabled()); check(publicSongs.items().get(2).title().contains("Unavailable"));
        // QQ's distinct gateway/OAuth protocol is covered by QqMusicContractTest.
        for (AccountPlatform platform : List.of(AccountPlatform.BILIBILI,AccountPlatform.NETEASE)) {
            AccountCredentials account = account(platform);
            try {
                Fixture fixture = new Fixture(); Page mine = fixture.load(new Query(platform, View.MINE, 0, 1), account);
                check(mine.title().equals(platform==AccountPlatform.BILIBILI ? "\u6536\u85cf" : "\u6211\u7684\u6b4c\u5355"));
                check(fixture.load(new Query(platform,View.SAVED,0,1),account).title().equals("\u8ba2\u9605"));
                if(platform==AccountPlatform.NETEASE) {
                    var contents=fixture.load(new Query(platform,View.FOLDER,10,1),account);
                    check(contents.items().get(1).enabled() && !contents.items().get(2).enabled());
                }
                check(mine.items().size() == 2 && mine.hasMore()); check(fixture.requests.getFirst().getRequestProperty("Cookie").contains("COOKIE_SECRET"));
                if (platform == AccountPlatform.NETEASE) { check(mine.items().getFirst().subtitle().equals("Fixture creator")); Page saved = fixture.load(new Query(platform, View.SAVED, 0, 2), account); check(saved.items().size() == 1 && saved.items().getFirst().target().equals("12")); }
                else { check(mine.items().getFirst().enabled()); check(!mine.items().getLast().enabled()); Page videos = fixture.load(new Query(platform, View.FOLDER, 20, 1), account); check(videos.items().getFirst().target().equals("BV17x411w7KC")); check(videos.items().getFirst().enabled() && !videos.items().getLast().enabled()); }
                Fixture mismatch = new Fixture(); mismatch.identity = "43"; fails(() -> mismatch.load(new Query(platform, View.MINE, 0, 1), account)); check(mismatch.requests.size() == 1);
                account.retire(); fails(() -> fixture.load(new Query(platform, View.MINE, 0, 1), account));
            } finally { account.retire(); }
            fails(() -> new Fixture().load(new Query(platform, View.MINE, 0, 1), null));
            safeFailure(() -> new Fixture().load(new Query(platform, View.MINE, 0, 1), null),
                    platform == AccountPlatform.BILIBILI ? Stage.BILI_CREATED : Stage.NET_PLAYLISTS, Reason.LOGIN_REQUIRED, null);
        }
        AccountCredentials bili = account(AccountPlatform.BILIBILI);
        try {
            Fixture results = new Fixture();
            Query searchQuery = new Query(AccountPlatform.BILIBILI, View.SEARCH, 0, 1, 0, " \u6d1b\u5929\u4f9d & music ");
            Page found = results.load(searchQuery,bili);
            check(found.totalPages()==2 && found.hasMore() && found.items().size()==1);
            check(found.items().getFirst().title().equals("A song & music") && found.items().getFirst().count()==256000);
            check(found.items().getFirst().target().equals("BV17x411w7KC") && found.items().getFirst().cover()!=null);
            String signed = results.requests.getLast().getURL().getQuery();
            check(signed.contains("search_type=video") && signed.contains("keyword=%E6%B4%9B%E5%A4%A9%E4%BE%9D%20%26%20music") && signed.contains("w_rid="));
            check(!searchQuery.toString().contains("music"));
            results.search = results.search.replace("\"page\":1", "\"page\":2");
            check(!results.load(new Query(AccountPlatform.BILIBILI,View.SEARCH,0,2,0,searchQuery.keyword()),bili).hasMore());
            safeFailure(() -> results.load(searchQuery,bili),Stage.BILI_SEARCH,Reason.RESPONSE,null);
            results.search = "{\"code\":-412,\"message\":\"SECRET\"}";
            safeFailure(() -> results.load(searchQuery,bili),Stage.BILI_SEARCH,Reason.API,-412L);
            safeFailure(() -> results.load(searchQuery,null),Stage.BILI_SEARCH,Reason.LOGIN_REQUIRED,null);
            for(String invalid : List.of("", " ", "a\nb", "x".repeat(101))) fails(() -> new Query(AccountPlatform.BILIBILI,View.SEARCH,0,1,0,invalid));
            check(new Query(AccountPlatform.NETEASE,View.SEARCH,0,1,0,"music").platform()==AccountPlatform.NETEASE);
            check(new Fixture().load(new Query(AccountPlatform.BILIBILI,View.MINE,0,1),bili).totalPages()==2);
            check(new Fixture().load(new Query(AccountPlatform.BILIBILI,View.COLLECTION,30,1,99),bili).totalPages()==2);
            for (View view : List.of(View.FOLDER, View.COLLECTION)) {
                Query query = view == View.FOLDER ? new Query(AccountPlatform.BILIBILI,view,20,1) : new Query(AccountPlatform.BILIBILI,view,30,1,99);
                check(new Fixture().load(query,bili).items().getFirst().playCount()==-1);
                String container = view == View.FOLDER ? "cnt_info" : "stat", field = view == View.FOLDER ? "play" : "view";
                for (String value : List.of("0", "12345", "9000000000", "9223372036854775807", "\"23456\"", "null", "-9", "1.5", "\"invalid\"", "9223372036854775808", "true", "{}")) {
                    Fixture statistics = new Fixture();
                    String replacement = "\"duration\":60,\""+container+"\":{\""+field+"\":"+value+"}";
                    statistics.resources = statistics.resources.replace("\"duration\":60", replacement);
                    statistics.collection = statistics.collection.replace("\"duration\":60", replacement);
                    Item item = statistics.load(query,bili).items().getFirst();
                    long expected = switch(value) { case "0" -> 0; case "12345" -> 12345; case "9000000000" -> 9000000000L;
                        case "9223372036854775807" -> Long.MAX_VALUE; case "\"23456\"" -> 23456; default -> -1; };
                    check(item.playCount()==expected && item.enabled() && item.count()==60000);
                    check(statistics.requests.size()==2);
                }
                for (String stats : List.of("null", "{}", "[]", "\"invalid\"")) {
                    Fixture statistics = new Fixture();
                    String replacement = "\"duration\":60,\""+container+"\":"+stats;
                    statistics.resources = statistics.resources.replace("\"duration\":60", replacement);
                    statistics.collection = statistics.collection.replace("\"duration\":60", replacement);
                    Item item = statistics.load(query,bili).items().getFirst();
                    check(item.playCount()==-1 && item.enabled());
                }
            }
            check(publicSongs.items().getFirst().playCount()==-1);
            Fixture paging = new Fixture();
            for (String flag : List.of("true", "1")) {
                paging.created = "{\"code\":0,\"data\":{\"has_more\":" + flag + ",\"list\":[{\"id\":20,\"title\":\"One visible row\"}]}}";
                check(paging.load(new Query(AccountPlatform.BILIBILI, View.SAVED, 0, 1), bili).hasMore());
            }
            String full = java.util.stream.LongStream.rangeClosed(1,20).mapToObj(id -> "{\"id\":"+id+",\"title\":\"Folder\"}").collect(java.util.stream.Collectors.joining(","));
            paging.created = "{\"code\":0,\"data\":{\"list\":["+full+"]}}";
            paging.nextCreated = "{\"code\":0,\"data\":{\"list\":[{\"id\":21,\"title\":\"Last\"}]}}";
            int before = paging.requests.size();
            check(paging.load(new Query(AccountPlatform.BILIBILI, View.SAVED, 0, 1), bili).hasMore());
            check(paging.requests.size() == before + 3 && paging.requests.getLast().getURL().getQuery().contains("pn=2"));
            paging.nextCreated = "{\"code\":0,\"data\":{\"list\":[]}}";
            check(!paging.load(new Query(AccountPlatform.BILIBILI, View.SAVED, 0, 1), bili).hasMore());
            paging.created = paging.created.replace("\"list\":", "\"count\":20,\"list\":");
            before = paging.requests.size();
            check(!paging.load(new Query(AccountPlatform.BILIBILI, View.SAVED, 0, 1), bili).hasMore());
            check(paging.requests.size() == before + 2);
            paging.resources = paging.resources.replace("\"has_more\":true", "\"has_more\":1");
            check(paging.load(new Query(AccountPlatform.BILIBILI, View.FOLDER, 20, 1), bili).hasMore());
            paging.resources = paging.resources.replace("\"has_more\":1,", "").replace("\"title\":\"Favorites\"", "\"title\":\"Favorites\",\"media_count\":21");
            check(paging.load(new Query(AccountPlatform.BILIBILI, View.FOLDER, 20, 1), bili).hasMore());
            paging.collection = paging.collection.replace("\"page\":{\"total\":21},", "");
            check(paging.load(new Query(AccountPlatform.BILIBILI, View.COLLECTION, 30, 1, 99), bili).hasMore());
            try (RequestScope request = new RequestScope(() -> true)) {
                var client = new CatalogClient(bili, CLOCK, paging); var query = new Query(AccountPlatform.BILIBILI, View.COLLECTION, 30, 1, 99);
                check(client.collectionCover(query,request).toString().equals("https://i0.hdslb.com/first.jpg"));
                check(paging.requests.getLast().getURL().getQuery().contains("page_size=1&"));
                paging.collectionArtwork = paging.collectionArtwork.replace("\"cover\":\"\"", "\"cover\":\"//i1.biliimg.com/meta.jpg\"");
                check(client.collectionCover(query,request).toString().equals("https://i1.biliimg.com/meta.jpg"));
                paging.collectionArtwork = paging.collectionArtwork.replace("\"mid\":99", "\"mid\":98");
                fails(() -> client.collectionCover(query,request));
            }
            Fixture types = new Fixture();
            types.created = "{\"code\":0,\"data\":{\"count\":7,\"list\":["
                    + "{\"id\":20,\"mid\":42,\"title\":\"Default\",\"type\":1},"
                    + "{\"id\":21,\"mid\":42,\"title\":\"Music\",\"type\":0},"
                    + "{\"id\":22,\"title\":\"Legacy\",\"type\":11},"
                    + "{\"id\":23,\"title\":\"No type\"},"
                    + "{\"season_id\":24,\"name\":\"Collection\",\"type\":21},"
                    + "{\"id\":25,\"season_id\":25,\"name\":\"Conflicting collection\",\"type\":11},"
                    + "{\"id\":26,\"title\":\"Unknown\",\"type\":99}]}}";
            Page createdTypes = types.load(new Query(AccountPlatform.BILIBILI, View.MINE, 0, 1), bili);
            check(createdTypes.items().size() == 7 && !createdTypes.hasMore());
            check(createdTypes.items().subList(0, 4).stream().allMatch(i -> i.kind() == Kind.FOLDER && i.enabled()));
            check(createdTypes.items().get(0).target().equals("20") && createdTypes.items().get(1).target().equals("21"));
            check(createdTypes.items().subList(4, 7).stream().noneMatch(Item::enabled));
            check(createdTypes.items().getLast().subtitle().contains("type=99"));
            Page savedTypes = types.load(new Query(AccountPlatform.BILIBILI, View.SAVED, 0, 1), bili);
            check(!savedTypes.items().get(0).enabled() && !savedTypes.items().get(1).enabled());
            check(savedTypes.items().get(2).enabled() && savedTypes.items().get(3).enabled());
            check(savedTypes.items().subList(4, 7).stream().noneMatch(Item::enabled));
            Fixture collections = new Fixture();
            collections.created = "{\"code\":0,\"data\":{\"count\":4,\"list\":["
                    + "{\"id\":900,\"season_id\":30,\"name\":\"Collection\",\"type\":21,\"upper\":{\"mid\":99}},"
                    + "{\"id\":31,\"title\":\"Typed collection\",\"type\":21,\"mid\":99},"
                    + "{\"id\":32,\"season_id\":32,\"name\":\"Deleted collection\",\"mid\":99,\"state\":-1},"
                    + "{\"id\":30,\"title\":\"Same ID folder\",\"type\":11}]}}";
            Page lists = collections.load(new Query(AccountPlatform.BILIBILI, View.SAVED, 0, 1), bili);
            check(lists.items().getFirst().kind() == Kind.COLLECTION && lists.items().getFirst().target().equals("30"));
            check(lists.items().getFirst().enabled() && lists.items().getFirst().owner() == 99);
            check(lists.items().get(1).enabled() && lists.items().get(1).target().equals("31"));
            check(!lists.items().get(2).enabled() && lists.items().getLast().kind() == Kind.FOLDER);
            Query collectionQuery = new Query(AccountPlatform.BILIBILI, View.COLLECTION, 30, 1, 99);
            Page archives = collections.load(collectionQuery, bili);
            check(archives.hasMore() && archives.items().size() == 2 && archives.title().equals("Collection"));
            check(archives.items().getFirst().enabled() && archives.items().getFirst().target().equals("BV17x411w7KC"));
            check(!archives.items().getLast().enabled() && archives.items().getFirst().cover() != null);
            String queryString = collections.requests.getLast().getURL().getQuery();
            String expectedQuery = io.github.yghfv.saltneri.plugin.bilibili.BiliWbi.sign("https://api.bilibili.com/x/polymer/web-space/seasons_archives_list",
                    Map.of("mid", "99", "season_id", "30", "page_num", "1", "page_size", "20", "sort_reverse", "false", "web_location", "333.999"),
                    io.github.yghfv.saltneri.plugin.bilibili.BiliWbi.mixin("https://i0.hdslb.com/bfs/wbi/abcdefghijklmnopqrstuvwxyz012345.png", "https://i0.hdslb.com/bfs/wbi/012345abcdefghijklmnopqrstuvwxyz.png"),
                    CLOCK.instant().getEpochSecond()).getRawQuery();
            check(queryString.equals(expectedQuery));
            check(!collections.load(new Query(AccountPlatform.BILIBILI, View.COLLECTION, 30, 2, 99), bili).hasMore());
            check(collections.requests.getLast().getURL().getQuery().contains("page_num=2"));
            collections.collection = collections.collection.replace("\"mid\":99", "\"mid\":98");
            safeFailure(() -> collections.load(collectionQuery, bili), Stage.BILI_COLLECTION, Reason.RESPONSE, null);
            collections.collection = "{\"code\":-404,\"message\":\"COOKIE_SECRET\"}";
            safeFailure(() -> collections.load(collectionQuery, bili), Stage.BILI_COLLECTION, Reason.API, -404L);
            fails(() -> new Query(AccountPlatform.NETEASE, View.COLLECTION, 30, 1, 99));
            fails(() -> new Query(AccountPlatform.BILIBILI, View.COLLECTION, 30, 1));
            Fixture duplicateFolder = new Fixture(); duplicateFolder.created = types.created.replace("\"id\":21", "\"id\":20");
            safeFailure(() -> duplicateFolder.load(new Query(AccountPlatform.BILIBILI, View.MINE, 0, 1), bili), Stage.BILI_CREATED, Reason.RESPONSE, null);
            Fixture biliDenied = new Fixture(); biliDenied.created = "{\"code\":-403,\"message\":\"COOKIE_SECRET https://example.invalid/UID_SECRET\"}";
            safeFailure(() -> biliDenied.load(new Query(AccountPlatform.BILIBILI, View.SAVED, 0, 1), bili), Stage.BILI_SAVED, Reason.API, -403L);
            Fixture contentsDenied = new Fixture(); contentsDenied.statusPath = "/x/v3/fav/resource/list"; contentsDenied.status = 412;
            safeFailure(() -> contentsDenied.load(new Query(AccountPlatform.BILIBILI, View.FOLDER, 20, 1), bili), Stage.BILI_CONTENTS, Reason.HTTP, 412L);
            check(contentsDenied.requests.stream().allMatch(r -> r.disconnected));
            Fixture verifyDenied = new Fixture(); verifyDenied.identity = "43";
            safeFailure(() -> verifyDenied.load(new Query(AccountPlatform.BILIBILI, View.MINE, 0, 1), bili), Stage.BILI_VERIFY, Reason.AUTH, null);
        } finally { bili.retire(); }
        neteaseSearch();
        biliAudio();
        inlineTracks();
        reusedWbi();
        Fixture wrongFolder = new Fixture(); wrongFolder.detail = wrongFolder.detail.replace("\"id\":10", "\"id\":99"); fails(() -> wrongFolder.load(new Query(AccountPlatform.NETEASE, View.FOLDER, 10, 1), null));
        Fixture duplicates = new Fixture(); duplicates.detail = duplicates.detail.replace("\"id\":2", "\"id\":1"); fails(() -> duplicates.load(new Query(AccountPlatform.NETEASE, View.FOLDER, 10, 1), null));
        Fixture foreign = new Fixture(); foreign.songs = foreign.songs.replace("\"id\":2", "\"id\":99"); fails(() -> foreign.load(new Query(AccountPlatform.NETEASE, View.FOLDER, 10, 1), null));
        Fixture denied = new Fixture(); denied.discovery = "{\"code\":301}"; fails(() -> denied.load(new Query(AccountPlatform.NETEASE, View.DISCOVER, 0, 1), null));
        safeFailure(() -> denied.load(new Query(AccountPlatform.NETEASE, View.DISCOVER, 0, 1), null), Stage.NET_DISCOVER, Reason.API, 301L);
        Fixture malformed = new Fixture(); malformed.discovery = "{\"code\":200,\"result\":\"COOKIE_SECRET https://example.invalid/UID_SECRET\"}";
        safeFailure(() -> malformed.load(new Query(AccountPlatform.NETEASE, View.DISCOVER, 0, 1), null), Stage.NET_DISCOVER, Reason.RESPONSE, null);
        Fixture html = new Fixture(); html.htmlPath = "/weapi/personalized/playlist";
        safeFailure(() -> html.load(new Query(AccountPlatform.NETEASE, View.DISCOVER, 0, 1), null), Stage.NET_DISCOVER, Reason.RESPONSE, null);
        Fixture httpDenied = new Fixture(); httpDenied.statusPath = "/weapi/personalized/playlist"; httpDenied.status = 429;
        safeFailure(() -> httpDenied.load(new Query(AccountPlatform.NETEASE, View.DISCOVER, 0, 1), null), Stage.NET_DISCOVER, Reason.HTTP, 429L);
        check(httpDenied.requests.size() == 1 && httpDenied.requests.stream().allMatch(r -> r.disconnected));
        Map<Reason, IOException> networkErrors = Map.of(Reason.NETWORK, new IOException("COOKIE_SECRET https://example.invalid/UID_SECRET"),
                Reason.DNS, new UnknownHostException("UID_SECRET"), Reason.TIMEOUT, new SocketTimeoutException("COOKIE_SECRET"),
                Reason.TLS, new javax.net.ssl.SSLException("URL_SECRET"));
        for (var entry : networkErrors.entrySet()) {
            Fixture network = new Fixture(); network.failPath = "/weapi/personalized/playlist"; network.failure = entry.getValue();
            safeFailure(() -> network.load(new Query(AccountPlatform.NETEASE, View.DISCOVER, 0, 1), null), Stage.NET_DISCOVER, entry.getKey(), null);
        }
        check(!CatalogFailure.diagnostic(new IOException("COOKIE_SECRET https://example.invalid/UID_SECRET")).contains("SECRET"));
        Fixture covers = new Fixture();
        covers.discovery = covers.discovery.replace("\"trackCount\":22", "\"trackCount\":22,\"picUrl\":\"http://p1.music.126.net/fixture.jpg\"");
        check(covers.load(new Query(AccountPlatform.NETEASE, View.DISCOVER, 0, 1), null).items().getFirst().cover().toString().equals("https://p1.music.126.net/fixture.jpg"));
        covers.songs = covers.songs.replace("\"fee\":0", "\"al\":{\"picUrl\":\"https://p2.music.126.net/fixture.jpg\"},\"fee\":0");
        check(covers.load(new Query(AccountPlatform.NETEASE, View.FOLDER, 10, 1), null).items().getFirst().cover().toString().equals("https://p2.music.126.net/fixture.jpg"));
        AccountCredentials coverAccount = account(AccountPlatform.BILIBILI);
        try {
            covers.created = covers.created.replace("\"media_count\":5", "\"media_count\":5,\"cover\":\"//i0.hdslb.com/bfs/archive/folder.jpg\"");
            check(covers.load(new Query(AccountPlatform.BILIBILI, View.MINE, 0, 1), coverAccount).items().getFirst().cover().getHost().equals("i0.hdslb.com"));
            covers.resources = covers.resources.replace("\"duration\":60", "\"duration\":60,\"cover\":\"http://i1.hdslb.com/bfs/archive/video.jpg\"");
            check(covers.load(new Query(AccountPlatform.BILIBILI, View.FOLDER, 20, 1), coverAccount).items().getFirst().cover().getScheme().equals("https"));
            covers.resources = covers.resources.replace("http://i1.hdslb.com/bfs/archive/video.jpg", "https://evil.example/image?token=COOKIE_SECRET");
            Page noCover = covers.load(new Query(AccountPlatform.BILIBILI, View.FOLDER, 20, 1), coverAccount);
            check(noCover.items().getFirst().enabled() && noCover.items().getFirst().cover() == null);
            check(!noCover.toString().contains("COOKIE_SECRET"));
        } finally { coverAccount.retire(); }
        Fixture paged = new Fixture(); String ids = java.util.stream.LongStream.rangeClosed(1, 22).mapToObj(i -> "{\"id\":" + i + "}").collect(java.util.stream.Collectors.joining(","));
        paged.detail = paged.detail.replace("[{\"id\":1},{\"id\":2},{\"id\":3}]", "[" + ids + "]"); paged.songs = "{\"code\":200,\"songs\":[]}";
        Page second = paged.load(new Query(AccountPlatform.NETEASE, View.FOLDER, 10, 2), null); check(second.items().size() == 2 && !second.hasMore()); check(second.items().getFirst().target().equals("21"));
        check(paged.requests.getLast().getURL().getQuery().equals("ids=%5B21%2C22%5D"));
        fails(() -> new Query(AccountPlatform.NETEASE, View.MINE, 0, 0)); fails(() -> new Query(AccountPlatform.NETEASE, View.FOLDER, 0, 1));
        HttpURLConnection post = CatalogHttp.openPinned(URI.create("https://music.163.com/weapi/user/playlist?csrf_token=fixture"), new byte[]{42}); check(post.getRequestMethod().equals("POST")); post.disconnect();
        fails(() -> CatalogHttp.openPinned(URI.create("https://music.163.com/weapi/playlist/manipulate/tracks"), new byte[]{42}));
        try (CatalogHttp http = new CatalogHttp(AccountPlatform.NETEASE, null, CLOCK, (u,f) -> { throw new AssertionError("Unallowed target opened"); }); RequestScope scope = new RequestScope(() -> true)) {
            fails(() -> http.json(URI.create("https://music.163.com/weapi/playlist/manipulate/tracks"), new byte[]{42}, scope));
            fails(() -> http.json(URI.create("https://evil.example/api/song/detail"), null, scope));
        }
        System.out.println("PASS: " + checks + " catalog protocol/pagination/identity/read-only checks (synthetic lists)");
    }
    private static void neteaseSearch() throws Exception {
        Query first = new Query(AccountPlatform.NETEASE,View.SEARCH,0,1,0," \u6d1b\u5929\u4f9d & music ");
        Query second = new Query(AccountPlatform.NETEASE,View.SEARCH,0,2,0,first.keyword());
        check(CatalogClient.neteaseSearchParameters(first).equals(Map.of("s",first.keyword(),"type","1","limit","20","offset","0","total","true")));
        check(CatalogClient.neteaseSearchParameters(second).get("offset").equals("20"));
        Fixture fixture = new Fixture(); Page found = fixture.load(first,null);
        check(found.title().equals("\u641c\u7d22\uff1a"+first.keyword()) && found.totalCount()==21 && found.totalPages()==2 && found.hasMore());
        check(found.items().size()==3 && found.items().getFirst().enabled() && found.items().stream().filter(Item::enabled).count()==1);
        check(found.items().getFirst().subtitle().equals("A / B") && found.items().getFirst().count()==120000);
        check(found.items().getFirst().cover().toString().equals("https://p1.music.126.net/cover.jpg"));
        check(found.items().get(1).subtitle().equals("Legacy artist") && found.items().get(1).count()==180000);
        check(found.items().get(1).cover().toString().equals("https://p2.music.126.net/legacy.jpg"));
        check(fixture.requests.size()==1 && fixture.requests.stream().allMatch(r->r.disconnected));
        check(fixture.requests.stream().noneMatch(r->String.valueOf(r.getRequestProperty("Cookie")).contains("MUSIC_U")));
        String form = new String(fixture.searchForm,StandardCharsets.US_ASCII);
        check(form.startsWith("params=") && form.contains("&encSecKey=") && !form.contains("music"));
        check(!fixture.requests.getLast().getURL().toString().contains("music%") && !first.toString().contains(first.keyword()));
        check(!fixture.load(second,null).hasMore());
        AccountCredentials account = account(AccountPlatform.NETEASE);
        try {
            Fixture signed = new Fixture(); signed.issueCsrfOnVerify = true;
            var page = signed.load(first,account);
            check(page.items().get(1).enabled() && !page.items().get(2).enabled());
            check(signed.requests.getFirst().getURL().getPath().equals("/weapi/w/nuser/account/get"));
            check(signed.requests.getLast().getRequestProperty("Cookie").contains("COOKIE_SECRET"));
            check(signed.requests.size()==2 && signed.requests.getLast().getRequestProperty("Cookie").contains("__csrf="));
            signed.identity="43"; safeFailure(()->signed.load(first,account),Stage.NET_VERIFY,Reason.AUTH,null);
            account.retire(); fails(()->signed.load(first,account));
        } finally { account.retire(); }
        for(String response:List.of("{\"code\":200,\"result\":{\"songCount\":0}}", "{\"code\":200,\"result\":{}}", "{\"code\":200}")) {
            Fixture empty = new Fixture(); empty.netSearch=response; Page page=empty.load(first,null);
            check(page.items().isEmpty() && !page.hasMore() && page.totalPages()==1 && page.totalCount()==0);
        }
        for(String total:List.of("0","-1","1.5","\"21\"","9223372036854775808")) {
            Fixture bad = new Fixture(); bad.netSearch=bad.netSearch.replace("\"songCount\":21","\"songCount\":"+total);
            safeFailure(()->bad.load(first,null),Stage.NET_SEARCH,Reason.RESPONSE,null);
        }
        Fixture huge = new Fixture(); huge.netSearch=huge.netSearch.replace("\"songCount\":21","\"songCount\":9223372036854775807");
        Page last=huge.load(new Query(AccountPlatform.NETEASE,View.SEARCH,0,500,0,"music"),null);
        check(last.totalPages()==500 && !last.hasMore());
        for(String response:List.of("{\"code\":200,\"result\":[]}","{\"code\":200,\"result\":{\"songs\":{}}}",
                "{\"code\":200,\"result\":{\"songCount\":21,\"songs\":["+String.join(",",Collections.nCopies(21,"{}"))+"]}}")) {
            Fixture bad = new Fixture(); bad.netSearch=response; safeFailure(()->bad.load(first,null),Stage.NET_SEARCH,Reason.RESPONSE,null);
        }
        Fixture denied = new Fixture(); denied.netSearch="{\"code\":-462,\"message\":\"COOKIE_SECRET\"}";
        safeFailure(()->denied.load(first,null),Stage.NET_SEARCH,Reason.API,-462L); check(denied.requests.size()==1);
        for(long code:List.of(301L,50000005L)) {
            Fixture login=new Fixture(); login.netSearch="{\"code\":"+code+",\"message\":\"COOKIE_SECRET\"}";
            safeFailure(()->login.load(first,null),Stage.NET_SEARCH,Reason.API,code);
            check(login.requests.size()==1 && CatalogFailure.diagnostic(CatalogFailure.code(Stage.NET_SEARCH,Reason.API,code)).contains("\u767b\u5f55\u7f51\u6613\u4e91"));
        }
        check(!CatalogFailure.diagnostic(CatalogFailure.code(Stage.BILI_SEARCH,Reason.API,50000005L)).contains("\u767b\u5f55\u7f51\u6613\u4e91"));
        Fixture rate = new Fixture(); rate.statusPath="/weapi/cloudsearch/get/web"; rate.status=429;
        safeFailure(()->rate.load(first,null),Stage.NET_SEARCH,Reason.HTTP,429L); check(rate.requests.size()==1);
        Fixture html = new Fixture(); html.htmlPath="/weapi/cloudsearch/get/web";
        safeFailure(()->html.load(first,null),Stage.NET_SEARCH,Reason.RESPONSE,null);
        for(String invalid:List.of("", " ", "a\nb", "x".repeat(101))) fails(()->new Query(AccountPlatform.NETEASE,View.SEARCH,0,1,0,invalid));
        URI endpoint=URI.create("https://music.163.com/weapi/cloudsearch/get/web");
        HttpURLConnection post=CatalogHttp.openPinned(endpoint,new byte[]{42}); check(post.getRequestMethod().equals("POST")); post.disconnect();
        try(CatalogHttp http=new CatalogHttp(AccountPlatform.NETEASE,null,CLOCK,(u,f)->{throw new AssertionError("Invalid search request escaped policy");});
            RequestScope request=new RequestScope(()->true)) {
            fails(()->http.json(endpoint,null,request));
            fails(()->http.json(URI.create("https://evil.example/weapi/cloudsearch/get/web"),new byte[]{42},request));
            fails(()->http.json(URI.create("http://music.163.com/weapi/cloudsearch/get/web"),new byte[]{42},request));
        }
    }
    private static void biliAudio() throws Exception {
        Fixture fixture = new Fixture();
        Query first = new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 1, 396194);
        Page page = fixture.load(first, null);
        check(page.title().equals("音频") && page.totalCount() == 22 && page.totalPages() == 2 && page.hasMore());
        check(page.items().size() == 2);
        Item song = page.items().getFirst();
        check(song.kind() == Kind.TRACK && song.target().equals("au18112") && song.enabled() && song.title().equals("末世歌者"));
        check(song.subtitle().equals("COPY") && song.owner() == 396194 && song.count() == 361000 && song.playCount() == 474382);
        check(song.updatedAt() == 1518282000 && song.cover().toString().equals("https://i0.hdslb.com/bfs/music/18112.jpg"));
        check(page.items().get(1).updatedAt() == 1551110400);
        check(fixture.requests.size() == 1 && fixture.requests.getFirst().getURL().getPath().equals("/audio/music-service-c/web/song/upper"));
        check(fixture.requests.getFirst().getURL().getQuery().equals("uid=396194&pn=0&ps=20&order=1&web_location=333.1387"));
        check(fixture.requests.getFirst().getRequestProperty("Cookie") == null && fixture.requests.getFirst().disconnected);
        Fixture byPlays = new Fixture();
        byPlays.load(new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 1, 396194, "", false, Sort.PLAY_COUNT), null);
        check(byPlays.requests.getFirst().getURL().getQuery().equals("uid=396194&pn=0&ps=20&order=2&web_location=333.1387"));
        Fixture second = new Fixture();
        second.audioList = audioList(1, 22, audioRow(211540, 396194, "旧歌", "COPY", "洛天依 · COPY", 285, 1518282000, 0, "//i0.hdslb.com/a.jpg", 100));
        Page next = second.load(new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 2, 396194), null);
        check(next.items().size() == 1 && !next.hasMore() && second.requests.getFirst().getURL().getQuery().contains("pn=1&"));
        // Bilibili answers unknown uploaders/pages with data:null; that is an empty catalog, not an error.
        for (String empty : List.of("{\"code\":0,\"data\":null}", "{\"code\":0,\"msg\":\"success\"}")) {
            Fixture none = new Fixture(); none.audioList = empty;
            Page blank = none.load(first, null);
            check(blank.items().isEmpty() && !blank.hasMore() && blank.totalCount() == 0 && blank.totalPages() == 1);
        }
        Fixture filtered = new Fixture();
        filtered.audioList = audioList(0, 8,
                audioRow(18112, 396194, "Good", "COPY", "COPY", 361, 1518282000, 0, "http://i0.hdslb.com/a.jpg", 1),
                audioRow(18112, 396194, "Duplicate", "COPY", "COPY", 361, 1518282000, 0, "", 1),
                audioRow(3, 1, "Foreign uploader", "COPY", "COPY", 361, 1518282000, 0, "", 1),
                audioRow(4, 396194, " ", "COPY", "COPY", 361, 1518282000, 0, "", 1),
                audioRow(5, 396194, "Zero duration", "COPY", "COPY", 0, 1518282000, 0, "", 1),
                audioRow(6, 396194, "Too long", "COPY", "COPY", 7 * 24 * 3600 + 1, 1518282000, 0, "", 1),
                audioSong(7, 396194, "Preview", "COPY", "COPY", 361, 1518282000, 0, "", 1, ",\"is_preview\":true"),
                "{\"id\":0}",
                audioRow(8, 396194, "No uploader", "", "", 361, 1518282000, 0, "", 1));
        Page kept = filtered.load(first, null);
        check(kept.items().size() == 2 && kept.items().get(0).target().equals("au18112") && kept.items().get(1).target().equals("au8"));
        check(kept.items().get(1).subtitle().equals(""));
        String oneRow = audioRow(1, 396194, "x", "u", "u", 1, 0, 0, "", 0);
        for (String bad : List.of(audioList(1, 22, oneRow), audioList(0, 0, oneRow), audioList(0, -2),
                audioList(0, 22, Collections.nCopies(21, oneRow).toArray(String[]::new)))) {
            Fixture invalid = new Fixture(); invalid.audioList = bad;
            safeFailure(() -> invalid.load(first, null), Stage.BILI_AUDIO, Reason.RESPONSE, null);
            check(invalid.requests.size() == 1);
        }
        // Real CatalogClient paging over 22 rows: newest-first default, play-count order and bounded reverse.
        String[] rows22 = new String[22];
        for (int id = 1; id <= 22; id++) rows22[id - 1] = audioRow(id, 396194, "Track " + id, "COPY", "COPY", 60 + id, 1700000000 + id, 0, "", 1000L * id);
        java.util.function.Function<URI, String> paged = uri -> {
            int pn = Integer.parseInt(uri.getQuery().replaceAll(".*[?&]pn=(\\d+).*", "$1"));
            int start = pn * 20, end = Math.min(22, start + 20);
            return audioList(pn, 22, java.util.Arrays.copyOfRange(rows22, start, end));
        };
        Fixture pagedFixture = new Fixture(); pagedFixture.audioListResponse = paged;
        Page newest = pagedFixture.load(first, null);
        check(newest.items().size() == 20 && newest.items().getFirst().target().equals("au1") && newest.hasMore() && newest.totalPages() == 2);
        Page newestPage2 = pagedFixture.load(new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 2, 396194), null);
        check(newestPage2.items().size() == 2 && newestPage2.items().getFirst().target().equals("au21") && !newestPage2.hasMore());
        Fixture playsFixture = new Fixture(); playsFixture.audioListResponse = paged;
        Page plays = playsFixture.load(new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 1, 396194, "", false, Sort.PLAY_COUNT), null);
        check(plays.items().size() == 20 && plays.items().getFirst().target().equals("au1") && playsFixture.requests.getLast().getURL().getQuery().contains("order=2"));
        Fixture reverseFixture = new Fixture(); reverseFixture.audioListResponse = paged;
        Page reversed1 = reverseFixture.load(new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 1, 396194, "", true), null);
        check(reversed1.items().size() == 20 && reversed1.items().getFirst().target().equals("au22")
                && reversed1.items().getLast().target().equals("au3") && reversed1.hasMore());
        check(reverseFixture.requests.stream().map(r -> r.getURL().getQuery().replaceAll(".*[?&]pn=(\\d+).*", "$1")).toList().equals(List.of("0", "1")));
        Page reversed2 = reverseFixture.load(new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 2, 396194, "", true), null);
        check(reversed2.items().size() == 2 && reversed2.items().getFirst().target().equals("au2") && reversed2.items().getLast().target().equals("au1") && !reversed2.hasMore());
        Fixture changed = new Fixture(); changed.audioList = audioList(0, 21, rows22[0]);
        changed.audioListResponse = uri -> uri.getQuery().contains("pn=0&") ? audioList(0, 21, java.util.Arrays.copyOfRange(rows22, 0, 20)) : audioList(1, 22, rows22[20], rows22[21]);
        safeFailure(() -> changed.load(new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 1, 396194, "", true), null), Stage.BILI_AUDIO, Reason.RESPONSE, null);
        Fixture denied = new Fixture(); denied.audioList = "{\"code\":-412,\"message\":\"SECRET https://example.invalid/UID_SECRET\"}";
        safeFailure(() -> denied.load(first, null), Stage.BILI_AUDIO, Reason.API, -412L);
        Fixture http = new Fixture(); http.statusPath = "/audio/music-service-c/web/song/upper"; http.status = 429;
        safeFailure(() -> http.load(first, null), Stage.BILI_AUDIO, Reason.HTTP, 429L);
        // AUDIO detail: direct au IDs open an anonymous catalog item; missing/invalid rows stay disabled.
        Fixture detail = new Fixture();
        Page single = detail.load(new Query(AccountPlatform.BILIBILI, View.AUDIO, 0, 1, 0, "au18112"), null);
        check(single.items().size() == 1 && !single.hasMore() && single.totalCount() == 1 && single.totalPages() == 1);
        Item info = single.items().getFirst();
        check(info.kind() == Kind.TRACK && info.target().equals("au18112") && info.enabled() && info.subtitle().equals("COPY")
                && info.count() == 361000 && info.owner() == 396194 && info.playCount() == 474382 && info.updatedAt() == 1518282000);
        check(detail.requests.size() == 1 && detail.requests.getFirst().getURL().getQuery().equals("sid=18112")
                && detail.requests.getFirst().getRequestProperty("Cookie") == null);
        for (String extra : List.of(",\"is_preview\":true", ",\"is_trial\":1")) {
            Fixture gated = new Fixture(); gated.audioInfo = "{\"code\":0,\"data\":" + audioSong(18112, 396194, "T", "COPY", "COPY", 361, 1, 0, "", 0, extra) + "}";
            Page row = gated.load(new Query(AccountPlatform.BILIBILI, View.AUDIO, 0, 1, 0, "au18112"), null);
            check(row.items().size() == 1 && !row.items().getFirst().enabled());
        }
        Fixture missing = new Fixture(); missing.audioInfo = "{\"code\":0,\"data\":" + audioSong(18112, 396194, "", "COPY", "COPY", 0, 0, 0, "", 0, "") + "}";
        Page empty = missing.load(new Query(AccountPlatform.BILIBILI, View.AUDIO, 0, 1, 0, "au18112"), null);
        check(empty.items().size() == 1 && !empty.items().getFirst().enabled() && empty.items().getFirst().updatedAt() == 0);
        Fixture unknown = new Fixture(); unknown.audioInfo = "{\"code\":4511001,\"msg\":\"SECRET\",\"data\":null}";
        safeFailure(() -> unknown.load(new Query(AccountPlatform.BILIBILI, View.AUDIO, 0, 1, 0, "au18112"), null), Stage.BILI_AUDIO, Reason.API, 4511001L);
        for (String infoJson : List.of("{\"code\":0,\"data\":" + audioSong(18113, 396194, "T", "COPY", "COPY", 361, 1, 0, "", 0, "") + "}",
                "{\"code\":0,\"data\":" + audioSong(18112, 396194, "T", "COPY", "COPY", -1, 1, 0, "", 0, "") + "}",
                "{\"code\":0,\"data\":null}")) {
            Fixture invalidInfo = new Fixture(); invalidInfo.audioInfo = infoJson;
            safeFailure(() -> invalidInfo.load(new Query(AccountPlatform.BILIBILI, View.AUDIO, 0, 1, 0, "au18112"), null), Stage.BILI_AUDIO, Reason.RESPONSE, null);
        }
        for (View view : List.of(View.AUTHOR_AUDIO, View.AUDIO)) {
            for (AccountPlatform platform : List.of(AccountPlatform.NETEASE, AccountPlatform.QQMUSIC)) {
                fails(() -> new Query(platform, view, 0, 1, view == View.AUTHOR_AUDIO ? 396194 : 0, view == View.AUDIO ? "au18112" : ""));
            }
            fails(() -> new Query(AccountPlatform.BILIBILI, view, 0, 1, 0));
        }
        for (String keyword : List.of("", "18112", "au0", "auabc", "au99999999999999999999", "av123", "BV17x411w7KC")) {
            fails(() -> new Query(AccountPlatform.BILIBILI, View.AUDIO, 0, 1, 0, keyword));
        }
        fails(() -> new Query(AccountPlatform.BILIBILI, View.AUDIO, 0, 1, 396194, "au18112"));
        fails(() -> new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 1, 396194, "x"));
        fails(() -> new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 1, 396194, "", true, Sort.TITLE));
        fails(() -> new Query(AccountPlatform.BILIBILI, View.AUTHOR_AUDIO, 0, 1, 396194, "", true, Sort.PLAY_COUNT));
        // Authenticated personal video views remain gated, and public audio views never authenticate.
        safeFailure(() -> new Fixture().load(new Query(AccountPlatform.BILIBILI, View.SEARCH, 0, 1, 0, "x"), null), Stage.BILI_SEARCH, Reason.LOGIN_REQUIRED, null);
        AccountCredentials account = account(AccountPlatform.BILIBILI);
        try {
            Fixture signed = new Fixture();
            check(signed.load(first, account).items().size() == 2 && signed.requests.stream().noneMatch(r -> r.getRequestProperty("Cookie") != null));
            check(signed.requests.stream().noneMatch(r -> r.getURL().getPath().equals("/x/web-interface/nav")));
            Fixture signedDetail = new Fixture();
            check(signedDetail.load(new Query(AccountPlatform.BILIBILI, View.AUDIO, 0, 1, 0, "au18112"), account).items().size() == 1);
            check(signedDetail.requests.stream().noneMatch(r -> r.getRequestProperty("Cookie") != null));
        } finally { account.retire(); }
        // AUDIO play-all returns exactly the single enabled track without further requests.
        try (RequestScope request = new RequestScope(() -> true)) {
            Fixture bulk = new Fixture();
            var all = new CatalogClient(null, CLOCK, bulk).loadAll(new Query(AccountPlatform.BILIBILI, View.AUDIO, 0, 1, 0, "au18112"), request);
            check(all.items().size() == 1 && all.items().getFirst().target().equals("au18112") && bulk.requests.size() == 1);
        }
    }
    private static void inlineTracks() throws Exception {
        Fixture fixture=new Fixture();
        String track="{\"id\":1,\"name\":\"Inline\",\"fee\":0,\"dt\":120000,\"ar\":[{\"name\":\"Author\"}],\"al\":{\"picUrl\":\"https://p2.music.126.net/fixture.jpg\"}}";
        fixture.detail="{\"code\":200,\"playlist\":{\"id\":10,\"name\":\"Playlist\",\"trackIds\":[{\"id\":1}],\"tracks\":["+track+"]}}";
        Query first=new Query(AccountPlatform.NETEASE,View.FOLDER,10,1);
        Page page=fixture.load(first,null);
        check(fixture.requests.size()==1 && page.items().getFirst().title().equals("Inline") && page.items().getFirst().enabled());
        check(page.items().getFirst().subtitle().equals("Author") && page.items().getFirst().cover()!=null);
        check(new String(fixture.playlistForm,StandardCharsets.US_ASCII).contains("n=20"));
        Fixture partial=new Fixture();
        partial.detail=fixture.detail.replace("\"trackIds\":[{\"id\":1}]","\"trackIds\":[{\"id\":1},{\"id\":2}]");
        partial.songs="{\"code\":200,\"songs\":[{\"id\":2,\"name\":\"Fetched\",\"fee\":0,\"duration\":90000}]}";
        var two=partial.load(first,null); check(two.items().size()==2 && two.items().get(1).title().equals("Fetched"));
        check(partial.requests.size()==2 && partial.requests.getLast().getURL().getQuery().equals("ids=%5B2%5D"));
        Fixture missingCover=new Fixture(); missingCover.detail=fixture.detail.replace("\"picUrl\":\"https://p2.music.126.net/fixture.jpg\"", "");
        missingCover.songs="{\"code\":200,\"songs\":["+track+"]}";
        check(missingCover.load(first,null).items().getFirst().cover()!=null && missingCover.requests.size()==2);
        Fixture missingArtist=new Fixture(); missingArtist.detail=fixture.detail.replace("\"ar\":[{\"name\":\"Author\"}],", "");
        missingArtist.songs="{\"code\":200,\"songs\":["+track+"]}";
        check(missingArtist.load(first,null).items().getFirst().subtitle().equals("Author") && missingArtist.requests.size()==2);
        for(String rows:List.of(track+","+track,track.replace("\"id\":1","\"id\":99"),String.join(",",Collections.nCopies(21,track)))) {
            Fixture invalid=new Fixture(); invalid.detail=fixture.detail.replace("\"tracks\":["+track+"]","\"tracks\":["+rows+"]");
            safeFailure(()->invalid.load(first,null),Stage.NET_CONTENTS,Reason.RESPONSE,null);
        }
        Fixture order=new Fixture(); order.detail=partial.detail.replace("\"tracks\":["+track+"]","\"tracks\":["+track.replace("\"id\":1","\"id\":2")+","+track+"]");
        check(order.load(first,null).items().stream().map(Item::target).toList().equals(List.of("1","2")) && order.requests.size()==1);
        fixture.load(new Query(AccountPlatform.NETEASE,View.FOLDER,10,2),null);
        check(new String(fixture.playlistForm,StandardCharsets.US_ASCII).contains("n=0"));
    }
    private static void reusedWbi() throws Exception {
        var account=account(AccountPlatform.BILIBILI);
        try {
            for(var query:List.of(new Query(AccountPlatform.BILIBILI,View.COLLECTION,30,1,99),
                    new Query(AccountPlatform.BILIBILI,View.SEARCH,0,1,0,"music"))) {
                Fixture fixture=new Fixture(); fixture.load(query,account);
                check(fixture.requests.size()==2);
                check(fixture.requests.stream().filter(r->r.getURL().getPath().equals("/x/web-interface/nav")).count()==1);
                check(fixture.requests.getLast().getURL().getQuery().contains("w_rid="));
                Fixture mismatch=new Fixture(); mismatch.identity="99";
                safeFailure(()->mismatch.load(query,account),Stage.BILI_VERIFY,Reason.AUTH,null);
                check(mismatch.requests.size()==1);
            }
            var fixture=new Fixture();
            try(var request=new RequestScope(()->true)) {
                new CatalogClient(account,CLOCK,fixture).collectionCover(new Query(AccountPlatform.BILIBILI,View.COLLECTION,30,1,99),request);
                check(fixture.requests.size()==2 && fixture.requests.getLast().getURL().getQuery().contains("page_size=1"));
            }
            for(String optional:List.of("", ",\"wbi_img\":{\"img_url\":\"bad\",\"sub_url\":\"bad\"}")) {
                var navs=new java.util.concurrent.atomic.AtomicInteger(); var fallback=new Fixture();
                CatalogHttp.Opener opener=(uri,form)->{
                    if(uri.getPath().equals("/x/web-interface/nav") && navs.incrementAndGet()==1)
                        return new Response(uri,"{\"code\":0,\"data\":{\"isLogin\":true,\"mid\":42"+optional+"}}",List.of());
                    return fallback.open(uri,form);
                };
                try(var request=new RequestScope(()->true)) {
                    var result=new CatalogClient(account,CLOCK,opener).load(new Query(AccountPlatform.BILIBILI,View.SEARCH,0,1,0,"music"),request);
                    check(navs.get()==2 && result.items().size()==1 && fallback.requests.getLast().getURL().getQuery().contains("w_rid="));
                }
            }
        } finally { account.retire(); }
    }
}
