package io.github.yghfv.saltneri.plugin.host;

import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint;
import io.github.yghfv.saltneri.plugin.OnlineLyricsExtension;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import javax.tools.ToolProvider;
import kotlin.coroutines.*;
import kotlinx.coroutines.*;

/** Real Salt lyrics dispatch, controlled extension order, real virtual/cover paths; no Steam/audio. */
public final class OnlineLyricsDispatchTest {
    private static int checks;
    private static void check(boolean value,String detail) {checks++;if(!value)throw new AssertionError(detail);}
    public static void main(String[] args)throws Exception {
        ClassLoader host=OnlineLyricsDispatchTest.class.getClassLoader();
        Path tmp=Files.createTempDirectory("salt-lyrics-dispatch-");
        Path source=tmp.resolve("\u0101.java");
        Files.writeString(source,"""
                package androidx.compose.ui;
                import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint;
                import java.util.List;
                public class \u0101 {
                    public static final \u0101 \u037f=new \u0101();
                    public static List<PlaybackExtensionPoint> extensions=List.of();
                    public static List<PlaybackExtensionPoint> \u052c(){return extensions;}
                }
                """);
        check(ToolProvider.getSystemJavaCompiler().run(null,null,null,"--release","25","-encoding","UTF-8","-proc:none",
                "-classpath",System.getProperty("java.class.path"),"-d",tmp.toString(),source.toString())==0,"Registry fixture compile");
        String coroutine="com.xuncorp.voxzen.service.PlaybackService$loadLyrics$2";
        byte[] original;
        try(var input=host.getResourceAsStream(coroutine.replace('.','/')+".class")){original=input.readAllBytes();}
        try(var isolated=new URLClassLoader(new URL[]{tmp.toUri().toURL()},host){
            @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException {
                synchronized(getClassLoadingLock(name)) {
                    if(name.equals("androidx.compose.ui.\u0101") || name.equals(coroutine)) {
                        Class<?> found=findLoadedClass(name);
                        if(found==null)found=name.equals(coroutine)?defineClass(name,original,0,original.length):findClass(name);
                        if(resolve)resolveClass(found);return found;
                    }
                    return super.loadClass(name,resolve);
                }
            }
        };var cover=PlaybackCoverFile.reserve()) {
            cover.ensureFile();
            var online=new OnlineLyricsExtension();
            var seen=new ArrayList<String>();
            var steam=new PlaybackExtensionPoint(){
                public String onBeforeLoadLyrics(MediaItem item){seen.add(item.getTitle());return null;}
            };
            var registry=isolated.loadClass("androidx.compose.ui.\u0101").getField("extensions");
            for(boolean onlineFirst:List.of(true,false)) {
                registry.set(null,onlineFirst?List.of(online,steam):List.of(steam,online));
                for(String path:List.of("saltneri://dispatch",cover.path())) {
                    String id="saltneri:dispatch:"+UUID.randomUUID();
                    try(var binding=OnlineLyrics.bind(id,path,()->true,r->"[00:01.00]One\n[00:02.00]Two")) {
                        Object result=load(isolated,coroutine,id,"Song A",path);
                        check(result.toString().contains("One"),"Online lyrics lost after default tag fallback");
                        result=load(isolated,coroutine,id,"Song B",path);
                        check(result.toString().contains("Two"),"Second online lyric missing");
                        check(seen.subList(seen.size()-2,seen.size()).equals(List.of("Song A","Song B")),"Steam observer missed a song");
                    }
                    Object retired=load(isolated,coroutine,id,"Retired",path);
                    check(!retired.toString().contains("One"),"Retired lyrics survived");
                }
            }
            // Establish that this regression exercises the original early-exit behavior too.
            var legacy=new PlaybackExtensionPoint(){public String onBeforeLoadLyrics(MediaItem item){return "[00:01.00]Legacy";}};
            registry.set(null,List.of(legacy,steam));int before=seen.size();
            load(isolated,coroutine,"saltneri:legacy","Legacy",cover.path());
            check(seen.size()==before,"Fixture did not reproduce original short circuit");
        }
        System.out.println("PASS: "+checks+" real Salt lyrics dispatch, both extension orders, virtual/cover fallback and retirement checks");
    }
    private static Object load(ClassLoader loader,String coroutine,String id,String title,String path)throws Exception {
        var profile=Salt1193Probe.inspect(OnlineLyricsDispatchTest.class.getClassLoader(),"1.20.0","Steam");
        Object item=profile.mediaFactory().create(id,title,"Artist","Album","Artist",path);
        Class<?> type=loader.loadClass(coroutine);
        var constructor=type.getDeclaredConstructor(item.getClass(),Continuation.class);constructor.setAccessible(true);
        var invoke=type.getDeclaredMethod("invoke",CoroutineScope.class,Continuation.class);invoke.setAccessible(true);
        return invoke.invoke(constructor.newInstance(item,null),CoroutineScopeKt.CoroutineScope(EmptyCoroutineContext.INSTANCE),new Continuation<Object>() {
            public CoroutineContext getContext(){return EmptyCoroutineContext.INSTANCE;}
            public void resumeWith(Object result){throw new AssertionError("Unexpected suspension");}
        });
    }
}
