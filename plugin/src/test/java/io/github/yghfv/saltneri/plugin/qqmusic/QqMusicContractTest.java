package io.github.yghfv.saltneri.plugin.qqmusic;

import io.github.yghfv.saltneri.core.TrackKey;
import io.github.yghfv.saltneri.plugin.auth.*;
import io.github.yghfv.saltneri.plugin.host.SavedTrackStore;
import io.github.yghfv.saltneri.plugin.library.*;
import io.github.yghfv.saltneri.plugin.net.*;
import io.github.yghfv.saltneri.plugin.transport.MediaLease;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static io.github.yghfv.saltneri.plugin.qqmusic.QqMusicHttp.*;

/** Synthetic official gateway/CDN fixtures; no accounts, network, browser or audio engine. */
public final class QqMusicContractTest {
    private static int checks;
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-11-09T00:00:00Z"),ZoneOffset.UTC);
    private static final String MID="00123456789abc",MEDIA="00987654321def",ALBUM="003456789abcde";
    private static void check(boolean ok) {checks++;if(!ok)throw new AssertionError("QQ check "+checks);}
    @FunctionalInterface private interface Action {void run() throws Exception;}
    private static void fails(Action action) throws Exception {
        try {action.run();throw new AssertionError("QQ rejection expected");}
        catch(IOException | IllegalArgumentException | java.util.concurrent.CancellationException expected) {check(!String.valueOf(expected.getMessage()).contains("SECRET"));}
    }
    private static Map<String,Object> song(int index) {
        return Map.of("mid",index==0?MID:String.format(Locale.ROOT,"00%012d",index),"title","QQ fixture "+index,"interval",120,
                "singer",List.of(Map.of("name","Artist")),"album",Map.of("mid",ALBUM,"name","Album"),
                "file",Map.of("media_mid",MEDIA,"size_128mp3",4096,"size_flac",4096,"size_new",List.of(0,0,0,4096)));
    }
    private static final class Response extends HttpURLConnection {
        final byte[] bytes;final Map<String,String> headers;boolean disconnected;
        Response(URI uri,int status,byte[] bytes,Map<String,String> headers) throws IOException {super(uri.toURL());responseCode=status;this.bytes=bytes;this.headers=headers;}
        public void connect() {}
        IOException networkFailure;
        public int getResponseCode() throws IOException {
            if (networkFailure != null) throw networkFailure;
            return responseCode;
        }
        public InputStream getInputStream() {return new ByteArrayInputStream(bytes);}
        public String getHeaderField(String key) {return headers.get(key);}
        public Map<String,List<String>> getHeaderFields() {return headers.containsKey("Set-Cookie")?Map.of("Set-Cookie",List.of(headers.get("Set-Cookie"))):Map.of();}
        public long getContentLengthLong() {return Long.parseLong(headers.getOrDefault("Content-Length","-1"));}
        public void disconnect() {disconnected=true;}
        public boolean usingProxy() {return false;}
    }
    private static final class Fixture implements Opener {
        final List<Response> requests=new ArrayList<>();
        final List<Map<String,Object>> bodies=new ArrayList<>();
        String preview="",vkeyMid=MID,profileId="42",mediaSize="4096";
        int businessCode,dataCode,dataSubcode,denyHigh,denied,playlistTotal=23;
        int phoneSessionCalls;
        int phoneResult;
        long expiration;
        boolean truncated,wrongSong,allQualities,canonicalPath,badEcho,webVkeyEmpty,expirePhoneSessionOnce;String malformed;
        List<String> sip=List.of("http://dl.stream.qqmusic.qq.com/");
        final Map<String,Integer> mediaStatuses=new HashMap<>();
        final Map<String,Integer> hostStatuses=new HashMap<>();
        final Map<String,IOException> networkFailures=new HashMap<>();
        final Set<String> unavailableFormats=new HashSet<>();
        long size320;
        Map<String,Object> discoveryCover=Map.of("default_url","https://y.qq.com/cover.jpg");
        public HttpURLConnection open(URI uri,byte[] body) throws IOException {
            Object data;var headers=new HashMap<String,String>();int status=200;
            if(body!=null) {
                var root=object(BoundedJson.parse(body));bodies.add(root);var req=object(root.get("req_0"));
                var comm=object(root.get("comm"));var param=object(req.get("param"));String method=text(req,"method");
                boolean phone=method.equals("GetSession")
                        ? "42".equals(comm.get("qq")) : method.equals("UrlGetVkey") && number(comm.get("ct"),0)==11;
                data=switch(method) {
                    case "GetLoginUserInfo" -> Map.of("info",Map.of("uin",profileId,"nick","Fixture","logo","https://y.qq.com/avatar.jpg"));
                    case "get_song_detail_yqq" -> {
                        var track=new LinkedHashMap<>(wrongSong?song(1):song(0));
                        if(allQualities) {
                            track.put("vs",Collections.nCopies(31,MEDIA));
                            track.put("file",Map.of("media_mid",MEDIA,"size_128mp3",4096,"size_192ogg",4096,
                                    "size_flac",4096,"size_dolby",4096,"size_new",Collections.nCopies(10,4096)));
                        }
                        if(size320>0) {
                            var file=new LinkedHashMap<>(object(track.get("file")));file.put("size_320mp3",size320);track.put("file",file);
                        }
                        yield Map.of("track_info",track);
                    }
                    case "UrlGetVkey","CgiGetVkey" -> {
                        String filename=(String)array(param.get("filename")).getFirst();
                        boolean reject=denied!=0 || denyHigh!=0 && !filename.startsWith("M500") || unavailableFormats.contains(filename.substring(0,4));
                        String returned=canonicalPath?filename.substring(0,4)+MEDIA+filename.substring(filename.indexOf('.')):filename;
                        String purl=reject?"":preview.isEmpty()?returned+"?guid=1234567890&vkey=TOKEN_SECRET&uin=42&fromtag=0&src=M500":preview;
                        yield Map.of("sip",sip,"midurlinfo",List.of(Map.of(
                                "songmid",vkeyMid,"result",reject?104003:phone?phoneResult:0,"vkey","TOKEN_SECRET","filename",badEcho?"FOREIGN_SECRET":filename,
                                "purl",!phone && webVkeyEmpty?"":purl)));
                    }
                    case "GetSession" -> {
                        boolean renewalEnroll="0".equals(text(comm,"qq"));
                        if(phone && expirePhoneSessionOnce && phoneSessionCalls++==0) yield Map.of("code",1000);
                        yield Map.of("session",Map.of("uid",renewalEnroll?"902":phone?"901":"900",
                                "sid",renewalEnroll?"ENROLL_SID_SECRET":phone?"PHONE_SID_SECRET":"SID_SECRET"));
                    }
                    case "Login","QQLogin" -> {
                        var fresh=new LinkedHashMap<String,Object>();
                        fresh.put("musicid","42");fresh.put("musickey","NEW_SECRET");fresh.put("keyExpiresIn",86400);
                        fresh.put("expired_at",CLOCK.instant().plusSeconds(86400).getEpochSecond());
                        fresh.put("refresh_token","REFRESH_SECRET");
                        yield fresh;
                    }
                    case "get_radio_track" -> Map.of("tracks",List.of(Map.of("Track",song(0)),Map.of("Track",song(1))));
                    case "GetPlayLyricInfo" -> Map.of("lyric",Base64.getEncoder().encodeToString("[00:01.00]Original\n".getBytes(StandardCharsets.UTF_8)),
                            "trans",Base64.getEncoder().encodeToString("[00:01.00]Translation\n[00:02.00]//\n".getBytes(StandardCharsets.UTF_8)));
                    case "DoSearchForQQMusicDesktop" -> Map.of("meta",Map.of("sum",23),"body",Map.of("song",Map.of("list",List.of(song(0)))));
                    case "GetRecommendFeed" -> Map.of("HasMore",false,"List",List.of(Map.of("Playlist",Map.of("basic",Map.of("tid",123,"title","Discover","song_cnt",23,
                            "coverUrl","https://y.qq.com/cover.jpg","cover",discoveryCover)))));
                    case "GetPlaylistByUin" -> Map.of("v_playlist",List.of(Map.of("tid",123,"dirId",201,"dirName","Liked")));
                    case "CgiGetDiss" -> {
                        if(number(param.get("dirid"),0)==202) {
                            var daily=new ArrayList<Object>();for(int i=0;i<30;i++)daily.add(Map.of("songInfo",song(i)));
                            yield Map.of("songlist",daily);
                        }
                        int offset=(int)number(param.get("song_begin"),0);
                        var songs=new ArrayList<Object>();
                        for(int i=offset;i<Math.min(offset+20,playlistTotal-(truncated?1:0));i++)songs.add(song(i));
                        yield Map.of("dirinfo",Map.of("title","Playlist","total_song_num",playlistTotal),"songlist",songs,"hasmore",offset+20<playlistTotal);
                    }
                    default -> throw new IOException("Unexpected QQ fixture method");
                };
                var payload=new LinkedHashMap<>(object(data));
                if(expiration>0 && (method.equals("UrlGetVkey") || method.equals("CgiGetVkey")))payload.put("expiration",expiration);
                if(dataCode!=0)payload.put("code",dataCode);
                if(dataSubcode!=0)payload.put("subcode",dataSubcode);
                byte[] bytes=jsonBytes(Map.of("code",businessCode,"req_0",Map.of("code",0,"data",payload)));
                if(malformed!=null)bytes=malformed.getBytes(StandardCharsets.UTF_8);
                var response=new Response(uri,status,bytes,headers);requests.add(response);return response;
            }
            if("c.y.qq.com".equals(uri.getHost())) {
                if(uri.getPath().contains("fcg_ucc_getcdinfo")) {
                    var songs=new ArrayList<Object>();for(int i=0;i<playlistTotal-(truncated?1:0);i++)songs.add(song(i));
                    data=Map.of("code",0,"cdlist",List.of(Map.of("dissid",123,"dissname","Public Playlist","total_song_num",playlistTotal,"songlist",songs)));
                } else data=Map.of("code",0,"data",Map.of("totaldiss",0,"cdlist",List.of()));
            }
            else {
                status=hostStatuses.getOrDefault(uri.getHost(),mediaStatuses.getOrDefault(uri.getPath().substring(1,5),206));
                headers.put("Content-Range","bytes 0-0/"+mediaSize);headers.put("Content-Length","1");
                var response=new Response(uri,status,new byte[]{42},headers);
                response.networkFailure=networkFailures.get(uri.getHost());
                requests.add(response);return response;
            }
            var response=new Response(uri,status,jsonBytes(data),headers);requests.add(response);return response;
        }
        QqMusicClient client(AccountCredentials a) {return new QqMusicClient(a,CLOCK,this);}
        QqMusicCatalog catalog(AccountCredentials a) {return new QqMusicCatalog(a,CLOCK,this);}
    }
    private static AccountCredentials account() throws IOException {
        return new AccountCredentials(AccountPlatform.QQMUSIC,"42",List.of(
                new ScopedCookies.Entry("qqmusic_key","COOKIE_SECRET","y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600)),
                new ScopedCookies.Entry("tmeLoginType","2","y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600))),CLOCK);
    }
    private static QqMusicClient.Resolved resolve(Fixture f,AccountCredentials a,QqMusicClient.Quality q) throws IOException {
        try(var r=new RequestScope(()->true)) {return f.client(a).resolve(QqMusicTarget.parse(MID),q,a==null?"anonymous-fixture":a.accountScope(),r);}
    }
    public static void main(String[] args) throws Exception {
        check(TrackKey.qqmusic(MID).stableId().equals("qqmusic:song:"+MID));
        var albumless=new LinkedHashMap<String,Object>(song(0));
        albumless.put("album",Map.of("id",0,"mid","","name",""));
        albumless.put("vs",List.of("",ALBUM));
        check(QqMusicClient.parseSong(albumless).cover().getPath().equals("/music/photo_new/T062R800x800M000"+ALBUM+".jpg"));
        check(CoverSource.playbackFallback(QqMusicClient.parseSong(albumless).cover()).getHost().equals("y.gtimg.cn"));
        albumless.put("vs",List.of("","../SECRET"));check(QqMusicClient.parseSong(albumless).cover()==null);
        albumless.put("vs",List.of(""));check(QqMusicClient.parseSong(albumless).cover()==null);
        albumless.put("album",Map.of("mid",ALBUM));albumless.put("vs",List.of("",MEDIA));
        check(QqMusicClient.parseSong(albumless).cover().getPath().equals("/music/photo_new/T002R800x800M000"+ALBUM+".jpg"));
        for(String bad:List.of("123",MID+"x","https://y.qq.com/"+MID,"../"+MID))fails(()->QqMusicTarget.parse(bad));
        check(!AccountPlatform.QQMUSIC.allows("qq.com") && !AccountPlatform.QQMUSIC.allows("y.qq.com.evil"));
        check(CoverSource.parse(AccountPlatform.QQMUSIC,"http://y.qq.com/music/photo_new/cover.jpg")!=null);
        check(CoverSource.parse(AccountPlatform.QQMUSIC,"https://y.qq.com/cover.jpg?vkey=SECRET")==null);
        fails(()->MediaLease.requireTarget(MediaLease.Platform.QQMUSIC,URI.create("https://dl.stream.qqmusic.qq.com.evil/a")));
        fails(()->MediaLease.requireTarget(MediaLease.Platform.QQMUSIC,URI.create("http://dl.stream.qqmusic.qq.com/a")));
        try(var a= new AutoCloseableAccount(account())) {
            fails(()->a.value.header(URI.create("https://graph.qq.com/")));
            var f=new Fixture();var resolved=resolve(f,a.value,QqMusicClient.Quality.STANDARD);
            check(resolved.key().equals(TrackKey.qqmusic(MID)) && resolved.lease().length()==4096);
            check(resolved.lease().belongsTo(a.value.accountScope()) && resolved.metadata().artist().equals("Artist"));
            check(resolved.coverCandidate().toString().contains(ALBUM));
            check(f.requests.size()==4 && f.requests.stream().allMatch(r->r.disconnected));
            check(f.requests.getLast().getRequestProperty("Cookie")==null);
            check(f.requests.getLast().getRequestProperty("Range").equals("bytes=0-0"));
            check(object(f.bodies.getFirst().get("comm")).get("authst").equals("COOKIE_SECRET"));
            f=new Fixture();f.profileId="43";Fixture mismatch=f;fails(()->resolve(mismatch,a.value,QqMusicClient.Quality.STANDARD));check(f.requests.size()==1);
            f=new Fixture();f.businessCode=1000;Fixture rejected=f;fails(()->resolve(rejected,a.value,QqMusicClient.Quality.MASTER));check(f.requests.size()==1);
            for(boolean subcode:List.of(false,true)) {
                var dataRejected=new Fixture();
                if(subcode)dataRejected.dataSubcode=1000;else dataRejected.dataCode=1000;
                fails(()->resolve(dataRejected,a.value,QqMusicClient.Quality.MASTER));
                check(dataRejected.requests.size()==1);
            }
            a.value.retire();check(!resolved.lease().isActive());
        }
        var f=new Fixture();check(resolve(f,null,QqMusicClient.Quality.STANDARD).quality().equals("standard"));
        String[] prefixes={"M500","O600","O800","F000","Q000","Q001","Q003","D004","DT03","AI00"};
        String[] extensions={"mp3","ogg","ogg","flac","flac","flac","ogg","mp4","mp4","flac"};
        for(var quality:QqMusicClient.Quality.values()) {
            var tier=new Fixture();tier.allQualities=true;
            check(resolve(tier,null,quality).quality().equals(quality.key()));
            var param=object(object(tier.bodies.getLast().get("req_0")).get("param"));
            String expected=prefixes[quality.ordinal()]+(quality.ordinal()<4?MID+MEDIA:MEDIA)+"."+extensions[quality.ordinal()];
            check(array(param.get("filename")).equals(List.of(expected)));
            check(tier.requests.getLast().getRequestProperty("Cookie")==null);
            var canonical=new Fixture();canonical.allQualities=true;canonical.canonicalPath=true;
            check(resolve(canonical,null,quality).quality().equals(quality.key()));
            check(canonical.requests.getLast().getURL().getPath().equals("/"+prefixes[quality.ordinal()]+MEDIA+"."+extensions[quality.ordinal()]));
        }
        var authenticated=new Fixture();authenticated.canonicalPath=true;
        authenticated.sip=List.of("http://aqqmusic.tc.qq.com/","http://sjy6.stream.qqmusic.qq.com/");
        try(var a=new AutoCloseableAccount(account())) {
            var resolved=resolve(authenticated,a.value,QqMusicClient.Quality.STANDARD);
            check(authenticated.requests.getLast().getURL().getHost().equals("aqqmusic.tc.qq.com"));
            check(authenticated.requests.getLast().getRequestProperty("Cookie")==null && resolved.lease().length()==4096);
        }
        for(long lifetime:List.of(60L,86400L,Long.MAX_VALUE)) {
            var shortLease=new Fixture();shortLease.expiration=lifetime;
            check(resolve(shortLease,null,QqMusicClient.Quality.STANDARD).expiresAt()
                    .equals(CLOCK.instant().plusSeconds(Math.min(lifetime,30*86400L))));
        }
        var expiring=new Fixture();expiring.expiration=86400;
        try(var a=new AutoCloseableAccount(account())) {
            var resolved=resolve(expiring,a.value,QqMusicClient.Quality.STANDARD);
            check(resolved.lease().expiresAt().equals(CLOCK.instant().plusSeconds(86400)));
        }
        for(String host:List.of("aqqmusic.tc.qq.com.evil","evil.tc.qq.com","qq.com","random.qq.com"))
            fails(()->MediaLease.requireTarget(MediaLease.Platform.QQMUSIC,URI.create("https://"+host+"/media.mp3")));
        f=new Fixture();f.denyHigh=1;check(resolve(f,null,QqMusicClient.Quality.LOSSLESS).quality().equals("standard"));
        check(f.bodies.stream().filter(b->textUnchecked(b).contains("Vkey")).count()==3);
        // Official vkeys may name encodings missing from the CDN: mirrors first, then quality.
        var missingHigh=new Fixture();missingHigh.allQualities=true;
        missingHigh.mediaStatuses.put("F000",404);missingHigh.mediaStatuses.put("O800",410);
        check(resolve(missingHigh,null,QqMusicClient.Quality.LOSSLESS).quality().equals("higher"));
        check(missingHigh.requests.stream().filter(r->!r.getURL().getHost().equals("u.y.qq.com")).count()==3);
        var mirror=new Fixture();mirror.canonicalPath=true;
        mirror.sip=List.of("http://aqqmusic.tc.qq.com/","http://aqqmusic.tc.qq.com/","http://sjy6.stream.qqmusic.qq.com/");
        mirror.hostStatuses.put("aqqmusic.tc.qq.com",404);
        check(resolve(mirror,null,QqMusicClient.Quality.LOSSLESS).quality().equals("lossless"));
        check(mirror.requests.getLast().getURL().getHost().equals("sjy6.stream.qqmusic.qq.com"));
        check(mirror.requests.size()==4 && mirror.requests.stream().allMatch(r->r.disconnected));
        for (IOException failure : List.of(new UnknownHostException(), new ConnectException(),
                new NoRouteToHostException(), new SocketTimeoutException())) {
            var unreachable = new Fixture();
            unreachable.sip = mirror.sip;
            unreachable.networkFailures.put("aqqmusic.tc.qq.com", failure);
            check(resolve(unreachable, null, QqMusicClient.Quality.LOSSLESS).quality().equals("lossless"));
            check(unreachable.requests.size() == 4 && unreachable.requests.stream().allMatch(r -> r.disconnected));
            check(unreachable.requests.getLast().getURL().getHost().equals("sjy6.stream.qqmusic.qq.com"));
            check(unreachable.requests.getLast().getURL().getFile().equals(unreachable.requests.get(2).getURL().getFile()));
        }
        var offline = new Fixture();
        offline.sip = mirror.sip;
        offline.networkFailures.put("aqqmusic.tc.qq.com", new SocketTimeoutException());
        offline.hostStatuses.put("sjy6.stream.qqmusic.qq.com", 404);
        try { resolve(offline, null, QqMusicClient.Quality.LOSSLESS); throw new AssertionError("Network failure expected"); }
        catch (SocketTimeoutException expected) { check(offline.requests.size() == 4); }
        var tls = new Fixture();
        tls.sip = mirror.sip;
        tls.networkFailures.put("aqqmusic.tc.qq.com", new javax.net.ssl.SSLHandshakeException("TLS"));
        fails(() -> resolve(tls, null, QqMusicClient.Quality.LOSSLESS));
        check(tls.requests.size() == 3);
        for(int status:List.of(401,403,412,429,500)) {
            var blocked=new Fixture();blocked.allQualities=true;blocked.sip=mirror.sip;
            blocked.mediaStatuses.put("F000",status);
            try {resolve(blocked,null,QqMusicClient.Quality.LOSSLESS);throw new AssertionError("HTTP rejection expected");}
            catch(MediaRangeProbe.Rejected rejection){check(rejection.status()==status);}
            check(blocked.requests.size()==3); // Never switch quality/mirror on an authorization or service failure.
        }
        var absent=new Fixture();absent.mediaStatuses.put("M500",404);
        try {resolve(absent,null,QqMusicClient.Quality.STANDARD);throw new AssertionError("Missing media expected");}
        catch(MediaRangeProbe.Rejected rejection){check(rejection.status()==404);}
        var corrupt=new Fixture();corrupt.mediaSize="4095";
        fails(()->resolve(corrupt,null,QqMusicClient.Quality.LOSSLESS));
        check(corrupt.requests.size()==3); // An incomplete/mismatched file is still rejected.
        for(boolean missing:List.of(false,true))for(boolean canonical:List.of(false,true)) {
            var hq=new Fixture();hq.size320=4096;hq.canonicalPath=canonical;
            hq.unavailableFormats.add("F000");
            if(missing)hq.mediaStatuses.put("O800",404);else hq.unavailableFormats.add("O800");
            check(resolve(hq,null,QqMusicClient.Quality.LOSSLESS).quality().equals("exhigh"));
            check(hq.requests.getLast().getURL().getPath().equals("/M800"+(canonical?MEDIA:MID+MEDIA)+".mp3"));
            check(hq.bodies.stream().noneMatch(b->b.toString().contains("O600") || b.toString().contains("M500")));
        }
        var hqMismatch=new Fixture();hqMismatch.size320=4095;hqMismatch.unavailableFormats.add("O800");
        fails(()->resolve(hqMismatch,null,QqMusicClient.Quality.HIGH));
        check(hqMismatch.requests.getLast().getURL().getPath().startsWith("/M800"));
        for(String preview:List.of("RS02"+MEDIA+".mp3?vkey=TOKEN_SECRET","M500"+MID+MEDIA+".mp3?vkey=OTHER","https://evil/SECRET",
                "M50000999999999999.mp3?vkey=TOKEN_SECRET","F000"+MEDIA+".mp3?vkey=TOKEN_SECRET",
                "M500"+MEDIA+".flac?vkey=TOKEN_SECRET","M500"+MID+MEDIA+".mp3?notvkey=TOKEN_SECRET",
                "M500"+MEDIA+".mp3?vkey=TOKEN_SECRET&vkey=TOKEN_SECRET",
                "M500"+MEDIA+".mp3?vkey=TOKEN_SECRET_SUFFIX","M500"+MEDIA+".mp3?vkey=OTHER&foo=vkey=TOKEN_SECRET",
                "/M500"+MEDIA+".mp3?vkey=TOKEN_SECRET","../M500"+MEDIA+".mp3?vkey=TOKEN_SECRET",
                "M500"+MEDIA+".mp3#vkey=TOKEN_SECRET","M500%"+MEDIA+".mp3?vkey=TOKEN_SECRET")) {
            var bad=new Fixture();bad.preview=preview;fails(()->resolve(bad,null,QqMusicClient.Quality.STANDARD));check(bad.requests.size()==2);
        }
        var echo=new Fixture();echo.badEcho=true;fails(()->resolve(echo,null,QqMusicClient.Quality.STANDARD));
        var bad=new Fixture();bad.vkeyMid="00999999999999";Fixture wrongMid=bad;fails(()->resolve(wrongMid,null,QqMusicClient.Quality.STANDARD));
        bad=new Fixture();bad.mediaSize="4095";Fixture shortMedia=bad;fails(()->resolve(shortMedia,null,QqMusicClient.Quality.STANDARD));
        bad=new Fixture();bad.denied=1;Fixture denied=bad;fails(()->resolve(denied,null,QqMusicClient.Quality.STANDARD));
        check(denied.bodies.stream().noneMatch(b->b.toString().contains("RS02")));
        var requests=new Fixture();
        try(var r=new RequestScope(()->true)) {
            var search=requests.catalog(null).load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.SEARCH,0,1,0,"Test"),r);
            check(search.hasMore() && search.totalCount()==23 && search.items().getFirst().target().equals(MID));
            check(number(object(requests.bodies.getFirst().get("comm")).get("ct"),0)==11);
            var discovery=requests.catalog(null).load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.DISCOVER,0,1),r);
            check(discovery.items().getFirst().target().equals("123"));
            for(var cover:List.<Map<String,Object>>of(Map.of("big_url","https://music-file.y.qq.com/songlist/u/fixture.jpg?imageView2/4/w/600/h/600"),
                    Map.of("medium_url","http://qpic.y.qq.com/music_cover/fixture/300?n=1"),
                    Map.of("small_url","https://p.qpic.cn/music_cover/fixture/150?n=1"),Map.of())) {
                requests.discoveryCover=cover;
                var page=requests.catalog(null).load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.DISCOVER,0,1),r);
                check(page.items().getFirst().cover()!=null);
                check(!cover.isEmpty() || page.items().getFirst().cover().toString().equals("https://y.qq.com/cover.jpg"));
            }
            var all=requests.catalog(null).loadAll(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.FOLDER,123,1),r);
            check(all.items().size()==23 && all.items().getLast().title().equals("QQ fixture 22"));
            requests.truncated=true;fails(()->requests.catalog(null).loadAll(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.FOLDER,123,1),r));
            fails(()->requests.catalog(null).load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.MINE,0,1),r));
            try(var a=new AutoCloseableAccount(account())) {
                requests.truncated=false;
                check(requests.catalog(a.value).loadAll(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.FOLDER,123,1),r).items().size()==23);
                requests.truncated=true;
                fails(()->requests.catalog(a.value).loadAll(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.FOLDER,123,1),r));
                var mine=requests.catalog(a.value).load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.MINE,0,1),r);
                check(mine.items().getFirst().target().equals(Long.toString(Long.MAX_VALUE)));
                check(requests.catalog(a.value).load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.SAVED,0,1),r).items().isEmpty());
            }
            try(var a=new AutoCloseableAccount(account())) {
                var cache=new QqMusicCatalog.Recommendations();
                var catalog=new QqMusicCatalog(a.value,CLOCK,requests,cache);
                int start=requests.bodies.size();
                var daily=catalog.load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.DAILY,0,1),r);
                var second=new QqMusicCatalog(a.value,CLOCK,requests,cache).load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.DAILY,0,2),r);
                check(daily.items().size()==20 && daily.hasMore() && second.items().size()==10 && !second.hasMore());
                check(second.items().getFirst().title().equals("QQ fixture 20") && requests.bodies.size()==start+1);
                var radio=catalog.load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.PERSONAL_RADIO,0,1),r);
                check(radio.items().size()==2 && radio.hasMore());
                var last=object(requests.bodies.getLast().get("req_0"));
                check(number(object(last.get("param")).get("id"),0)==99 && number(object(requests.bodies.getLast().get("comm")).get("ct"),0)==19);
                check(number(object(requests.bodies.getLast().get("comm")).get("g_tk"),0)==QqMusicQrClient.hash("COOKIE_SECRET",5381));
                cache.clear();catalog.load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.DAILY,0,1),r);
                check(requests.bodies.size()==start+3);
                a.value.retire();fails(()->catalog.load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.DAILY,0,1),r));
            }
            fails(()->requests.catalog(null).load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.DAILY,0,1),r));
            fails(()->requests.catalog(null).load(new Catalog.Query(AccountPlatform.QQMUSIC,Catalog.View.PERSONAL_RADIO,0,1),r));
            var lyric=requests.client(null).lyrics(QqMusicTarget.parse(MID),r);
            check(lyric.contains("[00:01.000]Original") && lyric.contains("[00:01.000]Translation") && !lyric.contains("//"));
        }
        try(var signedIn=new AutoCloseableAccount(account())) {
            var refused=new Fixture();refused.webVkeyEmpty=true;refused.phoneResult=104003;
            fails(()->resolve(refused,signedIn.value,QqMusicClient.Quality.STANDARD));
            check(refused.requests.stream().allMatch(response->response.getURL().getHost().equals("u.y.qq.com")));
        }
        var phoneFallback=new Fixture();phoneFallback.webVkeyEmpty=true;phoneFallback.expirePhoneSessionOnce=true;
        try(var request=new RequestScope(()->true)) {
            var renewable=new AccountCredentials(AccountPlatform.QQMUSIC,"42",List.of(
                    new ScopedCookies.Entry("qqmusic_key","OLD_SECRET","y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600)),
                    new ScopedCookies.Entry("tmeLoginType","2","y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600)),
                    new ScopedCookies.Entry("psrf_qqopenid","OPENID_SECRET","y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600)),
                    new ScopedCookies.Entry("psrf_musickey_createtime",Long.toString(CLOCK.instant().minusSeconds(7200).getEpochSecond()),
                            "y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600))),CLOCK);
            var resolved=phoneFallback.client(renewable).resolve(QqMusicTarget.parse(MID),QqMusicClient.Quality.STANDARD,renewable.accountScope(),request);
            var getSessions=phoneFallback.bodies.stream().filter(body->"GetSession".equals(method(body))).toList();
            var webVkeys=phoneFallback.bodies.stream().filter(body->"UrlGetVkey".equals(method(body)) && ct(body)==24).toList();
            var phoneVkeys=phoneFallback.bodies.stream().filter(body->"UrlGetVkey".equals(method(body)) && ct(body)==11).toList();
            check(getSessions.size()>=3 && webVkeys.size()>=1 && phoneVkeys.size()==1);
            check(getSessions.stream().allMatch(body->{try{var c=object(body.get("comm"));return number(c.get("ct"),0)==11 && ("0".equals(text(c,"qq")) || "42".equals(text(c,"qq")));}catch(IOException invalid){return false;}}));
            check(getSessions.stream().filter(body->{try{var c=object(body.get("comm"));return "42".equals(text(c,"qq"));}catch(IOException invalid){return false;}}).count()>=1);
            check("901".equals(object(phoneVkeys.getFirst().get("comm")).get("uid")));
            check(comm(phoneVkeys.getFirst()).get("OpenUDID").equals(object(object(phoneVkeys.getFirst().get("req_0")).get("param")).get("guid")));
            check(renewable.qqMusicRotation()==1 && resolved.lease().isActive());
            var phoneRequest=phoneFallback.requests.stream().filter(r->r.getURL().getHost().equals("u.y.qq.com")
                    && r.getRequestProperty("User-Agent").equals(PHONE_AGENT)).findFirst().orElseThrow();
            check(phoneRequest.getRequestProperty("Cookie")==null);
            renewable.retire();
        }
        var sharedFallback=new Fixture();sharedFallback.mediaStatuses.put("M500",404);
        try(var request=new RequestScope(()->true)) {
            var renewable=new AccountCredentials(AccountPlatform.QQMUSIC,"42",List.of(
                    new ScopedCookies.Entry("qqmusic_key","OLD_SECRET","y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600)),
                    new ScopedCookies.Entry("tmeLoginType","2","y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600)),
                    new ScopedCookies.Entry("psrf_musickey_createtime",Long.toString(CLOCK.instant().minusSeconds(7200).getEpochSecond()),
                            "y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600))),CLOCK);
            try {sharedFallback.client(renewable).resolve(QqMusicTarget.parse(MID),QqMusicClient.Quality.STANDARD,renewable.accountScope(),request);
                throw new AssertionError("Shared missing media expected");}
            catch(MediaRangeProbe.Rejected rejection){check(rejection.status()==404);}
            check(sharedFallback.requests.stream().filter(r->r.getURL().getPath().contains("M500")).count()==1);
            check(sharedFallback.bodies.stream().anyMatch(body->"UrlGetVkey".equals(method(body)) && ct(body)==11));
            renewable.retire();
        }
        var logical=new OnlinePlaybackController.Target(AccountPlatform.QQMUSIC,MID);
        Path root=Files.createTempDirectory("salt-qq-store-");
        try {
            try(var store=new SavedTrackStore(root)) {store.save(logical,new Catalog.Item(Catalog.Kind.TRACK,MID,"Title","Manual Artist",120000,true));}
            try(var store=new SavedTrackStore(root)) {var saved=store.entries().getFirst();check(saved.target().equals(logical) && saved.artist().equals("Manual Artist"));}
        } finally {
            try(var paths=Files.walk(root)) {for(var p:paths.sorted(Comparator.reverseOrder()).toList())if(p.toAbsolutePath().normalize().startsWith(root.toAbsolutePath().normalize()))Files.deleteIfExists(p);}
        }
        var payload=jsonBytes(Map.of("req_0",Map.of("module","test","method","test","param",Map.of()),"comm",Map.of()));
        var connection=PinnedHttpsConnection.qqMusicPost(GATEWAY,payload);
        check(connection.getRequestMethod().equals("POST") && connection.getRequestProperty("Content-Type").startsWith("application/json"));connection.disconnect();
        fails(()->PinnedHttpsConnection.qqMusicPost(URI.create("https://u.y.qq.com/evil"),payload));
        fails(()->new QqMusicHttp(new Fixture()).exchange(URI.create("https://graph.qq.com/evil"),null,"",new RequestScope(()->true),100));
        System.out.println("PASS: "+checks+" QQ identity/catalog/quality/full-track/lyrics/saved-target/account-isolation checks; synthetic only");
    }
    private static String textUnchecked(Map<String,Object> body) {return body.toString();}
    private static String method(Map<String,Object> body) {
        try {return text(object(body.get("req_0")),"method");} catch(IOException invalid) {return "";}
    }
    private static Map<String,Object> comm(Map<String,Object> body) {
        try {return object(body.get("comm"));} catch(IOException invalid) {return Map.of();}
    }
    private static long ct(Map<String,Object> body) {
        try {return number(object(body.get("comm")).get("ct"),0);} catch(IOException invalid) {return 0;}
    }
    private static final class AutoCloseableAccount implements AutoCloseable {
        final AccountCredentials value;AutoCloseableAccount(AccountCredentials value) {this.value=value;}
        public void close() {value.retire();}
    }
}
