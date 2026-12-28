package io.github.yghfv.saltneri.plugin.auth;

/* Optional metadata/profile handling follows mygo-qyin (AGPL-3.0).
 * Credential identity/family/status remain mandatory and never reach diagnostics. */

import io.github.yghfv.saltneri.plugin.qqmusic.QqMusicHttp;
import java.io.IOException;
import java.time.*;
import java.util.*;
import static io.github.yghfv.saltneri.plugin.qqmusic.QqMusicHttp.*;

public final class QqMusicLoginResponse {
    private static final long DEFAULT_SESSION_SECONDS=2L*86400L;
    private static final long MAX_SESSION_SECONDS=30L*86400L;
    private QqMusicLoginResponse() { }
    public static AccountCredentials decode(QqMusicHttp.Response response,Clock clock) throws IOException {
        var root=response.json();
        var envelope=object(root.get("req"));
        long global=number(root.get("code"),-1),business=number(envelope.get("code"),-1);
        if(global!=0 || business!=0)throw AuthFailure.code(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.API,global!=0?global:business);
        var data=object(envelope.get("data"));
        String id=strictIdentity(data,"str_musicid","musicid","uin");
        if(id.isEmpty())throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.IDENTITY);
        if(loginType(data)!=2)throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        String key=strictSecret(data,"musickey","musicKey");
        if(key.isEmpty())throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        long duration=seconds(firstNumber(data,"keyExpiresIn","key_expires_in"));
        long created=seconds(firstNumber(data,"musickeyCreateTime","musickey_create_time"));
        Instant expiry=sessionExpiry(clock.instant(),created,duration);
        var values=new LinkedHashMap<>(Map.of("uin",id,"qqmusic_uin",id,"qqmusic_key",key,"qm_keyst",key,
                "musickey",key,"login_type","1","tmeLoginType","2"));
        String euin=secret(data.get("encryptUin"));if(euin.isEmpty())euin=secret(data.get("encrypt_uin"));if(!euin.isEmpty())values.put("euin",euin);
        mergeSession(values::put,data);
        long nowSeconds=clock.instant().getEpochSecond();
        values.put("psrf_musickey_createtime",Long.toString(created>0?created:nowSeconds));
        var entries=entries(values,expiry);
        return new AccountCredentials(AccountPlatform.QQMUSIC,id,entries,clock,
                AccountCredentials.Profile.from(AccountPlatform.QQMUSIC,text(data,"nick","nickname"),text(data,"logo","headurl","avatarUrl")));
    }
    private static void mergeSession(java.util.function.BiConsumer<String,String> values,Map<String,Object> data) throws IOException {
        var fields=new LinkedHashMap<String,String>();
        put(fields,"openid",firstSecret(data,"openid","psrf_qqopenid","wxopenid"));
        put(fields,"unionid",firstSecret(data,"unionid","psrf_qqunionid","wxunionid"));
        put(fields,"access_token",firstSecret(data,"access_token","psrf_qqaccess_token"));
        put(fields,"refresh_token",firstSecret(data,"refresh_token","psrf_qqrefresh_token","wxrefresh_token","refreshtoken"));
        put(fields,"refresh_key",firstSecret(data,"refresh_key"));
        long expired=firstNumber(data,"expired_at","expiredAt","psrf_access_token_expiresAt");
        if(expired>0)fields.put("psrf_access_token_expiresAt",Long.toString(seconds(expired)));
        fields.forEach(values);
    }
    private static String firstSecret(Map<String,Object> data,String... names) throws IOException {
        for(String name:names) {
            String value=secret(data.get(name));
            if(!value.isEmpty())return value;
        }
        return "";
    }
    static Map<String,String> sessionValues(Map<String,Object> raw) throws IOException {
        var values=new LinkedHashMap<String,String>();
        String key=strictSecret(raw,"musickey","musicKey","authst","qqmusic_key","qm_keyst");
        put(values,"musickey",key);
        put(values,"musicid",strictIdentity(raw,"str_musicid","musicid","uin","qqmusic_uin"));
        long type=loginType(raw);
        if(type==1 || type==2)values.put("tmeLoginType",Long.toString(type));
        else if(raw.containsKey("loginType") || raw.containsKey("login_type") || raw.containsKey("tmeLoginType"))
            throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        String euin=firstSecret(raw,"encryptUin","encrypt_uin");
        if(!euin.isEmpty())values.put("euin",euin);
        mergeSession(values::putIfAbsent,raw);
        return values;
    }
    private static String strictSecret(Map<String,Object> data,String... names) throws IOException {
        String selected="";
        for(String name:names) {
            if(!data.containsKey(name))continue;
            String value=secret(data.get(name));
            if(value.isEmpty())throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
            if(!selected.isEmpty() && !selected.equals(value))
                throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
            selected=value;
        }
        return selected;
    }
    private static String strictIdentity(Map<String,Object> data,String... names) throws IOException {
        String selected="";
        for(String name:names) {
            if(!data.containsKey(name))continue;
            String value=identity(data.get(name));
            if(value.isEmpty())throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.IDENTITY);
            if(!selected.isEmpty() && !selected.equals(value))
                throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.IDENTITY);
            selected=value;
        }
        return selected;
    }
    static Material material(AccountCredentials account) throws IOException {
        if(account==null || account.platform()!=AccountPlatform.QQMUSIC || !account.isActive())
            throw new IOException("QQ renewal account unavailable");
        var entries=account.cookieSnapshot();var values=new LinkedHashMap<String,String>();
        for(var entry:entries)values.putIfAbsent(entry.name(),entry.value());
        String key=first(values,"qqmusic_key","qm_keyst","musickey");
        if(key.isEmpty())key=first(values,"authst");
        if(key.isEmpty() || !secret(key).equals(key))throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        for(String alias:List.of("qqmusic_key","qm_keyst","musickey","authst")) {
            String other=values.getOrDefault(alias,"");
            if(!other.isEmpty() && !other.equals(key))
                throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        }
        String type=first(values,"tmeLoginType");
        if(type.isEmpty())type=webToApi(values.getOrDefault("login_type",""));
        if(!Set.of("1","2").contains(type))
            throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        String openid=type.equals("1")?first(values,"wxopenid","psrf_qqopenid","openid")
                :first(values,"psrf_qqopenid","openid","wxopenid");
        String unionid=type.equals("1")?first(values,"wxunionid","psrf_qqunionid","unionid")
                :first(values,"psrf_qqunionid","unionid","wxunionid");
        long accessUntil=0;
        for(String field:List.of("psrf_access_token_expiresAt","expired_at")) {
            accessUntil=optionalNumber(values.get(field));
            if(accessUntil>0)break;
        }
        return new Material(account.userId(),key,type,values.getOrDefault("euin",""),openid,unionid,
                first(values,"psrf_qqaccess_token","access_token"),
                type.equals("1")?first(values,"wxrefresh_token","psrf_qqrefresh_token","refresh_token","refreshtoken")
                        :first(values,"psrf_qqrefresh_token","wxrefresh_token","refresh_token","refreshtoken"),
                values.getOrDefault("refresh_key",""),seconds(accessUntil),account.userAgent());
    }
    static List<ScopedCookies.Entry> renewalEntries(Material old,Map<String,Object> data,Clock clock) throws IOException {
        if(data == null) throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        var fresh=sessionValues(data);
        if(!old.userId().equals(fresh.getOrDefault("musicid",old.userId())))
            throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.IDENTITY);
        if(!old.type().equals(fresh.getOrDefault("tmeLoginType",old.type())))
            throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        String key=fresh.get("musickey");
        if(key==null)throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        long duration=seconds(firstNumber(data,"keyExpiresIn","key_expires_in"));
        long created=seconds(firstNumber(data,"musickeyCreateTime","musickey_create_time"));
        Instant now=clock.instant(),until=sessionExpiry(now,created,duration);
        var values=new LinkedHashMap<String,String>();
        values.put("qqmusic_key",key);values.put("qm_keyst",key);values.put("musickey",key);
        values.put("qqmusic_uin",old.userId());values.put("uin",old.userId());
        values.put("tmeLoginType",old.type());values.put("login_type",old.type().equals("1")?"2":"1");
        if(old.type().equals("1"))values.put("wxuin",old.userId());
        put(values,"euin",fresh.getOrDefault("euin",old.euin()));
        put(values,"openid",fresh.getOrDefault("openid",old.openid()));
        put(values,"unionid",fresh.getOrDefault("unionid",old.unionid()));
        put(values,"access_token",fresh.getOrDefault("access_token",old.access()));
        put(values,"refresh_token",fresh.getOrDefault("refresh_token",old.refresh()));
        put(values,"refresh_key",fresh.getOrDefault("refresh_key",old.refreshKey()));
        if(old.accessUntil()>0)values.put("psrf_access_token_expiresAt",Long.toString(old.accessUntil()));
        put(values,"psrf_access_token_expiresAt",fresh.get("psrf_access_token_expiresAt"));
        values.put("psrf_musickey_createtime",Long.toString(now.getEpochSecond()));
        return entries(values,until);
    }
    private static List<ScopedCookies.Entry> entries(Map<String,String> values,Instant expiry) {
        Instant accessExpiry=tokenExpiry(values,expiry);
        return values.entrySet().stream().map(entry->new ScopedCookies.Entry(entry.getKey(),entry.getValue(),
                "y.qq.com","/",false,true,isAccessTokenEntry(entry.getKey()) && accessExpiry!=null ? accessExpiry : expiry)).toList();
    }
    record Material(String userId,String key,String type,String euin,String openid,String unionid,String access,
                    String refresh,String refreshKey,long accessUntil,String userAgent) {
        @Override public String toString() {return "QQMusicMaterial[redacted]";}
    }
    private static String first(Map<String,String> values,String... names) {
        for(String name:names)if(values.getOrDefault(name,"").matches("[\\x21-\\x7e]{1,4096}"))return values.get(name);
        return "";
    }
    private static void put(Map<String,String> values,String name,String value) {
        if(value!=null && !value.isEmpty())values.put(name,value);
    }
    private static boolean isAccessTokenEntry(String name) {
        return Set.of("psrf_access_token_expiresAt","psrf_qqaccess_token","access_token").contains(name);
    }
    private static Instant tokenExpiry(Map<String,String> values,Instant sessionUntil) {
        String raw=values.get("psrf_access_token_expiresAt");
        if(raw==null || raw.isEmpty())return null;
        try {
            long epoch=Long.parseLong(raw);
            if(epoch<=0)return null;
            Instant until=Instant.ofEpochSecond(seconds(epoch));
            return until.isBefore(sessionUntil)?until:sessionUntil;
        } catch(NumberFormatException | DateTimeException ignored) {return null;}
    }
    private static String webToApi(String type) {return switch(type) {case "1"->"2";case "2"->"1";default->"";};}
    private static long seconds(long value) {return value>1_000_000_000_000L?value/1000:value;}
    private static Instant sessionExpiry(Instant now,long created,long duration) throws IOException {
        if(duration<=0)return now.plusSeconds(DEFAULT_SESSION_SECONDS);
        Instant start=now;
        if(created>0)try {
            Instant made=Instant.ofEpochSecond(created);
            if(!made.isAfter(now))start=made;
        } catch(DateTimeException invalid) { }
        Instant until;
        try {
            Instant serverExpiry=start.plusSeconds(duration);
            Instant limit=now.plusSeconds(MAX_SESSION_SECONDS);
            until=serverExpiry.isBefore(limit)?serverExpiry:limit;
        }
        catch(DateTimeException | ArithmeticException invalid) {throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);}
        if(!until.isAfter(now))throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        return until;
    }
    private static long loginType(Map<String,Object> data) throws IOException {
        Long selected=null;
        for(String name:List.of("loginType","login_type","tmeLoginType")) {
            if(!data.containsKey(name))continue;
            long value;
            try {value=number(data.get(name),-1);}
            catch(IOException invalid) {throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);}
            if(selected!=null && selected!=value)
                throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
            selected=value;
        }
        return selected==null?-1:selected;
    }
    private static long firstNumber(Map<String,Object> data,String... names) {
        for(String name:names) {
            long value=optionalNumber(data.get(name));
            if(value>0)return value;
        }
        return 0;
    }
    static String identity(Object value) throws IOException {
        String id=value instanceof String text?text.strip():value instanceof Number?Long.toString(number(value,0)):"";
        if(!id.matches("[1-9][0-9]{0,18}"))return "";
        try {Long.parseLong(id);return id;} catch(NumberFormatException bad) {return "";}
    }
    private static long optionalNumber(Object value) {
        try {return Math.max(0,number(value,0));} catch(IOException invalid) {return 0;}
    }
    private static String secret(Object value) throws IOException {
        if(value==null)return "";
        if(!(value instanceof String text) || text.length()>4096 || !text.matches("[\\x21-\\x7e]*")
                || text.matches(".*[;,\"\\\\].*"))throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE,AuthFailure.Reason.CREDENTIAL);
        return text;
    }
}
