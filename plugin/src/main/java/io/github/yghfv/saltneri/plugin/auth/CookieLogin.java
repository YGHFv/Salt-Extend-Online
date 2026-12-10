package io.github.yghfv.saltneri.plugin.auth;

import io.github.yghfv.saltneri.plugin.net.BoundedJson;
import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.util.*;

/** Explicit pasted Cookie header only; never reads a browser, file or global cookie jar. */
public final class CookieLogin {
    public static final int MAX_LENGTH=8192;
    private static final Set<String> NET_NAMES=Set.of("MUSIC_U","MUSIC_A","__csrf","NMTID","__remember_me",
            "os","osver","appver","deviceId","WNMCID","WEVNSM");
    private CookieLogin() {}
    public static boolean acceptsInput(String input) {
        return input!=null && input.length()<=MAX_LENGTH
                && input.chars().allMatch(c->c>=32 && c<=126 || c=='\r' || c=='\n' || c=='\t');
    }
    /** Fixed messages only: never echo pasted credentials or arbitrary exception text. */
    public static String inputDiagnostic(AccountPlatform platform,Exception error) {
        if(error instanceof AuthFailure safe) {
            String hint=switch(safe.reason()) {
                case COOKIE -> "Cookie 请求头格式无效，请粘贴 name=value; name=value 格式的内容。";
                case CREDENTIAL -> platform==AccountPlatform.NETEASE
                        ? "缺少 MUSIC_U，或登录字段存在冲突，请从网易云已登录页面重新复制完整 Cookie。"
                        : "缺少音乐登录密钥，或登录字段冲突／已过期，请从 QQ 音乐已登录页面重新复制完整 Cookie。";
                case IDENTITY -> "缺少有效的音乐账号 uin，或账号字段冲突，请重新复制完整 Cookie。";
                default -> "Cookie 登录未完成，请重新尝试。";
            };
            return hint+" ["+safe.getMessage()+"]";
        }
        if(error instanceof java.util.concurrent.CancellationException || error instanceof SecurityException)
            return "登录操作已取消或权限不可用，请确认模组已启用后重试。";
        return "无法开始 Cookie 登录，请稍后重试或重新启用模组。";
    }
    public static List<ScopedCookies.Entry> parse(AccountPlatform platform,String input,Clock clock) throws IOException {
        if(platform!=AccountPlatform.NETEASE && platform!=AccountPlatform.QQMUSIC)throw new IllegalArgumentException("Cookie login unavailable");
        var stage=platform==AccountPlatform.NETEASE?AuthFailure.Stage.NET_COOKIE:AuthFailure.Stage.QQ_COOKIE;
        if(!acceptsInput(input))throw AuthFailure.of(stage,AuthFailure.Reason.COOKIE);
        String text=input.strip();
        if(text.regionMatches(true,0,"Cookie:",0,7))text=text.substring(7).strip();
        var values=new LinkedHashMap<String,String>();
        int count=0;
        for(String part:text.split(";",-1)) {
            if(part.isBlank())continue;
            int split=part.indexOf('=');
            if(split<=0 || ++count>64)throw AuthFailure.of(stage,AuthFailure.Reason.COOKIE);
            String name=part.substring(0,split).strip(),value=part.substring(split+1).strip();
            if(!name.matches("[!#$%&'*+.^_`|~a-zA-Z0-9-]{1,128}") || value.length()>4096
                    || value.chars().anyMatch(c->c<32 || c>126))throw AuthFailure.of(stage,AuthFailure.Reason.COOKIE);
            // Browser headers may contain analytics values and duplicate names from different paths.
            // Only selected platform fields enter the private jar; unrelated values are never forwarded.
            boolean selected=platform==AccountPlatform.NETEASE?NET_NAMES.contains(name)
                    :QqMusicWebCookies.NAMES.contains(name) || name.equals("authst") || name.equals("loginType");
            if(!selected)continue;
            if(value.chars().anyMatch(c->c<33 || c==',' || c=='"' || c=='\\'))throw AuthFailure.of(stage,AuthFailure.Reason.COOKIE);
            String previous=values.putIfAbsent(name,value);
            if(previous!=null && !previous.equals(value))throw AuthFailure.of(stage,AuthFailure.Reason.CREDENTIAL);
        }
        if(platform==AccountPlatform.NETEASE) {
            if(values.getOrDefault("MUSIC_U","").isBlank())throw AuthFailure.of(stage,AuthFailure.Reason.CREDENTIAL);
            var jar=new ScopedCookies(platform,clock);
            try {
                for(var entry:values.entrySet()) if(NET_NAMES.contains(entry.getKey()) && !entry.getValue().isEmpty())
                    jar.accept(URI.create("https://music.163.com/"),List.of(entry.getKey()+"="+entry.getValue()+"; Domain=music.163.com; Path=/; Secure; Max-Age=2592000"));
                return jar.snapshot();
            } catch(IOException invalid) {throw AuthFailure.of(stage,AuthFailure.Reason.COOKIE);}
            finally {jar.clear();}
        }
        // MusicOne supports authst and API loginType as well as official web cookie aliases.
        if(!values.containsKey("qqmusic_key") && !values.containsKey("qm_keyst") && !values.containsKey("musickey")
                && !values.getOrDefault("authst","").isEmpty())values.put("qqmusic_key",values.get("authst"));
        String apiType=values.getOrDefault("loginType","");
        if(!apiType.isEmpty()) {
            if(!Set.of("1","2").contains(apiType) || values.containsKey("tmeLoginType") && !apiType.equals(values.get("tmeLoginType")))
                throw AuthFailure.of(stage,AuthFailure.Reason.CREDENTIAL);
            values.put("tmeLoginType",apiType);
        }
        if(!values.containsKey("tmeLoginType") && !values.containsKey("login_type")) {
            String key=List.of("qqmusic_key","qm_keyst","musickey").stream().map(values::get).filter(Objects::nonNull).findFirst().orElse("");
            values.put("tmeLoginType",key.startsWith("W_X")?"1":"2");
        }
        var rows=new ArrayList<Object>();
        for(var entry:values.entrySet()) if(QqMusicWebCookies.NAMES.contains(entry.getKey()) && !entry.getValue().isEmpty())
            rows.add(Map.of("name",entry.getKey(),"value",entry.getValue(),"domain","y.qq.com","path","/","session",true));
        AccountCredentials raw=null;
        try {
            raw=QqMusicWebCookies.decode(BoundedJson.encode(Map.of("cookies",rows)),clock);
            return raw.cookieSnapshot();
        } catch(IOException invalid) {
            throw invalid instanceof AuthFailure safe?safe.atStage(stage):AuthFailure.of(stage,AuthFailure.Reason.COOKIE);
        } finally {if(raw!=null)raw.retire();}
    }
}
