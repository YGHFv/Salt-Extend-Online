package io.github.yghfv.saltneri.plugin.auth;

import io.github.yghfv.saltneri.plugin.net.RequestScope;
import io.github.yghfv.saltneri.plugin.qqmusic.QqMusicHttp;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static io.github.yghfv.saltneri.plugin.qqmusic.QqMusicHttp.*;

/** Full synthetic QR/OAuth confirmation, session fencing and redaction; no network or browser. */
public final class QqMusicQrContractTest {
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-11-09T00:00:00Z"),ZoneOffset.UTC);
    private static int checks;
    private static void check(boolean value) {checks++;if(!value)throw new AssertionError("QQ QR check "+checks);}
    @FunctionalInterface private interface Action {void run() throws Exception;}
    private static void fails(Action action) throws Exception {
        try {action.run();throw new AssertionError("QQ QR rejection expected");}
        catch(IOException | IllegalArgumentException expected) {check(!String.valueOf(expected.getMessage()).contains("SECRET"));}
    }
    private static final class Response extends HttpURLConnection {
        final byte[] body;final List<String> cookies;final String location;boolean disconnected;
        Response(URI uri,int status,byte[] body,List<String> cookies,String location) throws IOException {
            super(uri.toURL());responseCode=status;this.body=body;this.cookies=cookies;this.location=location;
        }
        public void connect() {}
        public int getResponseCode() {return responseCode;}
        public InputStream getInputStream() {return new ByteArrayInputStream(body);}
        public String getHeaderField(String name) {return "Location".equals(name)?location:null;}
        public Map<String,List<String>> getHeaderFields() {return Map.of("Set-Cookie",cookies);}
        public long getContentLengthLong() {return body.length;}
        public void disconnect() {disconnected=true;}
        public boolean usingProxy() {return false;}
        String requestText() {return getRequestProperty("Cookie")==null?"":getRequestProperty("Cookie");}
    }
    private static final class Fixture implements QqMusicHttp.Opener {
        final List<Response> requests=new ArrayList<>();
        String state="66",redirect="https://ssl.ptlogin2.graph.qq.com/check_sig?token=SECRET";
        boolean wrongState,wrongIdentity,wrongType,badImage,omitIdentity,emptyProfile,parentDeletion,escaped;
        int loginCode;
        int verifyCode,verifyStatus=200;
        String profileField="info";
        boolean missingProfile,parentConflict;
        String rawStatus,metadata="";
        public HttpURLConnection open(URI uri,byte[] body) throws IOException {
            byte[] bytes=new byte[0];List<String> cookies=List.of();String location=null;int status=200;
            switch(uri.getPath()) {
                case "/ssl/ptqrshow" -> {
                    bytes=badImage?"HTML".getBytes(StandardCharsets.UTF_8):new byte[]{(byte)137,80,78,71,13,10,26,10,0};
                    cookies=List.of("qrsig=QR_SECRET; Domain=ptlogin2.qq.com; Path=/; Secure; Max-Age=120");
                }
                case "/ssl/ptqrlogin" -> bytes=(rawStatus!=null?rawStatus:"ptuiCB('"+state+"','0','"+
                        (escaped?redirect.replace("&","\\x26"):redirect)+"','0','MESSAGE_SECRET','nick');").getBytes(StandardCharsets.UTF_8);
                case "/check_sig" -> {
                    status=302;location="https://graph.qq.com/oauth2.0/login_jump";
                    cookies=List.of("p_uin=o00042; Domain=graph.qq.com; Path=/; Secure; Max-Age=3600",
                            "p_skey=PSKEY_SECRET; Domain=graph.qq.com; Path=/; Secure; Max-Age=3600");
                    if(uri.getHost().equals("ssl.ptlogin2.qq.com"))cookies=cookies.stream().map(c->c.replace("Domain=graph.qq.com","Domain=qq.com")).toList();
                    if(parentDeletion)cookies=List.of(cookies.getFirst(),cookies.getLast(),"p_skey=; Domain=qq.com; Path=/; Secure; Max-Age=0");
                    if(parentConflict)cookies=List.of("p_skey=PARENT_SECRET; Domain=qq.com; Path=/; Secure; Max-Age=3600",
                            cookies.getFirst(),cookies.getLast(),"pt_oauth_token=OAUTH_SECRET; Domain=graph.qq.com; Path=/; Secure; Max-Age=3600",
                            "unrelated=NOT_FORWARDED; Domain=graph.qq.com; Path=/; Secure; Max-Age=3600");
                }
                case "/oauth2.0/login_jump" -> bytes="ok".getBytes(StandardCharsets.UTF_8);
                case "/oauth2.0/authorize" -> {
                    Map<String,String> form=new HashMap<>();
                    for(String part:new String(body,StandardCharsets.US_ASCII).split("&")) {var pair=part.split("=",2);form.put(pair[0],URLDecoder.decode(pair[1],StandardCharsets.UTF_8));}
                    check(form.get("g_tk").equals(Long.toString(QqMusicQrClient.hash("PSKEY_SECRET",5381))));
                    status=302;location="https://y.qq.com/portal/wx_redirect.html?code="+"A".repeat(32)+"&state="+(wrongState?"FOREIGN":form.get("state"));
                }
                case "/cgi-bin/musicu.fcg" -> {
                    var root=object(io.github.yghfv.saltneri.plugin.net.BoundedJson.parse(body));
                    if(root.containsKey("req")) bytes=("{\"code\":0,\"req\":{\"code\":"+loginCode+",\"data\":{\"musicid\":42,\"musickey\":\"MUSIC_SECRET\",\"loginType\":"+
                            (wrongType?1:2)+",\"encryptUin\":\"ENCRYPTED_SECRET\""+(metadata.isEmpty()?",\"keyExpiresIn\":3600":metadata)+"}}}").getBytes(StandardCharsets.UTF_8);
                    else {
                        var info=new LinkedHashMap<String,Object>();
                        if(!omitIdentity)info.put("uin",wrongIdentity?"43":"42");
                        if(!emptyProfile) {info.put("nick","Verified");info.put("avatarUrl","https://y.qq.com/avatar.png");}
                        status=verifyStatus;
                        bytes=jsonBytes(Map.of("code",0,"req_0",Map.of("code",verifyCode,"data",
                                missingProfile?Map.of():profileField.equals("direct")?info:Map.of(profileField,info))));
                    }
                }
                default -> throw new IOException("Unexpected fixture endpoint");
            }
            var response=new Response(uri,status,bytes,cookies,location);requests.add(response);return response;
        }
        QqMusicQrClient client() {return new QqMusicQrClient(CLOCK,new QqMusicHttp(this));}
    }
    private static final class RenewalFixture implements QqMusicHttp.Opener {
        final List<Response> requests=new ArrayList<>();
        final List<Map<String,Object>> bodies=new ArrayList<>();
        int loginStatus=200,loginCode=0,enrollCode=0;
        int loginCalls,failBefore;
        boolean failEnroll,failLogin;
        public HttpURLConnection open(URI uri,byte[] body) throws IOException {
            var root=object(io.github.yghfv.saltneri.plugin.net.BoundedJson.parse(body));bodies.add(root);
            var req=object(root.get("req_0"));String method=text(req,"method");Object data;int status=200;
            if(failEnroll && method.equals("GetSession")) {status=loginStatus;data=Map.of();}
            else if(method.equals("GetSession")) data=Map.of("session",Map.of("uid","900","sid","SID_SECRET"));
            else if(failLogin || ++loginCalls<=failBefore) {status=loginStatus;data=Map.of("code",loginCode);}
            else {
                var fresh=new LinkedHashMap<String,Object>();
                fresh.put("musicid","42");fresh.put("musickey","NEW_SECRET");fresh.put("keyExpiresIn",86400);
                fresh.put("expired_at",CLOCK.instant().plusSeconds(86400).getEpochSecond());
                fresh.put("refresh_token","REFRESH_SECRET");fresh.put("encrypt_uin","ENCRYPTED_SECRET");
                data=fresh;
            }
            var response=new Response(uri,status,jsonBytes(Map.of("code",0,"req_0",Map.of("code",0,"data",data))),List.of(),null);
            requests.add(response);return response;
        }
        QqMusicSessionRenewer renewer() {return new QqMusicSessionRenewer(CLOCK,new QqMusicHttp(this));}
    }
    private static AccountCredentials renewableAccount(Clock clock) throws IOException {
        return new AccountCredentials(AccountPlatform.QQMUSIC,"42",List.of(
                new ScopedCookies.Entry("qqmusic_key","OLD_SECRET","y.qq.com","/",false,true,clock.instant().plusSeconds(3600)),
                new ScopedCookies.Entry("tmeLoginType","2","y.qq.com","/",false,true,clock.instant().plusSeconds(3600)),
                new ScopedCookies.Entry("psrf_qqopenid","OPENID_SECRET","y.qq.com","/",false,true,clock.instant().plusSeconds(3600)),
                new ScopedCookies.Entry("psrf_access_token_expiresAt",Long.toString(clock.instant().getEpochSecond()+7200),"y.qq.com","/",false,true,clock.instant().plusSeconds(3600))),
                clock,new AccountCredentials.Profile("",null),QqMusicHttp.AGENT,clock.instant().minusSeconds(7200));
    }
    private static Map<String,Object> webCookie(String name,String value,String domain) {
        return Map.of("name",name,"value",value,"domain",domain,"path","/","session",true,"secure",true);
    }
    private static byte[] webCookies(List<Map<String,Object>> rows) {return jsonBytes(Map.of("cookies",rows));}
    private static List<Map<String,Object>> webFixture(String key,String family,String type,String identityName,String identity) {
        var rows=new ArrayList<Map<String,Object>>();
        rows.add(webCookie(key,"MUSIC_SECRET","y.qq.com"));
        rows.add(webCookie(identityName,identity,".qq.com"));
        if(!family.isEmpty())rows.add(webCookie(family,type,"y.qq.com"));
        rows.add(webCookie("p_skey","UNRELATED_SECRET",".qq.com"));
        rows.add(webCookie("tracking","ignored, spaced auxiliary",".y.qq.com"));
        rows.add(webCookie("qqmusic_key","FOREIGN_SECRET","evil.invalid"));
        return rows;
    }
    public static void main(String[] args) throws Exception {
        var f=new Fixture();
        try(var client=f.client();var request=new RequestScope(()->true)) {
            var session=client.create(request);
            check(session.qrContent()==null && client.qrImage(session).length==9);
            byte[] pixels=client.qrImage(session);pixels[0]=0;check(client.qrImage(session)[0]==(byte)137);
            check(client.poll(session,request).state()==QrAuthClient.State.WAITING_SCAN);
            f.state="67";check(client.poll(session,request).state()==QrAuthClient.State.WAITING_CONFIRMATION);
            var foreign=new QrAuthClient.Session(session.key(),null,"",session.expiresAt());
            int before=f.requests.size();check(client.poll(foreign,request).state()==QrAuthClient.State.EXPIRED && f.requests.size()==before);
            f.state="0";var result=client.poll(session,request);
            check(result.state()==QrAuthClient.State.CONFIRMED && result.credentials().userId().equals("42"));
            var account=result.credentials();
            check(account.header(GATEWAY).contains("qqmusic_key=MUSIC_SECRET") && account.header(GATEWAY).contains("tmeLoginType=2"));
            check(account.cookieSnapshot().stream().noneMatch(e->e.name().equals("p_skey") || e.name().equals("qrsig")));
            check(!account.toString().contains("SECRET") && !session.toString().contains("SECRET"));
            check(client.qrImage(session)==null && client.poll(session,request).state()==QrAuthClient.State.EXPIRED);
            check(f.requests.stream().allMatch(r->r.disconnected && !r.getInstanceFollowRedirects()));
            check(f.requests.stream().filter(r->r.getURL().getHost().equals("graph.qq.com") && r.getURL().getPath().equals("/oauth2.0/authorize"))
                    .allMatch(r->r.getRequestProperty("Cookie").contains("p_skey=PSKEY_SECRET")));
            var exchanged=f.requests.stream().filter(r->r.getURL().getHost().equals("u.y.qq.com")).findFirst().orElseThrow();
            check(exchanged.getRequestProperty("Cookie")==null && exchanged.getRequestProperty("User-Agent").equals("QQMusic"));
            account.retire();
        }
        var standardHost=new Fixture();standardHost.state="0";standardHost.redirect="https://ssl.ptlogin2.qq.com/check_sig?token=SECRET";
        try(var verifier=standardHost.client();var request=new RequestScope(()->true)) {
            var challenge=verifier.create(request);var result=verifier.poll(challenge,request);
            check(result.state()==QrAuthClient.State.CONFIRMED);result.credentials().retire();
            var poll=standardHost.requests.get(1).getURL().getQuery();
            check(poll.contains("ptredirect=0") && poll.contains("action=0-0-") && poll.contains("pt_uistyle=40"));
        }
        for(String state:List.of("65","68")) {
            var expired=new Fixture();expired.state=state;
            try(var client=expired.client();var request=new RequestScope(()->true)) {var session=client.create(request);check(client.poll(session,request).state()==QrAuthClient.State.EXPIRED);}
        }
        for(String redirect:List.of("https://evil/check_sig?SECRET","http://ssl.ptlogin2.graph.qq.com/check_sig","https://ssl.ptlogin2.graph.qq.com/check_sig#SECRET")) {
            var bad=new Fixture();bad.state="0";bad.redirect=redirect;
            try(var client=bad.client();var request=new RequestScope(()->true)) {var session=client.create(request);fails(()->client.poll(session,request));check(bad.requests.size()==2);}
        }
        for(int kind=0;kind<3;kind++) {
            var bad=new Fixture();bad.state="0";bad.wrongState=kind==0;bad.wrongIdentity=kind==1;bad.wrongType=kind==2;
            try(var client=bad.client();var request=new RequestScope(()->true)) {var session=client.create(request);fails(()->client.poll(session,request));}
        }
        var bad=new Fixture();bad.badImage=true;
        try(var client=bad.client();var request=new RequestScope(()->true)) {fails(()->client.create(request));}
        var closed=new Fixture();var client=closed.client();
        try(var request=new RequestScope(()->true)) {var session=client.create(request);client.close();check(client.qrImage(session)==null);fails(()->client.poll(session,request));}
        check(QqMusicQrClient.hash("abc",0)==108966);
        for(String metadata:List.of(",\"keyExpiresIn\":\"3600\",\"musickeyCreateTime\":\"0\"",
                ",\"keyExpiresIn\":0",",\"keyExpiresIn\":null",",\"keyExpiresIn\":true",",\"keyExpiresIn\":\"invalid\"")) {
            var modern=new Fixture();modern.state="0";modern.metadata=metadata;modern.omitIdentity=true;
            try(var c=modern.client();var r=new RequestScope(()->true)) {
                var session=c.create(r);var result=c.poll(session,r);
                check(result.credentials().userId().equals("42") && result.credentials().profile().name().equals("Verified"));
                check(result.credentials().profile().avatar()!=null);
                check(modern.requests.stream().noneMatch(response->response.getURL().getHost().equals("c.y.qq.com")));
                result.credentials().retire();
            }
        }
        var empty=new Fixture();empty.state="0";empty.omitIdentity=true;empty.emptyProfile=true;
        try(var c=empty.client();var r=new RequestScope(()->true)) {var s=c.create(r);var result=c.poll(s,r);check(result.credentials().profile().name().equals("QQ 42"));result.credentials().retire();}
        var escaped=new Fixture();escaped.state="0";escaped.escaped=true;escaped.parentDeletion=true;
        escaped.redirect="https://ssl.ptlogin2.graph.qq.com/check_sig?token=SECRET&daid=383";
        try(var c=escaped.client();var r=new RequestScope(()->true)) {
            var s=c.create(r);var result=c.poll(s,r);
            check(escaped.requests.stream().anyMatch(response->response.getURL().getQuery()!=null && response.getURL().getQuery().endsWith("&daid=383")));
            check(result.credentials().isActive());result.credentials().retire();
        }
        for(String invalid:List.of("ptuiCB('66','0','x');","ptuiCB('66','0','','0','x','n',);",
                "ptuiCB('66','0','','0','x','n');evil()","ptuiCB('66','0','','0','\\z','n');")) {
            var malformed=new Fixture();malformed.rawStatus=invalid;
            try(var c=malformed.client();var r=new RequestScope(()->true)) {var s=c.create(r);fails(()->c.poll(s,r));}
        }
        check(QqMusicPtui.parse("ptuiCB('66','0','','0','it\\'s \\\\ \\u4e2d','nick');").get(4).equals("it's \\ \u4e2d"));
        var expiredKey=new Fixture();expiredKey.state="0";expiredKey.metadata=",\"musickeyCreateTime\":1,\"keyExpiresIn\":1";
        try(var c=expiredKey.client();var r=new RequestScope(()->true)) {var s=c.create(r);fails(()->c.poll(s,r));}
        var api=new Fixture();api.state="0";api.loginCode=1000;
        try(var c=api.client();var r=new RequestScope(()->true)) {
            var s=c.create(r);
            try {c.poll(s,r);throw new AssertionError("Missing login code");}
            catch(AuthFailure failure) {check(failure.getMessage().equals("QQ_EXCHANGE/API=1000") && !AuthFailure.diagnostic(failure).contains("SECRET"));}
        }
        var replaced=new Fixture();
        try(var c=replaced.client();var r=new RequestScope(()->true)) {
            var first=c.create(r);replaced.badImage=true;fails(()->c.create(r));
            check(c.qrImage(first)==null && c.poll(first,r).state()==QrAuthClient.State.EXPIRED);
            replaced.badImage=false;var fresh=c.create(r);check(fresh!=first && c.qrImage(fresh)!=null);
        }
        for(boolean invalidImage:List.of(true,false)) {
            try(var request=new RequestScope(()->true);var qrClient=new QqMusicQrClient(CLOCK,new QqMusicHttp((uri,body)->
                new Response(uri,200,invalidImage?new byte[]{1,2,3}:new byte[]{(byte)137,80,78,71,13,10,26,10,0},
                    invalidImage?List.of("qrsig=SYNTHETIC; Domain=ptlogin2.qq.com; Path=/; Secure"):List.of(),null)))) {
                try {qrClient.create(request);throw new AssertionError("Invalid QR accepted");}
                catch(AuthFailure safe) {
                    check(safe.getMessage().equals("QQ_CREATE/"+(invalidImage?"QR_IMAGE":"QR_COOKIE")));
                    check(qrClient.qrImage(null)==null && !AuthFailure.diagnostic(safe).contains("SYNTHETIC"));
                }
            }
        }
        for(String profile:List.of("info","creator","profile","user","direct")) {
            var web=new Fixture();web.omitIdentity=true;web.profileField=profile;
            try(var c=web.client();var r=new RequestScope(()->true)) {
                var account=WindowsQqMusicWebLogin.verifyCookies(webCookies(webFixture("qm_keyst","login_type","1","uin","o00042")),CLOCK,c,r);
                check(account.userId().equals("42") && account.profile().name().equals("Verified"));
                check(account.header(GATEWAY).contains("qqmusic_key=MUSIC_SECRET") && account.header(GATEWAY).contains("tmeLoginType=2"));
                check(account.cookieSnapshot().stream().allMatch(e->e.domain().equals("y.qq.com") && !e.hostOnly()));
                check(!account.header(GATEWAY).contains("UNRELATED") && !account.header(GATEWAY).contains("FOREIGN"));
                check(web.requests.size()==1 && web.requests.getFirst().getRequestProperty("Cookie").contains("uin=42"));
                account.retire();
            }
        }
        for(String family:List.of("tmeLoginType","login_type"))for(String key:List.of("qqmusic_key","qm_keyst","musickey")) {
            var web=new Fixture();web.omitIdentity=true;
            try(var c=web.client();var r=new RequestScope(()->true)) {
                var account=WindowsQqMusicWebLogin.verifyCookies(webCookies(webFixture(key,family,
                        family.equals("login_type")?"2":"1","wxuin","42")),CLOCK,c,r);
                check(account.header(GATEWAY).contains("tmeLoginType=1") && account.header(GATEWAY).contains("wxuin=42"));
                account.retire();
            }
        }
        var scoped=webFixture("qqmusic_key","tmeLoginType","2","uin","o00099");
        scoped.add(webCookie("qqmusic_uin","42","y.qq.com"));
        try(var c=new Fixture().client();var r=new RequestScope(()->true)) {
            var account=WindowsQqMusicWebLogin.verifyCookies(webCookies(scoped),CLOCK,c,r);
            check(account.userId().equals("42"));account.retire();
        }
        for(int mode=0;mode<4;mode++) {
            var rows=webFixture("qqmusic_key","tmeLoginType","2","uin","o00042");
            if(mode==0)rows.remove(2);
            if(mode==1)rows.add(webCookie("login_type","2","y.qq.com"));
            if(mode==2)rows.add(webCookie("qm_keyst","OTHER_SECRET","y.qq.com"));
            if(mode==3)rows.add(webCookie("musickey","OTHER_SECRET","y.qq.com"));
            fails(()->QqMusicWebCookies.decode(webCookies(rows),CLOCK));
        }
        var bounded=webFixture("qm_keyst","tmeLoginType","2","uin","o00042");
        bounded.add(webCookie("psrf_access_token_expiresAt",Long.toString(CLOCK.instant().getEpochSecond()+60),"y.qq.com"));
        var browserAccount=QqMusicWebCookies.decode(webCookies(bounded),CLOCK);
        var browserSnapshot=browserAccount.cookieSnapshot();
        check(browserSnapshot.stream().filter(e->Set.of("psrf_access_token_expiresAt","psrf_qqaccess_token","access_token").contains(e.name()))
                .allMatch(e->e.expiry().equals(CLOCK.instant().plusSeconds(60))));
        check(browserSnapshot.stream().filter(e->!Set.of("psrf_access_token_expiresAt","psrf_qqaccess_token","access_token").contains(e.name()))
                .allMatch(e->e.expiry().equals(CLOCK.instant().plusSeconds(30*86400L))));
        check(browserAccount.header(GATEWAY).contains("musickey=MUSIC_SECRET") && browserAccount.header(GATEWAY).contains("login_type=1"));
        browserAccount.retire();
        var refreshRows=webFixture("qm_keyst","tmeLoginType","2","uin","o00042");
        refreshRows.add(webCookie("psrf_qqrefresh_token","REFRESH_SECRET","y.qq.com"));
        refreshRows.add(webCookie("psrf_access_token_expiresAt",Long.toString(CLOCK.instant().getEpochSecond()+60),"y.qq.com"));
        var refreshAccount=QqMusicWebCookies.decode(webCookies(refreshRows),CLOCK);
        var refreshSnapshot=refreshAccount.cookieSnapshot();
        check(refreshSnapshot.stream().anyMatch(e->e.name().equals("refresh_token") && e.value().equals("REFRESH_SECRET")
                && e.expiry().equals(CLOCK.instant().plusSeconds(30*86400L))));
        check(refreshSnapshot.stream().filter(e->e.name().equals("refresh_token")).allMatch(e->e.expiry().isAfter(CLOCK.instant().plusSeconds(86400))));
        check(!refreshAccount.header(GATEWAY).contains("REFRESH_SECRET"));
        refreshAccount.retire();
        var expiredAccess=webFixture("qqmusic_key","tmeLoginType","2","uin","42");
        expiredAccess.add(webCookie("psrf_qqaccess_token","EXPIRED_SECRET","y.qq.com"));
        expiredAccess.add(webCookie("psrf_access_token_expiresAt",Long.toString(CLOCK.instant().getEpochSecond()-1),"y.qq.com"));
        var usable=QqMusicWebCookies.decode(webCookies(expiredAccess),CLOCK);
        check(usable.isActive() && QqMusicLoginResponse.material(usable).access().isEmpty());
        usable.retire();
        var millisRows=webFixture("qm_keyst","tmeLoginType","2","uin","o00042");
        millisRows.add(webCookie("psrf_access_token_expiresAt",Long.toString((CLOCK.instant().getEpochSecond()+60)*1000),"y.qq.com"));
        var millisAccount=QqMusicWebCookies.decode(webCookies(millisRows),CLOCK);
        check(millisAccount.cookieSnapshot().stream().anyMatch(e->e.name().equals("psrf_access_token_expiresAt")
                && e.expiry().equals(CLOCK.instant().plusSeconds(60))));
        millisAccount.retire();
        for(String unavailable:List.of("0","unavailable")) {
            var rows=webFixture("qm_keyst","tmeLoginType","2","uin","o00042");
            rows.add(webCookie("psrf_access_token_expiresAt",unavailable,"y.qq.com"));
            var account=QqMusicWebCookies.decode(webCookies(rows),CLOCK);
            check(account.isActive());account.retire();
        }
        var direct=new Fixture();direct.profileField="direct";direct.omitIdentity=true;
        try(var c=direct.client();var r=new RequestScope(()->true)) {
            var verified=WindowsQqMusicWebLogin.verifyCookies(webCookies(webFixture("qm_keyst","login_type","1","uin","o00042")),CLOCK,c,r);
            check(verified.profile().name().equals("Verified"));verified.retire();
        }
        var conflict=new Fixture();conflict.state="0";conflict.parentConflict=true;
        try(var c=conflict.client();var r=new RequestScope(()->true)) {
            var s=c.create(r);var result=c.poll(s,r);
            var authorization=conflict.requests.stream().filter(response->response.getURL().getPath().equals("/oauth2.0/authorize")).findFirst().orElseThrow();
            String header=authorization.getRequestProperty("Cookie");
            check(header.contains("p_skey=PSKEY_SECRET") && header.contains("pt_oauth_token=OAUTH_SECRET"));
            check(!header.contains("PARENT_SECRET") && !header.contains("NOT_FORWARDED"));
            result.credentials().retire();
        }
        var contextual=new Fixture();
        var context=webFixture("qm_keyst","login_type","1","uin","o00042");
        String agent=AGENT+" Edg/150.0.0.0";
        try(var c=contextual.client();var r=new RequestScope(()->true)) {
            var account=WindowsQqMusicWebLogin.verifyCookies(jsonBytes(Map.of("cookies",context,"userAgent",agent)),CLOCK,c,r);
            check(account.userAgent().equals(agent) && contextual.requests.getFirst().getRequestProperty("User-Agent").equals(agent));
            account.retire();
        }
        for(String error:List.of("EDGE_MISSING","WEB_CLOSED","WEB_TIMEOUT","FAIL_SECRET")) {
            try {QqMusicWebCookies.decode(jsonBytes(Map.of("error",error)),CLOCK);throw new AssertionError("Helper error ignored");}
            catch(AuthFailure safe) {check(safe.getMessage().startsWith("QQ_WEB/") && !safe.getMessage().contains("SECRET"));}
        }
        for(int mode=0;mode<6;mode++) {
            var rows=webFixture("qqmusic_key","tmeLoginType","2","uin","o00042");
            if(mode==0)rows.set(0,webCookie("qqmusic_key","bad;SECRET","y.qq.com"));
            if(mode==1)rows.remove(0);
            if(mode==2)rows.set(1,webCookie("uin","not-an-id","qq.com"));
            if(mode==3)rows.set(2,webCookie("tmeLoginType","3","y.qq.com"));
            if(mode==4)rows.add(rows.getFirst());
            if(mode==5) {var expired=new HashMap<>(rows.getFirst());expired.put("session",false);expired.put("expires",CLOCK.instant().getEpochSecond()-1);rows.set(0,expired);}
            var web=new Fixture();
            try(var c=web.client();var r=new RequestScope(()->true)) {
                fails(()->WindowsQqMusicWebLogin.verifyCookies(webCookies(rows),CLOCK,c,r));
                check(web.requests.isEmpty());
            }
        }
        for(int mode=0;mode<4;mode++) {
            var web=new Fixture();web.wrongIdentity=mode==0;web.verifyCode=mode==1?1000:0;
            web.verifyStatus=mode==2?403:200;web.missingProfile=mode==3;
            try(var c=web.client();var r=new RequestScope(()->true)) {
                try {WindowsQqMusicWebLogin.verifyCookies(webCookies(webFixture("qqmusic_key","tmeLoginType","2","uin","42")),CLOCK,c,r);
                    throw new AssertionError("Unverified web credential imported");}
                catch(AuthFailure safe) {
                    check(safe.getMessage().equals(switch(mode) {case 0 -> "QQ_VERIFY/IDENTITY";case 1 -> "QQ_VERIFY/API=1000";
                        case 2 -> "QQ_VERIFY/HTTP=403";default -> "QQ_VERIFY/RESPONSE";}));
                    check(!AuthFailure.diagnostic(safe).contains("SECRET"));
                }
            }
        }
        for(String mode:List.of("musicid","str_musicid","loginType","key","mismatch","emptyIdentity","emptyKey")) {
            var raw=new LinkedHashMap<String,Object>();
            raw.put("musicid","42");raw.put("musickey","MUSIC_SECRET");raw.put("loginType",2);
            if(mode.equals("musicid"))raw.put("musicid","bad");
            if(mode.equals("str_musicid"))raw.put("str_musicid","bad");
            if(mode.equals("loginType"))raw.put("loginType",3);
            if(mode.equals("key"))raw.put("musicKey","");
            if(mode.equals("mismatch"))raw.put("musicKey","OTHER_SECRET");
            if(mode.equals("emptyIdentity"))raw.put("musicid","");
            if(mode.equals("emptyKey"))raw.put("musickey","");
            try {QqMusicLoginResponse.sessionValues(raw);throw new AssertionError("Invalid session metadata accepted: "+mode);}
            catch(IOException rejected) {check(!String.valueOf(rejected.getMessage()).contains("SECRET"));}
        }
        var renewalFixture=new RenewalFixture();
        try(var request=new RequestScope(()->true)) {
            var account=renewableAccount(CLOCK);
            String scope=account.accountScope(),revision=account.revision();
            check(renewalFixture.renewer().renew(account,false,request));
            check(account.qqMusicRotation()==1 && account.accountScope().equals(scope) && account.revision().equals(revision));
            check(account.header(GATEWAY).contains("qqmusic_key=NEW_SECRET"));
            var enrollComm=object(renewalFixture.bodies.getFirst().get("comm"));
            var deviceComm=object(renewalFixture.bodies.get(1).get("comm"));
            check(enrollComm.get("OpenUDID").equals(enrollComm.get("udid")) && enrollComm.get("udid").equals(enrollComm.get("OpenUDID2")));
            check(enrollComm.get("OpenUDID").equals(deviceComm.get("OpenUDID")) && enrollComm.get("OpenUDID").equals(deviceComm.get("udid"))
                    && enrollComm.get("OpenUDID").equals(deviceComm.get("OpenUDID2")));
            check(renewalFixture.requests.get(1).getRequestProperty("User-Agent").equals(QqMusicHttp.PHONE_AGENT));
            check(renewalFixture.requests.stream().allMatch(r->r.getRequestProperty("Cookie")==null));
            check(account.cookieSnapshot().stream().anyMatch(entry->entry.name().equals("refresh_token") && entry.value().equals("REFRESH_SECRET")
                    && entry.expiry().isAfter(CLOCK.instant().plusSeconds(80000))));
            check(account.cookieSnapshot().stream().filter(entry->Set.of("psrf_access_token_expiresAt","psrf_qqaccess_token","access_token").contains(entry.name()))
                    .allMatch(entry->entry.expiry().equals(CLOCK.instant().plusSeconds(86400))));
            check(!renewalFixture.renewer().renew(account,false,request));
            account.retire();
        }
        var backoffFixture=new RenewalFixture();backoffFixture.failEnroll=true;backoffFixture.failLogin=true;backoffFixture.loginCode=104604;
        try(var request=new RequestScope(()->true)) {
            var account=renewableAccount(CLOCK);
            fails(()->backoffFixture.renewer().renew(account,false,request));
            int used=backoffFixture.requests.size();
            check(!backoffFixture.renewer().renew(account,false,request) && backoffFixture.requests.size()==used);
            account.retire();
        }
        var debounceFixture=new RenewalFixture();
        try(var request=new RequestScope(()->true)) {
            var fresh=new AccountCredentials(AccountPlatform.QQMUSIC,"42",List.of(
                    new ScopedCookies.Entry("qqmusic_key","FRESH_SECRET","y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600)),
                    new ScopedCookies.Entry("tmeLoginType","2","y.qq.com","/",false,true,CLOCK.instant().plusSeconds(3600))),CLOCK);
            check(!debounceFixture.renewer().renew(fresh,false,request));
            check(debounceFixture.requests.isEmpty());
            fresh.retire();
        }
        var fallbackFixture=new RenewalFixture();fallbackFixture.failBefore=1;fallbackFixture.loginCode=104604;
        try(var request=new RequestScope(()->true)) {
            var account=renewableAccount(CLOCK);
            check(fallbackFixture.renewer().renew(account,false,request));
            check(fallbackFixture.requests.get(1).getRequestProperty("Cookie")==null);
            check(fallbackFixture.requests.get(2).getRequestProperty("Cookie")!=null);
            account.retire();
        }
        var qqFallback=new RenewalFixture();qqFallback.failBefore=2;qqFallback.loginCode=20261;
        try(var request=new RequestScope(()->true)) {
            var account=renewableAccount(CLOCK);
            check(qqFallback.renewer().renew(account,false,request));
            check(qqFallback.bodies.stream().anyMatch(body->textUnchecked(body).contains("QQLogin")));
            account.retire();
        }
        var rejectedRenewal=new RenewalFixture();rejectedRenewal.failEnroll=true;rejectedRenewal.failLogin=true;rejectedRenewal.loginCode=20261;
        try(var request=new RequestScope(()->true)) {
            var account=renewableAccount(CLOCK);
            fails(()->rejectedRenewal.renewer().renew(account,false,request));
            check(!account.isActive());
        }
        var busyRenewal=new RenewalFixture();busyRenewal.failEnroll=true;busyRenewal.failLogin=true;busyRenewal.loginCode=104604;
        try(var request=new RequestScope(()->true)) {
            var account=renewableAccount(CLOCK);
            fails(()->busyRenewal.renewer().renew(account,false,request));
            check(account.isActive() && account.header(GATEWAY).contains("qqmusic_key=OLD_SECRET"));
            account.retire();
        }
        {
            var clock=CLOCK;
            var account=renewableAccount(clock);
            var data=new java.util.LinkedHashMap<String,Object>();
            data.put("musicid","42");data.put("musickey","NEW_SECRET");data.put("key_expires_in","86400");
            data.put("musickey_create_time",clock.instant().getEpochSecond());
            data.put("encrypt_uin","ENCRYPTED_SECRET");
            var entries=QqMusicLoginResponse.renewalEntries(QqMusicLoginResponse.material(account),data,clock);
            check(entries.stream().anyMatch(entry->entry.name().equals("euin") && entry.value().equals("ENCRYPTED_SECRET")));
            check(entries.stream().filter(entry->!Set.of("psrf_access_token_expiresAt","psrf_qqaccess_token","access_token").contains(entry.name()))
                    .allMatch(entry->entry.expiry().isAfter(clock.instant().plusSeconds(80000))));
            check(entries.stream().filter(entry->Set.of("psrf_access_token_expiresAt","psrf_qqaccess_token","access_token").contains(entry.name()))
                    .allMatch(entry->!entry.expiry().isAfter(clock.instant().plusSeconds(7200))));
            account.retire();
        }
        try(var request=new RequestScope(()->true)) {
            var account=renewableAccount(CLOCK);
            String before=account.revision();
            fails(()->new QqMusicSessionRenewer(CLOCK,new QqMusicHttp((uri,body)->{
                var root=object(io.github.yghfv.saltneri.plugin.net.BoundedJson.parse(body));
                String method=text(object(root.get("req_0")),"method");
                return new Response(uri,200,jsonBytes(Map.of("code",0,"req_0",Map.of("code",0,"data",
                        method.equals("GetSession")?Map.of("session",Map.of("uid","900","sid","SID_SECRET")):Map.of("musicid","43","musickey","NEW_SECRET")))),List.of(),null);
            })).renew(account,false,request));
            check(account.isActive() && account.revision().equals(before) && account.header(GATEWAY).contains("qqmusic_key=OLD_SECRET"));
            account.retire();
        }
        var controllerDirectory=java.nio.file.Files.createTempDirectory("salt-qq-renew-controller-");
        var controllerStore=new EncryptedAccountStore(controllerDirectory,AuthLifecycleContractTest.protector(),CLOCK);
        var controllerFixture=new RenewalFixture();
        var controllerClient=new QrAuthClient() {
            public Session create(RequestScope request){return new Session("qr",URI.create("https://passport.bilibili.com/h5-app/passport/login/scan?qrcode_key=qr"),"",CLOCK.instant().plusSeconds(180));}
            public Poll poll(Session session,RequestScope request){return new Poll(State.WAITING_SCAN,null);}
            public AccountCredentials verify(AccountCredentials saved,RequestScope request){return saved;}
            public AccountCredentials verifyCookies(List<ScopedCookies.Entry> entries,Clock clock,RequestScope request)throws IOException{return renewableAccount(clock);}
            public void close(){}
        };
        try(var controller=new AccountLoginController(AccountPlatform.QQMUSIC,()->controllerClient,()->true,controllerStore,()->{},CLOCK,10,
                new QqMusicSessionRenewer(CLOCK,new QqMusicHttp(controllerFixture)))) {
            controller.startCookieLogin("qqmusic_key=OLD_SECRET; tmeLoginType=2; qqmusic_uin=42; psrf_musickey_createtime="
                    +CLOCK.instant().minusSeconds(7200).getEpochSecond(),true);
            long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4);
            while(controller.credentials()==null && System.nanoTime()<until)Thread.sleep(10);
            var seen=controller.credentials();check(seen!=null);
            String scope=seen.accountScope(),revision=seen.revision();
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4);
            while(seen.qqMusicRotation()==0 && System.nanoTime()<deadline)Thread.sleep(10);
            check(seen.qqMusicRotation()==1 && seen.accountScope()!=null);
            check(controller.credentials()==seen && controller.snapshot().phase()==AccountLoginController.Phase.LOGGED_IN);
            boolean persisted=false;
            deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4);
            while(!persisted && System.nanoTime()<deadline) {
                AccountCredentials saved=null;
                try {
                    saved=controllerStore.load(AccountPlatform.QQMUSIC);
                    persisted=saved.header(GATEWAY).contains("qqmusic_key=NEW_SECRET");
                } catch(IOException notSavedYet) { }
                finally { if(saved!=null) saved.retire(); }
                if(!persisted) Thread.sleep(10);
            }
            check(persisted && seen.accountScope().equals(scope) && seen.revision().equals(revision));
        }
        var retryDirectory=java.nio.file.Files.createTempDirectory("salt-qq-renew-retry-");
        var protectCalls=new java.util.concurrent.atomic.AtomicInteger();
        var retryStore=new EncryptedAccountStore(retryDirectory,new EncryptedAccountStore.Protector() {
            final EncryptedAccountStore.Protector delegate=AuthLifecycleContractTest.protector();
            public byte[] protect(byte[] plain) throws IOException {
                if(protectCalls.incrementAndGet()>1) throw new IOException("Fixture persist failure");
                return delegate.protect(plain);
            }
            public byte[] unprotect(byte[] sealed) throws IOException {return delegate.unprotect(sealed);}
        },CLOCK);
        var retryFixture=new RenewalFixture();
        try(var controller=new AccountLoginController(AccountPlatform.QQMUSIC,()->controllerClient,()->true,retryStore,()->{},CLOCK,10,
                new QqMusicSessionRenewer(CLOCK,new QqMusicHttp(retryFixture)))) {
            controller.startCookieLogin("qqmusic_key=OLD_SECRET; tmeLoginType=2; qqmusic_uin=42; psrf_musickey_createtime="
                    +CLOCK.instant().minusSeconds(7200).getEpochSecond(),true);
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4);
            while(controller.credentials()==null && System.nanoTime()<deadline)Thread.sleep(10);
            var seen=controller.credentials();check(seen!=null);
            deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(4);
            while(seen.qqMusicRotation()==0 && System.nanoTime()<deadline)Thread.sleep(10);
            check(seen.qqMusicRotation()==1);
            long retryQuiet=System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(500);
            while(System.nanoTime()<retryQuiet)Thread.sleep(10);
            int calls=protectCalls.get();
            Thread.sleep(250);
            check(protectCalls.get()==calls && calls==2);
        }
        System.out.println("PASS: "+checks+" QQ QR/OAuth confirmation/session/cookie/identity/state/redaction checks; synthetic only");
    }
    private static String textUnchecked(Map<String,Object> value) {return value.toString();}
}
