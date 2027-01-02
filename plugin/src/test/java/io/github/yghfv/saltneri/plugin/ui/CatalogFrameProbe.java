package io.github.yghfv.saltneri.plugin.ui;

import androidx.compose.runtime.Composer;
import androidx.compose.ui.ImageComposeScene;
import androidx.compose.ui.semantics.SemanticsActions;
import androidx.compose.ui.semantics.SemanticsNode;
import androidx.compose.ui.semantics.SemanticsProperties;
import androidx.compose.ui.unit.DensityKt;
import androidx.compose.ui.unit.LayoutDirection;
import io.github.yghfv.saltneri.plugin.auth.*;
import io.github.yghfv.saltneri.plugin.library.*;
import kotlin.Unit;
import kotlin.jvm.functions.Function3;
import kotlinx.coroutines.Dispatchers;
import java.time.*;
import java.util.*;
import javax.swing.SwingUtilities;

/** Real offscreen Salt page, synthetic metadata, no remote images, login or playback. */
public final class CatalogFrameProbe {
    private static final com.sun.management.ThreadMXBean BEAN =
            (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();

    private static void draw(ImageComposeScene scene) {
        try (var frame = scene.render(System.nanoTime())) {
            if (frame.getWidth() != 740) throw new AssertionError();
        }
    }

    private static void report(String name, long[] nanos, long[] bytes) {
        Arrays.sort(nanos);
        Arrays.sort(bytes);
        int count = nanos.length;
        System.out.printf(Locale.ROOT, "%s n=%d p50=%.3f p95=%.3f p99=%.3f max=%.3f ms bytes=%d%n",
                name, count, nanos[count / 2] / 1e6, nanos[(int)Math.ceil(count * .95) - 1] / 1e6,
                nanos[(int)Math.ceil(count * .99) - 1] / 1e6, nanos[count - 1] / 1e6, bytes[count / 2]);
    }

    private static void frames(ImageComposeScene scene, String name, java.util.function.IntConsumer change) {
        long[] nanos = new long[180], bytes = new long[180];
        for (int i = 0; i < 240; i++) {
            long before = BEAN.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            change.accept(i);
            draw(scene);
            if (i >= 60) {
                nanos[i - 60] = System.nanoTime() - start;
                bytes[i - 60] = BEAN.getCurrentThreadAllocatedBytes() - before;
            }
        }
        report(name, nanos, bytes);
    }

    private static void search(ImageComposeScene scene) throws Exception {
        HeaderSearchRenderTest.click(scene, "搜索合集");
        long[] nanos = new long[30], bytes = new long[30];
        for (int i = 0; i < nanos.length; i++) {
            String title = "歌曲 Song " + (9000 + i);
            var set = SemanticsActions.INSTANCE.getSetText();
            HeaderSearchRenderTest.find(scene, null, set).getConfig().get(set).getAction()
                    .invoke(new androidx.compose.ui.text.AnnotatedString(title, List.of(), List.of()));
            draw(scene);
            var ime = SemanticsActions.INSTANCE.getOnImeAction();
            var submit = HeaderSearchRenderTest.find(scene, null, ime).getConfig().get(ime).getAction();
            // Vary the submission phase relative to the background status poll.
            Thread.sleep(i * 37 % 100);
            if (hasTitle(scene.getSemanticsOwners().iterator().next().getRootSemanticsNode(), title))
                throw new AssertionError("Result already visible before submit");
            long before = BEAN.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            submit.invoke();
            while (true) {
                draw(scene);
                if (hasTitle(scene.getSemanticsOwners().iterator().next().getRootSemanticsNode(), title)) break;
                if (System.nanoTime() - start > 3_000_000_000L) throw new AssertionError("Missing result " + title);
                Thread.sleep(8);
            }
            nanos[i] = System.nanoTime() - start;
            bytes[i] = BEAN.getCurrentThreadAllocatedBytes() - before;
        }
        report("search-visible", nanos, bytes);
    }

    private static boolean hasTitle(SemanticsNode node, String title) {
        var key = SemanticsProperties.INSTANCE.getText();
        if (node.getConfig().contains(key) && node.getConfig().get(key).stream()
                .anyMatch(value -> value.getText().equals(title))) return true;
        for (var child : node.getChildren()) if (hasTitle(child, title)) return true;
        return false;
    }

    private static void ready(LibraryController library) throws Exception {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (true) {
            var state = library.snapshot();
            if (state.get("loaded").equals(true) && state.get("loadingAll").equals(false)) return;
            if (System.nanoTime() > deadline) throw new AssertionError("Fixture load failed");
            Thread.sleep(1);
        }
    }

    private static void append(ImageComposeScene scene, PageMemory memory, LibraryController library) throws Exception {
        library.filter("");
        HeaderSearchRenderTest.render(scene);
        var list = memory.getList();
        long[] nanos = new long[30], bytes = new long[30];
        for (int i = 0; i < nanos.length; i++) {
            Thread.sleep(i * 37 % 100);
            int count = list.getLayoutInfo().getTotalItemsCount();
            // Single column, with a heading and a load-more button.
            if (count != (i + 1) * CatalogPaging.CHUNK + 2) throw new AssertionError("Unexpected row count " + count);
            var key = SemanticsActions.INSTANCE.getScrollToIndex();
            var scroll = HeaderSearchRenderTest.find(scene, null, key).getConfig().get(key).getAction();
            long before = BEAN.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            if (!Boolean.TRUE.equals(scroll.invoke(count - 1))) throw new AssertionError("Scroll rejected");
            while (true) {
                draw(scene);
                if (list.getLayoutInfo().getTotalItemsCount() == count + CatalogPaging.CHUNK) break;
                if (System.nanoTime() - start > 3_000_000_000L)
                    throw new AssertionError("Missing append after " + count + ", first " + list.getFirstVisibleItemIndex()
                            + ", total " + list.getLayoutInfo().getTotalItemsCount() + ", loaded "
                            + ((List<?>)library.snapshot().get("items")).size());
                Thread.sleep(8);
            }
            nanos[i] = System.nanoTime() - start;
            bytes[i] = BEAN.getCurrentThreadAllocatedBytes() - before;
        }
        report("scroll-to-append", nanos, bytes);
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        var platform = AccountPlatform.NETEASE;
        try (var player = new OnlinePlaybackController(p -> null, () -> true, () -> true,
                     (a,v) -> {throw new AssertionError("No playback");});
             var library = new LibraryController(p -> null, () -> true, t -> {}, () -> {}, Clock.systemUTC(),
                     a -> (q,k,s,r) -> {
                         if (q.view() == Catalog.View.MINE) {
                             var folder = new Catalog.Item(Catalog.Kind.FOLDER,"1","List","Artist",10000,true);
                             return new Catalog.Page("Lists",List.of(folder),false,Instant.MAX,1,1);
                         }
                         var items = new ArrayList<Catalog.Item>();
                         for (int id = (q.page()-1)*20+1; id <= q.page()*20; id++)
                             items.add(new Catalog.Item(Catalog.Kind.TRACK,""+id,"歌曲 Song "+id,"歌手 Artist "+id,125000,true));
                         return new Catalog.Page("List",items,q.page()<500,Instant.MAX,500,10000);
                     })) {
            library.pageLimit(0);
            library.browse(platform,Catalog.View.MINE);
            ready(library);
            var folders = (List<?>)library.snapshot().get("items");
            library.choose((String)((Map<?,?>)folders.getFirst()).get("token"));
            ready(library);
            library.sort(Catalog.Sort.TITLE);
            ready(library);
            while (library.snapshot().get("more").equals(true))
                library.loadMore(platform,(String)library.snapshot().get("loadToken"));
            var desk = new NativeDesk(library,player,p -> new AccountLoginController.Snapshot(
                    AccountLoginController.Phase.LOGGED_IN,"",null,"42"),(p,a) -> {},() -> true);
            desk.layout(platform,"SINGLE");
            ClassLoader host = CatalogFrameProbe.class.getClassLoader();
            try(var ui=new SaltNativeUi(host,new NativePageRenderTest.Hooks(),desk,()->true,
                    new CoverLoader(uri->{throw new AssertionError("No image HTTP");}))) {
                var singleton=Class.forName(SaltPageContentBinding.SINGLETON);
                var cached=(Function3<Object,Composer,Integer,Object>)singleton.getMethod(SaltPageContentBinding.GETTER).invoke(singleton.getField("INSTANCE").get(null));
                var style=Class.forName("androidx.compose.ui.\u04d7").getMethod("\u037f",Composer.class);
                Object route=Class.forName(SaltNativeUi.MOD_ROUTE).getConstructor(String.class).newInstance(SaltNativeUi.PLUGIN_ID+"/native/"+platform.name());
                SwingUtilities.invokeAndWait(()->{
                    var scene=new ImageComposeScene(740,820,DensityKt.Density(1f,1f),LayoutDirection.Ltr,Dispatchers.getUnconfined(),(c,f)->{
                        Host120Composition.render(c,(composer,flags)->{
                            try {
                                if(ui.sidebarStyle()==null)ui.publishSidebarStyle(style.invoke(null,composer));
                                cached.invoke(route,composer,flags);
                                return Unit.INSTANCE;
                            } catch(Exception error){throw new AssertionError(error);}
                        });
                        return Unit.INSTANCE;
                    });
                    try {
                        HeaderSearchRenderTest.render(scene);
                        var memory = (PageMemory)ui.pageMemory(platform, () -> { throw new AssertionError(); });
                        var list = memory.getList();
                        frames(scene,"idle",i -> {});
                        for (var layout : ListLayout.values()) {
                            memory.setLayout(layout);
                            draw(scene);
                            frames(scene,layout.name(),i -> list.requestScrollToItem(i + 1,0));
                            if (list.getFirstVisibleItemIndex()!=240) throw new AssertionError("Scroll failed");
                        }
                        list.requestScrollToItem(0,0);
                        draw(scene);
                        var layouts = ListLayout.values();
                        frames(scene,"switch",i -> memory.setLayout(layouts[i % layouts.length]));
                        memory.setLayout(ListLayout.SINGLE);
                        draw(scene);
                        search(scene);
                        append(scene, memory, library);
                    } catch (Exception e) { throw new AssertionError(e); }
                    finally { scene.close(); }
                });
            }
        }
    }
}
