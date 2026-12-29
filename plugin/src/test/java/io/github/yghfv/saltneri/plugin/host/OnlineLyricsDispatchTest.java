package io.github.yghfv.saltneri.plugin.host;

import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint;
import io.github.yghfv.saltneri.plugin.OnlineLyricsExtension;
import com.xuncorp.voxzen.service.PlaybackLyricsSourcesKt;
import java.util.*;
import kotlin.coroutines.*;

/** Real Salt lyrics dispatch, controlled extension order, real virtual/cover paths; no Steam/audio. */
public final class OnlineLyricsDispatchTest {
    private static int checks;
    private static void check(boolean value,String detail) {checks++;if(!value)throw new AssertionError(detail);}
    public static void main(String[] args)throws Exception {
        try (var cover = PlaybackCoverFile.reserve()) {
            cover.ensureFile();
            var online=new OnlineLyricsExtension();
            var seen=new ArrayList<String>();
            var steam=new PlaybackExtensionPoint(){
                public String onBeforeLoadLyrics(MediaItem item){seen.add(item.getTitle());return null;}
            };
            for(boolean onlineFirst:List.of(true,false)) {
                List<PlaybackExtensionPoint> extensions = onlineFirst ? List.of(online, steam) : List.of(steam, online);
                for(String path:List.of("saltneri://dispatch",cover.path())) {
                    String id="saltneri:dispatch:"+UUID.randomUUID();
                    try(var binding=OnlineLyrics.bind(id,path,()->true,r->"[00:01.00]One\n[00:02.00]Two")) {
                        Object result=load(extensions,id,"Song A",path);
                        check(result.toString().contains("One"),"Online lyrics lost after default tag fallback");
                        result=load(extensions,id,"Song B",path);
                        check(result.toString().contains("Two"),"Second online lyric missing");
                        check(seen.subList(seen.size()-2,seen.size()).equals(List.of("Song A","Song B")),"Steam observer missed a song");
                    }
                    Object retired=load(extensions,id,"Retired",path);
                    check(retired == null,"Retired lyrics survived");
                }
            }
            // Establish that this regression exercises the original early-exit behavior too.
            var legacy=new PlaybackExtensionPoint(){public String onBeforeLoadLyrics(MediaItem item){return "[00:01.00]Legacy";}};
            int before = seen.size();
            Object result = load(List.of(legacy, steam), "saltneri:legacy", "Legacy", cover.path());
            check(result.toString().contains("Legacy"), "Legacy lyrics were ignored");
            check(seen.size()==before,"Fixture did not reproduce original short circuit");
        }
        System.out.println("PASS: "+checks+" real Salt lyrics dispatch, both extension orders, virtual/cover fallback and retirement checks");
    }
    private static Object load(List<PlaybackExtensionPoint> extensions,
                               String id, String title, String path) throws Exception {
        var item = new PlaybackExtensionPoint.MediaItem(title, "Artist", "Album", "", path, id, 0, "", 0, 0L, false, false);
        return PlaybackLyricsSourcesKt.loadLyricsWithExtensions(item, () -> extensions,
                (stage, failure) -> { throw new AssertionError(stage, failure); },
                PlaybackLyricsSourcesKt::decodePlaybackLyrics, () -> null, new Continuation<Object>() {
                    public CoroutineContext getContext() { return EmptyCoroutineContext.INSTANCE; }
                    public void resumeWith(Object result) { throw new AssertionError("Unexpected suspension"); }
                });
    }
}
