package io.github.yghfv.saltneri.plugin.ui;

import androidx.compose.runtime.*;
import androidx.compose.ui.ImageComposeScene;
import androidx.compose.ui.unit.*;
import androidx.compose.ui.Modifier;
import androidx.compose.ui.Alignment;
import androidx.compose.foundation.layout.*;
import com.xuncorp.spw.workshop.api.hook.*;
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import io.github.yghfv.saltneri.plugin.host.*;
import io.github.yghfv.saltneri.plugin.library.*;
import java.lang.management.ManagementFactory;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;
import javax.management.ObjectName;
import javax.management.StandardMBean;
import kotlin.Unit;
import kotlin.jvm.functions.*;
import kotlinx.coroutines.Dispatchers;

/** Real native caption rendering, exact hook-site resolution and owned-track switching. */
public final class PlaybackVideoRenderTest {
    private static final int COVER_X=290, COVER_Y=385;
    private static int checks;
    private static final androidx.lifecycle.ViewModelStore modelStore=new androidx.lifecycle.ViewModelStore();
    private static void check(boolean condition){checks++;if(!condition)throw new AssertionError("Playback video check "+checks);}
    private static void await(java.util.function.BooleanSupplier ready) throws Exception {
        long end=System.nanoTime()+10_000_000_000L;
        while(!ready.getAsBoolean() && System.nanoTime()<end){SwingUtilities.invokeAndWait(()->{});Thread.sleep(20);}
        check(ready.getAsBoolean());
    }
    private static int transportPixels(java.awt.Robot robot,java.awt.Window window) {
        var origin=window.getLocationOnScreen();
        var pixels=robot.createScreenCapture(new java.awt.Rectangle(origin.x+100,origin.y+window.getHeight()-145,
                window.getWidth()-200,95));
        int visible=0;
        for(int y=0;y<pixels.getHeight();y++)for(int x=0;x<pixels.getWidth();x++) {
            int rgb=pixels.getRGB(x,y);
            if(((rgb>>16)&255)>170 && ((rgb>>8)&255)>170 && (rgb&255)>170)visible++;
        }
        return visible;
    }
    private static int transportResidue(java.awt.Robot robot,java.awt.Window window) {
        var origin=window.getLocationOnScreen();
        var pixels=robot.createScreenCapture(new java.awt.Rectangle(origin.x,origin.y+window.getHeight()-145,
                window.getWidth(),140));
        int residue=0;
        // Check every color in the capsule center against the solid video/letterbox row.
        // Its outer corners retain the host sheet's clip mask even without the backdrop.
        for(int y=0;y<pixels.getHeight();y++)for(int x=pixels.getWidth()/4;x<pixels.getWidth()*3/4;x++) {
            int rgb=pixels.getRGB(x,y),reference=pixels.getRGB(30,y);
            if(Math.abs(((rgb>>16)&255)-((reference>>16)&255))>5 ||
                    Math.abs(((rgb>>8)&255)-((reference>>8)&255))>5 || Math.abs((rgb&255)-(reference&255))>5)residue++;
        }
        return residue;
    }
    private static Object whileSessionLocked(SaltVideoBindings video,java.util.concurrent.Callable<?> action) throws Exception {
        var result=new java.util.concurrent.CompletableFuture<Object>();
        var thread=new Thread(()->{
            try{result.complete(action.call());}catch(Throwable error){result.completeExceptionally(error);}
        },"video-native-callback-regression");thread.setDaemon(true);
        synchronized(video) {
            thread.start();
            try{return result.get(2,java.util.concurrent.TimeUnit.SECONDS);}
            catch(java.util.concurrent.TimeoutException error){throw new AssertionError("Native input callback waited for the video session lock",error);}
        }
    }
    private static int captionPixels(java.awt.Robot robot,java.awt.Window window) {
        return captionPixels(robot,window,true);
    }
    private static List<Long> windowProcedures(java.awt.Window window) {
        var nativeCall=com.sun.jna.NativeLibrary.getInstance("user32")
                .getFunction("GetWindowLongPtrW",com.sun.jna.Function.ALT_CONVENTION);
        var result=new ArrayList<Long>();
        collectWindowProcedures(window,nativeCall,result);
        return result;
    }
    private static void collectWindowProcedures(java.awt.Component component,com.sun.jna.Function function,List<Long> result) {
        if(component instanceof java.awt.Window || component instanceof java.awt.Canvas) {
            var hwnd=com.sun.jna.Native.getComponentPointer(component);
            var pointer=(com.sun.jna.Pointer)function.invoke(com.sun.jna.Pointer.class,new Object[]{hwnd,-4});
            result.add(com.sun.jna.Pointer.nativeValue(pointer));
        }
        if(component instanceof java.awt.Container container)
            for(var child:container.getComponents())collectWindowProcedures(child,function,result);
    }
    private static int captionPixels(java.awt.Robot robot,java.awt.Window window,boolean light) {
        var origin=window.getLocationOnScreen();var insets=window.getInsets();
        var pixels=robot.createScreenCapture(new java.awt.Rectangle(origin.x+window.getWidth()-insets.right-192,
                origin.y+insets.top,192,44));
        int white=0;
        // The real native window frame draws a bright one-pixel resize border.
        for(int y=2;y<pixels.getHeight()-2;y++)for(int x=2;x<pixels.getWidth()-2;x++) {
            int rgb=pixels.getRGB(x,y);
            if(light?((rgb>>16)&255)>170 && ((rgb>>8)&255)>170 && (rgb&255)>170:
                    ((rgb>>16)&255)<100 && ((rgb>>8)&255)<100 && (rgb&255)<100)white++;
        }
        return white;
    }
    private static androidx.compose.ui.geometry.Rect transportBounds(androidx.compose.ui.semantics.SemanticsNode node,int width,int height,float scale) {
        var key=androidx.compose.ui.semantics.SemanticsProperties.INSTANCE.getIsTraversalGroup();
        var bounds=node.getBoundsInRoot();
        if(node.getConfig().contains(key) && Boolean.TRUE.equals(node.getConfig().get(key)) && bounds.getWidth()>width*.4f
                && bounds.getHeight()>40*scale && bounds.getHeight()<180*scale && bounds.getBottom()>height-120*scale)return bounds;
        for(var child:node.getChildren()){var found=transportBounds(child,width,height,scale);if(found!=null)return found;}return null;
    }
    private static androidx.compose.ui.geometry.Rect transportBounds(androidx.compose.ui.awt.ComposeWindow window) {
        for(var owner:window.getSemanticsOwners()){
            var root=owner.getUnmergedRootSemanticsNode();var bounds=root.getBoundsInRoot();
            var found=transportBounds(root,(int)bounds.getWidth(),(int)bounds.getHeight(),bounds.getHeight()/window.getHeight());if(found!=null)return found;
        }
        System.out.println("Window semantics owners="+window.getSemanticsOwners().size());
        for(var owner:window.getSemanticsOwners())dumpBottom(owner.getUnmergedRootSemanticsNode(),window.getHeight());
        throw new AssertionError("Missing real MiniPlayer traversal-group bounds");
    }
    private static void dumpBottom(androidx.compose.ui.semantics.SemanticsNode node,int height) {
        if(node.getBoundsInRoot().getBottom()>height-180)System.out.println(node.getBoundsInRoot()+" "+node.getConfig());
        for(var child:node.getChildren())dumpBottom(child,height);
    }
    private static androidx.compose.ui.semantics.SemanticsNode tagged(androidx.compose.ui.semantics.SemanticsNode node,String tag) {
        var key=androidx.compose.ui.semantics.SemanticsProperties.INSTANCE.getTestTag();
        if(node.getConfig().contains(key) && tag.equals(node.getConfig().get(key)))return node;
        for(var child:node.getChildren()){var found=tagged(child,tag);if(found!=null)return found;}return null;
    }
    private static androidx.compose.ui.semantics.SemanticsNode tagged(androidx.compose.ui.awt.ComposeWindow window,String tag) {
        for(var owner:window.getSemanticsOwners()){var found=tagged(owner.getUnmergedRootSemanticsNode(),tag);if(found!=null)return found;}return null;
    }
    @SuppressWarnings("unchecked")
    static ProvidedValue<?>[] windowLocals(Composer composer,ProvidedValue<?>... values) {
        try {
            Class<?> defaults=Class.forName("com.moriafly.salt.ui.window.SaltWindowProperties$Companion");
            Method factory=Arrays.stream(defaults.getMethods()).filter(m->m.getName().startsWith("default-")).findFirst().orElseThrow();
            Object properties=factory.invoke(Class.forName(SaltVideoBindings.WINDOW_PROPERTIES).getField("Companion").get(null),0L,0f,false,0f,false,null,false,0f,0f,false,false,false,composer,0,0,4095);
            var propertiesLocal=(ProvidableCompositionLocal<Object>)Class.forName("com.moriafly.salt.ui.window.SaltWindowPropertiesKt").getMethod("getLocalSaltWindowProperties").invoke(null);
            var stateLocal=(ProvidableCompositionLocal<Object>)Class.forName("com.moriafly.salt.ui.window.SaltWindowKt").getMethod("getLocalWindowState").invoke(null);
            Method rememberState=Arrays.stream(Class.forName("androidx.compose.ui.window.WindowState_desktopKt").getMethods())
                    .filter(m->m.getName().startsWith("rememberWindowState-") && m.getParameterCount()==7).findFirst().orElseThrow();
            Object windowState=rememberState.invoke(null,null,false,null,0L,composer,0,15);
            var locals=new ArrayList<ProvidedValue<?>>(Arrays.asList(values));
            locals.add(propertiesLocal.provides(properties));locals.add(stateLocal.provides(windowState));
            locals.addAll(Arrays.asList(Host120Composition.values()));
            locals.add(((ProvidableCompositionLocal<Object>)Class.forName("androidx.compose.ui.\u10ac").getMethod("\u037f").invoke(null))
                    .provides(new com.moriafly.salt.ui.material.GlassSource()));
            Object navigation=Class.forName("androidx.compose.ui.\u05e2").getConstructor(boolean.class,Function1.class)
                    .newInstance(false,(Function1<Boolean,Unit>)v->Unit.INSTANCE);
            locals.add(((ProvidableCompositionLocal<Object>)Class.forName("androidx.compose.ui.\u0199").getMethod("\u037f").invoke(null)).provides(navigation));
            locals.add((ProvidedValue<?>)Class.forName("androidx.compose.ui.\u052f").getMethod("\u037f",androidx.lifecycle.ViewModelStoreOwner.class)
                    .invoke(null,(androidx.lifecycle.ViewModelStoreOwner)()->modelStore));
            return locals.toArray(ProvidedValue[]::new);
        } catch(Exception error) {throw new AssertionError("Native Salt window fixture",error);}
    }
    private static final class Hooks extends HookRegistrar {
        ComposableHook content;int installed,removed;
        final Map<String,ComposableHook> entries=new HashMap<>();
        final Map<String,MethodHook> methods=new HashMap<>();
        final Map<String,List<String>> signatures=new HashMap<>();
        final List<PlaybackVideoHostFixture.Site> sites=new ArrayList<>();
        final Map<String,MutableState<ComposableHook>> callbacks=new HashMap<>();
        public HookHandle afterComposable(String owner,String name,String caller,List<String> parameters,int priority,ComposableHook content) {
            return install(owner,name,caller,parameters,priority,content,true);
        }
        public HookHandle hookMethod(String c,String m,List<String> p,MethodHook h){
            try{PlaybackVideoHostFixture.resolve(c,m,null,p);}catch(Exception error){throw new AssertionError("Rejected production method hook "+c,error);}
            methods.put(c+"#"+m,h);signatures.put(c+"#"+m,p);
            installed++;
            return new HookHandle(){public void close(){removed++;}public void unhook(){close();}};
        }
        public HookHandle replaceComposable(String c,String m,String i,List<String> p,int n,ComposableHook h){
            return install(c,m,i,p,n,h,false);
        }
        private HookHandle install(String c,String m,String i,List<String> p,int priority,ComposableHook h,boolean after) {
            String key=c+"#"+m+"@"+i+p+"/"+priority+"/"+after;
            var callback=callbacks.computeIfAbsent(key,unused->{
                MutableState<ComposableHook> active=SnapshotStateKt.mutableStateOf(null,SnapshotStateKt.referentialEqualityPolicy());
                var dispatch=new ComposableHook() {
                    @Override public void Content(UiHookCall call,Composer composer,int flags) {
                        active.getValue().Content(call,composer,flags);
                    }
                };
                var site=new PlaybackVideoHostFixture.Site(100+sites.size(),c,m,i,p,priority,dispatch,after,()->active.getValue()!=null);
                try{PlaybackVideoHostFixture.site(site);}catch(Exception error){throw new AssertionError("Rejected production UI hook "+site,error);}
                sites.add(site);
                return active;
            });
            if(callback.getValue()!=null)throw new AssertionError("Duplicate UI hook "+key);
            callback.setValue(h);
            installed++;
            entries.put(c+"@"+i,h);entries.put(c,h);
            if(c.equals(SaltVideoBindings.TITLE)) {
                check(i.equals(SaltVideoBindings.WINDOW) && p.equals(SaltVideoBindings.TITLE_PARAMETERS));content=h;
            }
            return new HookHandle(){public void close(){callback.setValue(null);removed++;}public void unhook(){close();}};
        }
        public <S> HookHandle appendContent(String c,String m,String i,String a,Class<S> s,List<String> p,int n,ContentHook<S> h){throw new AssertionError();}
    }
    private static UiHookCall call(Object... args) {
        return new UiHookCall(){
            public Object getThisObject(){return null;}
            public List<Object> getArguments(){return Arrays.asList(args);}
            public Object getArgument(String name){return null;}
        };
    }
    private static void draw(Hooks hooks,String owner,UiHookCall call,Composer composer) {
        try {
            var content=hooks.entries.get(owner);
            content.getClass().getMethod("Content",UiHookCall.class,Composer.class,int.class).invoke(content,call,composer,0);
        } catch(Exception failure){throw new AssertionError(owner,failure);}
    }
    private static int coverBrightness(ImageComposeScene scene) throws Exception {
        HeaderSearchRenderTest.render(scene);
        try (var image=scene.render(System.nanoTime()); var bitmap=org.jetbrains.skia.Bitmap.Companion.makeFromImage(image)) {
            return bitmap.getColor(COVER_X,COVER_Y)&0xff;
        }
    }
    private static void verifyFloatingCover(Hooks hooks, SaltVideoBindings video, MutableState<SaltVideoBindings.View> viewState,
            Function3<PlaybackVideoHostFixture,Composer,Integer,Unit> renderPlayer) throws Exception {
        String cover="androidx.compose.ui.\u0646", floatCover="androidx.compose.ui.\u0115";
        var parameters=List.of("kotlin.jvm.functions.Function0","boolean","boolean","boolean","androidx.compose.ui.Modifier");
        if (hooks.sites.stream().anyMatch(site -> !site.after() && site.owner().equals(cover) && site.caller().equals(floatCover)))
            throw new AssertionError("Salt's MV hook competes with AMLL's floating cover replacement");

        // Model AMLL's Chrome hook: suppress the cover in the rebuilt page and restore the original otherwise.
        var rebuilt=SnapshotStateKt.mutableStateOf(false,SnapshotStateKt.structuralEqualityPolicy());
        Method original=Class.forName(cover).getMethod("\u037f",Function0.class,boolean.class,boolean.class,boolean.class,
                Modifier.class,Composer.class,int.class,int.class);
        var amll=new PlaybackVideoHostFixture.Site(99,cover,"\u037f",floatCover,parameters,50,new ComposableHook() {
            @Override public void Content(UiHookCall call, Composer composer, int flags) {
                if (rebuilt.getValue()) return;
                try {
                    original.invoke(null,call.getArgument(0),call.getArgument(1),call.getArgument(2),call.getArgument(3),
                            call.getArgument(4),composer,0,0);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError("Could not restore the original floating cover",failure);
                }
            }
        },false);
        var ordinary=video.view();
        var videoLoading=new SaltVideoBindings.View(ordinary.id(),ordinary.available(),true,true,"",null);
        var config=com.xuncorp.voxzen.util.AppConfig.INSTANCE;
        boolean originalLyrics=config.getPlaybackScreenLyricsVisible();

        for (boolean amllFirst : List.of(true,false)) {
            var sites=new ArrayList<>(hooks.sites);
            sites.add(amllFirst ? 0 : sites.size(),amll);
            try (var fixture=new PlaybackVideoHostFixture(sites,hooks.methods,hooks.signatures)) {
                var videoClicks=new AtomicInteger();
                fixture.audioAction(videoClicks::incrementAndGet);
                SwingUtilities.invokeAndWait(()->{
                    config.updatePlaybackScreenLyricsVisible(true);
                    var scene=new ImageComposeScene(1160,770,DensityKt.Density(1f,1f),LayoutDirection.Ltr,
                            Dispatchers.getUnconfined(),(composer,flags)->renderPlayer.invoke(fixture,composer,flags));
                    try {
                        int artwork=coverBrightness(scene);
                        check(artwork>100);
                        NativePageRenderTest.tap(scene,COVER_X,COVER_Y,System.currentTimeMillis());
                        check(!config.getPlaybackScreenLyricsVisible());
                        config.updatePlaybackScreenLyricsVisible(true);

                        rebuilt.setValue(true);
                        check(coverBrightness(scene)<artwork-60);
                        NativePageRenderTest.tap(scene,COVER_X,COVER_Y,System.currentTimeMillis());
                        check(config.getPlaybackScreenLyricsVisible());
                        rebuilt.setValue(false);
                        check(Math.abs(coverBrightness(scene)-artwork)<16);

                        viewState.setValue(videoLoading);
                        check(coverBrightness(scene)<8);
                        NativePageRenderTest.tap(scene,COVER_X,COVER_Y,System.currentTimeMillis());
                        check(videoClicks.get()==1 && config.getPlaybackScreenLyricsVisible());
                        viewState.setValue(ordinary);
                        check(Math.abs(coverBrightness(scene)-artwork)<16);
                        NativePageRenderTest.tap(scene,COVER_X,COVER_Y,System.currentTimeMillis());
                        check(videoClicks.get()==1 && !config.getPlaybackScreenLyricsVisible());
                    } catch (Exception | AssertionError failure) {
                        throw new AssertionError("Floating cover regression with AMLL registered "+(amllFirst ? "first" : "last"),failure);
                    } finally {
                        scene.close();
                        viewState.setValue(ordinary);
                        rebuilt.setValue(false);
                        config.updatePlaybackScreenLyricsVisible(originalLyrics);
                    }
                });
            }
        }
    }
    public interface RebuiltPlayerMBean { boolean isActive(); }

    private static androidx.compose.ui.geometry.Rect transportBounds(ImageComposeScene scene) {
        for (var owner : scene.getSemanticsOwners()) {
            var bounds = transportBounds(owner.getUnmergedRootSemanticsNode(), 1160, 770, 1);
            if (bounds != null) return bounds;
        }
        return null;
    }

    private static void verifyRebuiltPlayer(Hooks hooks, SaltVideoBindings video, MutableState<SaltVideoBindings.View> viewState,
            Function3<PlaybackVideoHostFixture,Composer,Integer,Unit> renderPlayer) throws Exception {
        var server = ManagementFactory.getPlatformMBeanServer();
        var endpoint = new ObjectName("io.github.gaboron.amllspw:type=RebuiltPlayer,version=2");
        var active = new AtomicReference<>(true);
        var placeholder = new ComposableHook() {
            @Override public void Content(UiHookCall call, Composer composer, int flags) {
                BoxKt.Box(SizeKt.fillMaxSize(Modifier.Companion, 1f), composer, 0);
            }
        };
        // AMLL suppresses the original sheet and MiniPlayer and mounts its own sibling.
        var amll = List.of(
                new PlaybackVideoHostFixture.Site(91, SaltVideoBindings.SCREEN, "\u037f", SaltVideoBindings.TRANSPORT_CALLER,
                        SaltVideoBindings.SCREEN_PARAMETERS, 50, placeholder, false),
                new PlaybackVideoHostFixture.Site(92, SaltVideoBindings.CONDITIONAL, "ChangeSaltThemeIsDark", SaltVideoBindings.TRANSPORT,
                        SaltVideoBindings.CONDITIONAL_PARAMETERS, 50, new ComposableHook() {
                            @Override public void Content(UiHookCall call, Composer composer, int flags) { }
                        }, false),
                new PlaybackVideoHostFixture.Site(93, "androidx.compose.ui.\u0646", "\u037f", "androidx.compose.ui.\u0115",
                        List.of("kotlin.jvm.functions.Function0","boolean","boolean","boolean","androidx.compose.ui.Modifier"), 50,
                        new ComposableHook() {
                            @Override public void Content(UiHookCall call, Composer composer, int flags) { }
                        }, false),
                new PlaybackVideoHostFixture.Site(94, SaltVideoBindings.SHEET_SCAFFOLD, SaltVideoBindings.SHEET_SCAFFOLD_METHOD,
                        SaltVideoBindings.TRANSPORT_CALLER, SaltVideoBindings.SHEET_SCAFFOLD_PARAMETERS, 50, new ComposableHook() {
                            @Override public void Content(UiHookCall call, Composer composer, int flags) {
                                var surface = androidx.compose.ui.draw.DrawModifierKt.drawBehind(SizeKt.fillMaxSize(Modifier.Companion, 1f), draw -> {
                                    var canvas = androidx.compose.ui.graphics.SkiaBackedCanvas_skikoKt.getSkiaCanvas(draw.getDrawContext().getCanvas());
                                    try (var paint = new org.jetbrains.skia.Paint()) {
                                        paint.setColor(0xff164b93);
                                        canvas.drawPaint(paint);
                                    }
                                    return Unit.INSTANCE;
                                });
                                BoxKt.Box(surface, composer, 0);
                            }
                        }, true));
        var ordinary = video.view();
        var loading = new SaltVideoBindings.View(ordinary.id(), ordinary.available(), true, true, "", null);
        server.registerMBean(new StandardMBean((RebuiltPlayerMBean) active::get, RebuiltPlayerMBean.class), endpoint);
        try {
            await(video::rebuiltPlayerActive);
            for (boolean amllFirst : List.of(true, false)) {
                var sites = new ArrayList<>(hooks.sites);
                sites.addAll(amllFirst ? 0 : sites.size(), amll);
                try (var fixture = new PlaybackVideoHostFixture(sites, hooks.methods, hooks.signatures)) {
                    var videoClicks = new AtomicInteger();
                    fixture.audioAction(videoClicks::incrementAndGet);
                    SwingUtilities.invokeAndWait(() -> {
                        var scene = new ImageComposeScene(1160, 770, DensityKt.Density(1f,1f), LayoutDirection.Ltr,
                                Dispatchers.getUnconfined(), (composer,flags) -> renderPlayer.invoke(fixture,composer,flags));
                        try {
                            check(coverBrightness(scene) == 0x93 && transportBounds(scene) == null);
                            viewState.setValue(loading);
                            check(coverBrightness(scene) < 8 && transportBounds(scene) != null);
                            check(HeaderSearchRenderTest.find(scene, "正在加载视频", null) != null);
                            NativePageRenderTest.tap(scene, COVER_X, COVER_Y, System.currentTimeMillis());
                            check(videoClicks.get() == 1);
                            video.hideControls();
                            check(coverBrightness(scene) < 8 && transportBounds(scene) == null);
                            viewState.setValue(ordinary);
                            check(coverBrightness(scene) == 0x93 && transportBounds(scene) == null);
                        } catch (Exception | AssertionError failure) {
                            throw new AssertionError("Rebuilt player with AMLL registered "+(amllFirst ? "first" : "last"),failure);
                        } finally {
                            scene.close();
                            viewState.setValue(ordinary);
                            video.showControls();
                        }
                    });
                }
            }
            active.set(false);
            await(() -> !video.rebuiltPlayerActive());
        } finally {
            server.unregisterMBean(endpoint);
        }
    }
    @SuppressWarnings("unchecked")
    private static void videoWindow(Hooks hooks,UiHookCall title,SaltVideoBindings video,PlaybackVideoHostFixture nativeSurface,androidx.compose.ui.window.FrameWindowScope windowScope,Composer composer) {
        try {
            nativeSurface.listen(composer);
            BoxKt.Box(SizeKt.fillMaxSize(Modifier.Companion,1f),Alignment.Companion.getTopStart(),false,(scope,c2,f2)->{
                nativeSurface.frame(scope,windowScope,(frame,c3,f3)->{
                    nativeSurface.mainWindow(scope,c3);
                    try {
                        Modifier fullscreen=(Modifier)OffsetKt.class.getMethod("offset-VpY3zN4",Modifier.class,float.class,float.class)
                                .invoke(null,scope.align(Modifier.Companion,Alignment.Companion.getTopEnd()),-144f,0f);
                        nativeSurface.fullscreen(fullscreen,c3);
                    }catch(Exception error){throw new AssertionError(error);}
                    return Unit.INSTANCE;
                },c2);return Unit.INSTANCE;
            },composer,0,0);
        }catch(Exception error){throw new AssertionError(error);}
    }
    private static void verifyCaptionColors(Hooks hooks,SaltVideoBindings video,MutableState<SaltVideoBindings.View> view,
            Function3<PlaybackVideoHostFixture,Composer,Integer,Unit> render) throws Exception {
        var sites=new ArrayList<>(hooks.sites);
        // A bright AMLL cover applies a light title theme and a black fullscreen tint.
        var lightTheme=new ComposableHook() {
                    @Override public void Content(UiHookCall call,Composer composer,int flags){
                        video.originalConditional(call,false,composer);
                    }
                };
        sites.add(new PlaybackVideoHostFixture.Site(500,SaltVideoBindings.CONDITIONAL,"ChangeSaltThemeIsDark",
                SaltVideoBindings.TITLE,SaltVideoBindings.CONDITIONAL_PARAMETERS,50,lightTheme,false));
        sites.add(new PlaybackVideoHostFixture.Site(502,SaltVideoBindings.CONDITIONAL,"ChangeSaltThemeIsDark",
                SaltVideoBindings.WINDOW_FRAME,SaltVideoBindings.CONDITIONAL_PARAMETERS,50,lightTheme,false));
        Class<?> painter=androidx.compose.ui.graphics.painter.Painter.class;
        Method icon=Class.forName(SaltVideoBindings.SALT_ICON).getMethod("Icon-ww6aTOc",
                painter,String.class,Modifier.class,long.class,Composer.class,int.class,int.class);
        long black=(long)androidx.compose.ui.graphics.Color.Companion.getClass().getMethod("getBlack-0d7_KjU")
                .invoke(androidx.compose.ui.graphics.Color.Companion);
        sites.add(new PlaybackVideoHostFixture.Site(501,SaltVideoBindings.SALT_ICON,"Icon-ww6aTOc",SaltVideoBindings.FULLSCREEN,
                SaltVideoBindings.FULLSCREEN_ICON_PARAMETERS,50,new ComposableHook() {
                    @Override public void Content(UiHookCall call,Composer composer,int flags){
                        try {icon.invoke(null,call.getArgument(0),call.getArgument(1),call.getArgument(2),black,composer,0,0);}
                        catch(ReflectiveOperationException error){throw new AssertionError(error);}
                    }
                },false));
        try(var fixture=new PlaybackVideoHostFixture(sites,hooks.methods,hooks.signatures)) {
            SwingUtilities.invokeAndWait(()->{
                var music=view.getValue();
                var mv=new SaltVideoBindings.View(music.id(),true,true,true,"",null);
                var window=new androidx.compose.ui.platform.WindowInfoImpl();
                window.setWindowFocused(true);
                var info=androidx.compose.ui.platform.CompositionLocalsKt.getLocalWindowInfo().provides(window);
                var scene=new ImageComposeScene(1160,770,DensityKt.Density(1f,1f),LayoutDirection.Ltr,
                        Dispatchers.getUnconfined(),(composer,flags)->{
                            CompositionLocalKt.CompositionLocalProvider(info,(c,f)->render.invoke(fixture,c,f),composer,0);
                            return Unit.INSTANCE;
                        });
                try {
                    assertCaptionColors(scene,false);
                    video.updateVideoCaptions(true);
                    view.setValue(mv);
                    video.showControls();
                    try {assertCaptionColors(scene,true);}
                    catch(AssertionError error){throw new AssertionError(fixture.calls+" rendered "+fixture.renderedSites,error);}
                    video.hideControls();
                    try(var image=scene.render(System.nanoTime());var pixels=org.jetbrains.skia.Bitmap.Companion.makeFromImage(image)){
                        check(captionSamples(pixels,true).stream().allMatch(count->count==0));
                    }
                    fixture.renderedSites.clear();
                    video.updateVideoCaptions(false);
                    view.setValue(music);
                    assertCaptionColors(scene,false);
                    check(fixture.renderedSites.containsAll(List.of(500,501,502)));
                } catch(Exception failure){throw new AssertionError("Offscreen MV caption colors",failure);}
                finally{scene.close();video.updateVideoCaptions(false);view.setValue(music);video.showControls();}
            });
        }
    }
    private static void assertCaptionColors(ImageComposeScene scene,boolean light) throws Exception {
        HeaderSearchRenderTest.render(scene);
        try(var image=scene.render(System.nanoTime());var pixels=org.jetbrains.skia.Bitmap.Companion.makeFromImage(image)){
            var samples=captionSamples(pixels,light);
            if(samples.stream().anyMatch(count->count<3)) {
                try(var png=image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG,100,0)){
                    Files.write(Path.of(System.getProperty("java.io.tmpdir"),"caption-failure.png"),png.getBytes());
                }
                throw new AssertionError("Missing "+(light?"light":"dark")+" caption pixels "+samples);
            }
            check(true);
        }
    }
    private static List<Integer> captionSamples(org.jetbrains.skia.Bitmap pixels,boolean light) {
        int[] centers={25,992,1043,1090,1137};
        var samples=new ArrayList<Integer>();
        for(int center:centers) {
            int count=0;
            for(int x=center-12;x<=center+12;x++)for(int y=6;y<=34;y++) {
                int argb=pixels.getColor(x,y),red=argb>>16&255,green=argb>>8&255,blue=argb&255;
                if((argb>>>24)>=128 && (light?Math.min(red,Math.min(green,blue))>160:Math.max(red,Math.max(green,blue))<70))
                    count++;
            }
            samples.add(count);
        }
        return samples;
    }
    public static void main(String[] args) throws Exception {
        // The real MiniPlayer initializes the controller; supply the installed native paths.
        // AOT fixture properties use zero volume; no track is submitted to the audio engine.
        System.setProperty("isAotTraining","true");
        System.setProperty("compose.application.resources.dir",Path.of(System.getProperty("skiko.library.path"),"resources").toString());
        Class<?> nativePaths=Class.forName("com.xuncorp.pisces.\u0790");
        String[] setters={"\u037f","\u0528","\u0529","\u052a","\u052b","\u052c"};
        String[] libraries={"bass.dll","bass_fx.dll","bassmix.dll","basswasapi.dll","bassasio.dll","basscd.dll"};
        for(int i=0;i<setters.length;i++)nativePaths.getMethod(setters[i],String.class).invoke(null,
                Path.of(System.getProperty("skiko.library.path"),"resources",libraries[i]).toString());
        var uncaught=new AtomicReference<Throwable>();
        Thread.setDefaultUncaughtExceptionHandler((t,e)->{uncaught.set(e);e.printStackTrace();if(t.getName().equals("main"))System.exit(1);});
        ClassLoader host=PlaybackVideoRenderTest.class.getClassLoader();
        Class<?> targetResolver=Class.forName("com.xuncorp.voxzen.workshop.hooks.\u052a");
        Object target=targetResolver.getMethod("\u037f",String.class,String.class,String.class,List.class).invoke(
                targetResolver.getField("\u037f").get(null),SaltVideoBindings.TITLE,"\u037f",SaltVideoBindings.WINDOW,SaltVideoBindings.TITLE_PARAMETERS);
        check(target!=null);
        check(targetResolver.getMethod("\u037f",String.class,String.class,String.class,List.class).invoke(
                targetResolver.getField("\u037f").get(null),SaltVideoBindings.TRANSPORT,"\u037f",SaltVideoBindings.TRANSPORT_CALLER,
                SaltVideoBindings.TRANSPORT_PARAMETERS)!=null);
        Path output=Path.of(System.getProperty("java.io.tmpdir")).resolve("playback-video");Files.createDirectories(output);
        var profile=Salt1193Probe.inspect(host,"1.19.3","STEAM");check(profile.matched());
        Class<?> monitor=Class.forName("com.xuncorp.pisces.\u0796"),item=Class.forName("com.xuncorp.pisces.PiscesMediaItem");
        Method current=monitor.getMethod("\u037f",item);
        Object original=((kotlinx.coroutines.flow.StateFlow<?>)monitor.getMethod("\u0528").invoke(null)).getValue();
        Class<?> progress=Class.forName("com.xuncorp.pisces.\u0795$\u0528");
        Method updateProgress=monitor.getMethod("\u037f",progress);
        Object originalProgress=((kotlinx.coroutines.flow.StateFlow<?>)monitor.getMethod("\u052b").invoke(null)).getValue();
        Hooks hooks=new Hooks();
        var toasts=new ArrayList<String>();
        var playing=(kotlinx.coroutines.flow.StateFlow<?>)monitor.getMethod("\u0529").invoke(null);
        Object originalPlaying=playing.getValue();
        Method setPlaying=monitor.getMethod("\u037f",boolean.class);
        var playbackToggles=new AtomicInteger();
        var canvasToggles=new AtomicInteger();
        try(var store=new SavedTrackStore(output.resolve("tracks"));
            var video=new SaltVideoBindings(host,hooks,()->true,store::find,p->null,toasts::add)) {
            var row=new Catalog.Item(Catalog.Kind.TRACK,"BV17x411w7KC","Video fixture","Artist",120000,true);
            var saved=store.save(new OnlinePlaybackController.Target(AccountPlatform.BILIBILI,row.target()),row);
            Object owned=profile.mediaFactory().create(saved.trackId(),row.title(),row.subtitle(),"Bilibili","",saved.path());
            current.invoke(null,owned);
            long end=System.nanoTime()+3_000_000_000L;
            while(!video.view().available() && System.nanoTime()<end){SwingUtilities.invokeAndWait(()->{});Thread.sleep(20);}
            check(video.view().available() && !video.view().requested() && !video.view().loading());
            Method draw=hooks.content.getClass().getMethod("Content",UiHookCall.class,Composer.class,int.class);
            Class<?> sheet=Class.forName("com.moriafly.salt.ui.BottomSheetState"),sheetValue=Class.forName("com.moriafly.salt.ui.BottomSheetValue");
            Object expanded=sheetValue.getField("Expanded").get(null);
            Object animation=Class.forName("androidx.compose.animation.core.AnimationSpecKt").getMethod("tween",int.class,int.class,
                    Class.forName("androidx.compose.animation.core.Easing")).invoke(null,220,0,
                    Class.forName("androidx.compose.animation.core.EasingKt").getMethod("getLinearEasing").invoke(null));
            Object bottom=sheet.getConstructor(sheetValue,Density.class,Class.forName("androidx.compose.animation.core.AnimationSpec"),Function1.class)
                    .newInstance(expanded,DensityKt.Density(1f,1f),animation,(Function1<Object,Boolean>)v->true);
            Object playerSheet=Class.forName("com.xuncorp.voxzen.ui.component.PlayerSheetState").getConstructor(sheet).newInstance(bottom);
            var local=(ProvidableCompositionLocal<Object>)Class.forName("androidx.compose.ui.\u0117").getMethod("\u037f").invoke(null);
            Class<?> windowInfo=Class.forName("com.moriafly.salt.ui.window.SaltWindowInfo"),alignment=Class.forName("com.moriafly.salt.ui.window.CaptionButtonsAlign");
            Object caption=windowInfo.getConstructor(float.class,alignment,float.class,kotlin.jvm.internal.DefaultConstructorMarker.class)
                    .newInstance(44f,alignment.getField("End").get(null),144f,null);
            var captionLocal=(ProvidableCompositionLocal<Object>)Class.forName("com.moriafly.salt.ui.window.SaltWindowInfoKt").getMethod("getLocalSaltWindowInfo").invoke(null);
            var navigatorLocal=(ProvidableCompositionLocal<Object>)Class.forName("com.xuncorp.voxzen.ui.navigation.AppNavigationKt").getMethod("getLocalNavigator").invoke(null);
            Object route=Class.forName("com.xuncorp.voxzen.ui.navigation.ScreenRoute$Track").getField("INSTANCE").get(null);
            var stack=new androidx.navigation3.runtime.NavBackStack<androidx.navigation3.runtime.NavKey>();
            stack.add((androidx.navigation3.runtime.NavKey)route);
            Object navigator=Class.forName("com.xuncorp.voxzen.ui.navigation.Navigator").getConstructors()[0]
                    .newInstance(route,Set.of(route),stack,playerSheet);
            var hitTestLocal=(ProvidableCompositionLocal<Object>)Class.forName("com.moriafly.salt.ui.window.CaptionBarKt").getMethod("getLocalCaptionBarHitTestRegistration").invoke(null);
            Class<?> hitTestScope=Class.forName("com.moriafly.salt.ui.window.CaptionBarHitTestRegistration");
            Object hitTest=hitTestScope.getConstructor().newInstance();
            Method captionActive=hitTestScope.getMethod("isRegistered");
            Object titleMode=Class.forName(SaltVideoBindings.TITLE_PARAMETERS.getFirst()).getField("\u0529").get(null);
            Object titleState=Class.forName(SaltVideoBindings.TITLE_PARAMETERS.get(1)).getConstructor().newInstance();
            var windowValues=new ProvidedValue<?>[]{local.provides(playerSheet),captionLocal.provides(caption),
                    hitTestLocal.provides(hitTest),navigatorLocal.provides(navigator)};
            Function3<PlaybackVideoHostFixture,Composer,Integer,Unit> renderPlayer=(fixture,composer,flags)->{
                CompositionLocalKt.CompositionLocalProvider(windowLocals(composer,windowValues),(c,f)->{
                    fixture.render(titleState,video.originalVideoState(),c);return Unit.INSTANCE;
                },composer,0);
                return Unit.INSTANCE;
            };
            var titleCall=call(titleMode,titleState,video.originalVideoState(),Modifier.Companion);
            Function3<PlaybackVideoHostFixture,Composer,Integer,Unit> renderCaptions=(fixture,composer,flags)->{
                CompositionLocalKt.CompositionLocalProvider(windowLocals(composer,windowValues),(c,f)->{
                    var size=SizeKt.fillMaxSize(Modifier.Companion,1f);
                    BoxKt.Box(size,Alignment.Companion.getTopStart(),false,(box,c2,f2)->{
                        hooks.content.Content(titleCall,c2,0);
                        try {
                            Modifier fullscreen=(Modifier)OffsetKt.class.getMethod("offset-VpY3zN4",Modifier.class,float.class,float.class)
                                    .invoke(null,box.align(Modifier.Companion,Alignment.Companion.getTopEnd()),-144f,0f);
                            fixture.fullscreen(fullscreen,c2);
                            fixture.offscreenCaptionButtons(box,c2);
                        } catch(ReflectiveOperationException error){throw new AssertionError(error);}
                        return Unit.INSTANCE;
                    },c,0,0);
                    return Unit.INSTANCE;
                },composer,0);
                return Unit.INSTANCE;
            };
            Field viewField=SaltVideoBindings.class.getDeclaredField("view");viewField.setAccessible(true);
            var viewState=(MutableState<SaltVideoBindings.View>)viewField.get(video);
            // Reserve call sites for callbacks that are enabled only during MV playback.
            int installed=hooks.installed;
            video.updateVideoCaptions(true);
            check(hooks.installed==installed+3);
            video.updateVideoCaptions(false);
            verifyFloatingCover(hooks,video,viewState,renderPlayer);
            verifyRebuiltPlayer(hooks,video,viewState,renderPlayer);
            verifyCaptionColors(hooks,video,viewState,renderCaptions);
            var nativeSurface=new PlaybackVideoHostFixture(hooks.sites,hooks.methods,hooks.signatures);
            nativeSurface.audioAction(()->{
                playbackToggles.incrementAndGet();
                if(Arrays.stream(Thread.currentThread().getStackTrace()).anyMatch(frame->
                        frame.getClassName().equals(SaltVideoBindings.class.getName()) && frame.getMethodName().equals("togglePlayback")))
                    canvasToggles.incrementAndGet();
                try{setPlaying.invoke(null,!Boolean.TRUE.equals(playing.getValue()));}catch(Exception failure){throw new AssertionError(failure);}
            });
            UiHookCall call=new UiHookCall(){
                public Object getThisObject(){return null;}
                public List<Object> getArguments(){return Arrays.asList(titleMode,titleState,video.originalVideoState(),null);}
                public Object getArgument(String name){return null;}
            };
            SwingUtilities.invokeAndWait(()->{
                var scene=new ImageComposeScene(1160,770,DensityKt.Density(1f,1f),LayoutDirection.Ltr,Dispatchers.getUnconfined(),
                        (composer,flags)->{
                            CompositionLocalKt.CompositionLocalProvider(windowLocals(composer,local.provides(playerSheet),captionLocal.provides(caption),hitTestLocal.provides(hitTest),navigatorLocal.provides(navigator)),(c,f)->{
                                try{draw.invoke(hooks.content,call,c,0);}catch(ReflectiveOperationException e){throw new AssertionError(e);}
                                return Unit.INSTANCE;
                            },composer,0);
                            return Unit.INSTANCE;
                        });
                try {
                    HeaderSearchRenderTest.render(scene);
                    check(Boolean.TRUE.equals(captionActive.invoke(hitTest)));
                    var button=HeaderSearchRenderTest.find(scene,"播放视频",androidx.compose.ui.semantics.SemanticsActions.INSTANCE.getOnClick());
                    check(button!=null);
                    var bounds=button.getBoundsInRoot();
                    check(bounds.getTop()<10 && bounds.getRight()<1010 && bounds.getLeft()>850);
                    try(var image=scene.render(System.nanoTime());var png=image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG,100,0)){
                        Files.write(output.resolve("video-button.png"),png.getBytes());
                    }
                }catch(Exception e){throw new AssertionError(e);}finally{scene.close();}
            });
            check(Boolean.FALSE.equals(captionActive.invoke(hitTest)));
            var baselineBounds=new AtomicReference<androidx.compose.ui.geometry.Rect>();
            // Render the actual transformed MainSurface, including its layout and sheet.
            SwingUtilities.invokeAndWait(()->{
                var scene=new ImageComposeScene(1160,770,DensityKt.Density(1f,1f),LayoutDirection.Ltr,
                        Dispatchers.getUnconfined(),(composer,flags)->renderPlayer.invoke(nativeSurface,composer,flags));
                try {
                    HeaderSearchRenderTest.render(scene);check(uncaught.get()==null);
                    try(var image=scene.render(System.nanoTime());var data=image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG,100,0)) {
                        Files.write(output.resolve("native-player-baseline.png"),data.getBytes());
                    }
                }
                catch(Exception failure){throw new AssertionError(failure);}finally{scene.close();}
            });
            current.invoke(null,profile.mediaFactory().create("local","Local fixture","Artist","","",output.resolve("local.mp3").toString()));
            end=System.nanoTime()+3_000_000_000L;
            while(video.view().available() && System.nanoTime()<end){SwingUtilities.invokeAndWait(()->{});Thread.sleep(20);}
            check(!video.view().available() && !video.view().requested());
            Class<?> mv=Class.forName("com.xuncorp.voxzen.data.entity.MusicVideo");
            Object foreign=mv.getConstructor(String.class,String.class,String.class,String.class,int.class,long.class)
                    .newInstance("mv","other-song","Video","",0,0L);
            Object matching=mv.getConstructor(String.class,String.class,String.class,String.class,int.class,long.class)
                    .newInstance("mv","local","Video","",0,0L);
            class State {
                final Object value;State(Object value){this.value=value;}
                public Object \u0528(){return value;}
            }
            check(!video.hasNativeVideo(new State(foreign)) && video.hasNativeVideo(new State(matching)));
            var stream=io.github.yghfv.saltneri.plugin.transport.TransportContractTest.videoServer(PlaybackVideoFixture.bytes(),()->true);
            var clip=stream.register(new io.github.yghfv.saltneri.plugin.transport.MediaLease(
                    io.github.yghfv.saltneri.plugin.transport.MediaLease.Platform.BILIBILI,
                    java.net.URI.create("https://test.bilivideo.com/synthetic.mp4"),Map.of(),"fixture",
                    java.time.Instant.now().plusSeconds(60),PlaybackVideoFixture.bytes().length));
            try {
            updateProgress.invoke(null,progress.getConstructor(long.class,long.class).newInstance(1000L,6000L));
            Method start=SaltVideoBindings.class.getDeclaredMethod("startPlayer",long.class,
                    io.github.yghfv.saltneri.plugin.auth.AccountCredentials.class,java.net.URI.class);
            start.setAccessible(true);
            Field ticket=SaltVideoBindings.class.getDeclaredField("generation");ticket.setAccessible(true);
            long first=ticket.getLong(video);
            SwingUtilities.invokeAndWait(()->{
                try{start.invoke(video,first,null,clip);}catch(Exception failure){throw new AssertionError(failure);}
            });
            await(()->video.view().player()!=null && !video.view().loading());
            Object renderer=video.view().player(),handle=renderer.getClass().getMethod("\u052b").invoke(renderer);
            Method nativeBool=handle.getClass().getMethod("\u0528",String.class);
            Method nativeInt=handle.getClass().getMethod("\u037f",String.class);
            Method nativeNumber=handle.getClass().getMethod("\u0529",String.class);
            check((int)nativeInt.invoke(handle,"width")==320 && (boolean)nativeBool.invoke(handle,"mute"));
            await(()->{try{return (boolean)nativeBool.invoke(handle,"pause");}catch(Exception failure){throw new AssertionError(failure);}});
            updateProgress.invoke(null,progress.getConstructor(long.class,long.class).newInstance(2500L,6000L));
            await(()->{
                try{return Math.abs((double)nativeNumber.invoke(handle,"time-pos")-2.5)<0.3;}
                catch(Exception failure){throw new AssertionError(failure);}
            });
            if(DesktopTestMode.interactive()) {
            var window=new AtomicReference<androidx.compose.ui.awt.ComposeWindow>();
            var hookRevision=SnapshotStateKt.mutableStateOf(0,SnapshotStateKt.structuralEqualityPolicy());
            PlaybackVideoHostFixture.Bridge.enabled=false;
            SwingUtilities.invokeAndWait(()->{
                var actual=new androidx.compose.ui.awt.ComposeWindow();
                actual.setUndecorated(true); // Salt supplies its own Windows frame and hit testing.
                window.set(actual);actual.setTitle("Salt video regression");
                actual.setSize(1160,770);
                actual.setAlwaysOnTop(true); // Keep other desktop windows out of the pixel assertions.
                actual.setContent((scope,c,flags)->{
                    hookRevision.getValue();
                    CompositionLocalKt.CompositionLocalProvider(
                            windowLocals(c,local.provides(playerSheet),captionLocal.provides(caption),hitTestLocal.provides(hitTest),navigatorLocal.provides(navigator)),(composer,f)->{
                                videoWindow(hooks,call,video,nativeSurface,scope,composer);
                                return Unit.INSTANCE;
                            },c,0);
                    return Unit.INSTANCE;
                });
                actual.setVisible(true);
                try{navigator.getClass().getMethod("expandPlayer").invoke(navigator);}catch(Exception error){throw new AssertionError(error);}
            });
            Thread.sleep(300);
            // Salt starts plugins after creating its window, and updates them in place.
            // A frame replacement changes remember groups and subclasses both HWNDs again.
            var originalProcedures=new AtomicReference<List<Long>>();
            SwingUtilities.invokeAndWait(()->originalProcedures.set(windowProcedures(window.get())));
            check(originalProcedures.get().size()>=2 && originalProcedures.get().stream().noneMatch(p->p==0));
            for(int revision=1;revision<=5;revision++) {
                final int next=revision;
                SwingUtilities.invokeAndWait(()->{
                    PlaybackVideoHostFixture.Bridge.enabled=(next%2)==1;
                    hookRevision.setValue(next);
                });
                Thread.sleep(200);
                SwingUtilities.invokeAndWait(()->check(originalProcedures.get().equals(windowProcedures(window.get()))));
            }
            SwingUtilities.invokeAndWait(()->{try{navigator.getClass().getMethod("expandPlayer").invoke(navigator);}catch(Exception error){throw new AssertionError(error);}});
            try {
                var actual=window.get();var robot=new java.awt.Robot();robot.setAutoDelay(40);
                SwingUtilities.invokeAndWait(()->{actual.toFront();actual.requestFocus();});
                robot.delay(150);
                await(()->{
                    if(uncaught.get()!=null)throw new AssertionError("Window video draw crashed",uncaught.get());
                    try {
                        var location=actual.getLocationOnScreen();
                        var pixel=robot.getPixelColor(location.x+actual.getWidth()/2,location.y+actual.getHeight()/2);
                        return pixel.getBlue()>150 && pixel.getRed()<60 && pixel.getGreen()<60;
                    } catch(java.awt.IllegalComponentStateException pending){return false;}
                });
                check(actual.getRenderApi()==org.jetbrains.skiko.GraphicsApi.DIRECT3D && toasts.isEmpty());
                var requested=viewState.getValue();
                SwingUtilities.invokeAndWait(()->viewState.setValue(new SaltVideoBindings.View(requested.id(),requested.available(),false,
                        false,"",requested.player())));
                await(()->{
                    var origin=actual.getLocationOnScreen();var pixel=robot.getPixelColor(origin.x+actual.getWidth()/2,origin.y+actual.getHeight()/2);
                    return Math.abs(pixel.getRed()-pixel.getBlue())<5 && pixel.getBlue()<100;
                });
                await(()->transportPixels(robot,actual)>300);
                Thread.sleep(300);
                SwingUtilities.invokeAndWait(()->baselineBounds.set(transportBounds(actual)));
                SwingUtilities.invokeAndWait(()->{viewState.setValue(requested);video.pointerActivity();});
                await(()->{
                    var origin=actual.getLocationOnScreen();var pixel=robot.getPixelColor(origin.x+actual.getWidth()/2,origin.y+actual.getHeight()/2);
                    return pixel.getBlue()>150 && pixel.getRed()<60;
                });
                check(Boolean.TRUE.equals(captionActive.invoke(hitTest)));
                var location=actual.getLocationOnScreen();
                robot.mouseMove(location.x+actual.getWidth()/2,location.y+actual.getHeight()/2);
                await(()->{try{return Boolean.TRUE.equals(captionActive.invoke(hitTest));}catch(Exception error){throw new AssertionError(error);}});
                await(()->transportPixels(robot,actual)>300);
                javax.imageio.ImageIO.write(robot.createScreenCapture(new java.awt.Rectangle(location.x,location.y,
                        actual.getWidth(),actual.getHeight())),"PNG",output.resolve("native-window-active.png").toFile());
                await(()->captionPixels(robot,actual)>60);
                check(video.windowVideoActive(actual));
                check(nativeSurface.captionEnabled());
                Class<?> transportState=Class.forName(SaltVideoBindings.TRANSPORT_STATE);
                Object nativeTransport=transportState.getConstructor().newInstance();
                Method transportVisible=transportState.getMethod("\u037f");
                Field nativeState=transportState.getDeclaredField("\u037f");nativeState.setAccessible(true);
                var originalTransportState=(androidx.compose.runtime.State<?>)nativeState.get(nativeTransport);
                check(Boolean.TRUE.equals(whileSessionLocked(video,()->transportVisible.invoke(nativeTransport))));
                check(Boolean.FALSE.equals(originalTransportState.getValue()));
                SwingUtilities.invokeAndWait(()->{
                    var button=tagged(actual,"SaltPlaybackVideoButton");check(button!=null);
                    var root=actual.getSemanticsOwners().iterator().next().getUnmergedRootSemanticsNode().getBoundsInRoot();
                    var bounds=button.getBoundsInRoot();float scale=root.getWidth()/actual.getWidth();
                    check(bounds.getTop()<10*scale && bounds.getRight()<root.getRight()-190*scale);
                    check(nativeSurface.renderedSites.containsAll(hooks.sites.stream().filter(site->site.active().getAsBoolean())
                            .map(PlaybackVideoHostFixture.Site::id).toList()));
                    check(nativeSurface.calls.keySet().containsAll(hooks.methods.keySet()));
                });
                var videoBounds=new AtomicReference<androidx.compose.ui.geometry.Rect>();
                SwingUtilities.invokeAndWait(()->videoBounds.set(transportBounds(actual)));
                check(Math.abs(videoBounds.get().getTop()-baselineBounds.get().getTop())<=1
                        && Math.abs(videoBounds.get().getBottom()-baselineBounds.get().getBottom())<=1);
                await(()->{
                    var pixel=robot.getPixelColor(location.x+actual.getWidth()/4,location.y+actual.getHeight()/2);
                    return pixel.getBlue()>200 && pixel.getRed()<30 && pixel.getGreen()<30;
                });
                javax.imageio.ImageIO.write(robot.createScreenCapture(new java.awt.Rectangle(location.x,location.y,
                        actual.getWidth(),actual.getHeight())),"PNG",output.resolve("video-window.png").toFile());
                // Native expanded-caption animations can retain colored pixels after disposal.
                // The window-scoped registration directly tracks caption visibility.
                await(()->{try{return Boolean.FALSE.equals(captionActive.invoke(hitTest));}catch(Exception error){throw new AssertionError(error);}});
                check(Boolean.FALSE.equals(captionActive.invoke(hitTest)));
                await(()->transportPixels(robot,actual)==0);
                await(()->transportResidue(robot,actual)==0);
                SwingUtilities.invokeAndWait(()->{
                    for(var owner:actual.getSemanticsOwners()) {
                        var root=owner.getUnmergedRootSemanticsNode();var bounds=root.getBoundsInRoot();
                        check(transportBounds(root,(int)bounds.getWidth(),(int)bounds.getHeight(),bounds.getHeight()/actual.getHeight())==null);
                    }
                });
                javax.imageio.ImageIO.write(robot.createScreenCapture(new java.awt.Rectangle(location.x,location.y,
                        actual.getWidth(),actual.getHeight())),"PNG",output.resolve("native-window-hidden.png").toFile());
                await(()->captionPixels(robot,actual)==0);
                // Remove all native button regions while their composition is hidden.
                check(!video.windowControlsVisible(actual) && video.captionRegionsEmpty());
                check(whileSessionLocked(video,nativeSurface::hitTest).toString().equals("HTCLIENT"));
                SwingUtilities.invokeAndWait(()->check(tagged(actual,"SaltPlaybackVideoButton")==null));
                javax.imageio.ImageIO.write(robot.createScreenCapture(new java.awt.Rectangle(location.x,location.y,
                        actual.getWidth(),actual.getHeight())),"PNG",output.resolve("video-window-hidden.png").toFile());
                robot.mouseMove(location.x+actual.getWidth()/2+30,location.y+actual.getHeight()/2+20);
                await(()->{try{return Boolean.TRUE.equals(captionActive.invoke(hitTest));}catch(Exception error){throw new AssertionError(error);}});
                check(Boolean.TRUE.equals(captionActive.invoke(hitTest)));
                await(()->transportPixels(robot,actual)>300);
                await(()->captionPixels(robot,actual)>60);
                // Leaving the native MiniPlayer must not let its independent Exit handler hide it.
                robot.mouseMove(location.x+actual.getWidth()/2,location.y+actual.getHeight()-90);
                Thread.sleep(150);
                robot.mouseMove(location.x+actual.getWidth()/2+60,location.y+actual.getHeight()/2+40);
                Thread.sleep(250);
                check(transportPixels(robot,actual)>300);
                // The audio monitor fixture is in memory; native mpv must follow both clicks.
                // The former floating artwork's area must also reach the video gesture.
                robot.mouseMove(location.x+actual.getWidth()/4,location.y+actual.getHeight()/2);
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                await(()->playbackToggles.get()==1 && Boolean.TRUE.equals(playing.getValue()));
                await(()->{try{return !Boolean.TRUE.equals(nativeBool.invoke(handle,"pause"));}catch(Exception e){throw new AssertionError(e);}});
                robot.mouseMove(location.x+actual.getWidth()/2,location.y+actual.getHeight()/2);
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                await(()->playbackToggles.get()==2 && Boolean.FALSE.equals(playing.getValue()));
                await(()->{try{return Boolean.TRUE.equals(nativeBool.invoke(handle,"pause"));}catch(Exception e){throw new AssertionError(e);}});
                robot.mousePress(java.awt.event.InputEvent.BUTTON3_DOWN_MASK);
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON3_DOWN_MASK);
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                robot.mouseMove(location.x+actual.getWidth()/2+80,location.y+actual.getHeight()/2);
                Thread.sleep(100);
                robot.mouseMove(location.x+actual.getWidth()/2,location.y+actual.getHeight()/2);
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                Thread.sleep(150);
                check(playbackToggles.get()==2 && video.view().requested() && video.view().player()==renderer);
                // A stationary click must also reach the video while all controls are hidden.
                robot.mouseMove(location.x+actual.getWidth()/2,location.y+actual.getHeight()/2);
                await(()->!video.controlsVisible() && captionPixels(robot,actual)==0);
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                await(()->playbackToggles.get()==3 && Boolean.TRUE.equals(playing.getValue()));
                await(()->video.controlsVisible());
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                await(()->playbackToggles.get()==4 && Boolean.FALSE.equals(playing.getValue()));
                // The original MiniPlayer background callback collapses the whole player. It
                // retains the video session and the sheet's animation; expanding restores it.
                robot.mouseMove(location.x+actual.getWidth()/2-220,location.y+actual.getHeight()-65);
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                await(()->{try{return (boolean)bottom.getClass().getMethod("isCollapsed").invoke(bottom);}catch(Exception e){throw new AssertionError(e);}});
                await(()->{try{return !(boolean)playerSheet.getClass().getMethod("\u0528").invoke(playerSheet);}catch(Exception e){throw new AssertionError(e);}});
                await(()->!video.windowVideoActive(actual) && video.windowControlsVisible(actual));
                await(()->captionPixels(robot,actual,false)>60);
                await(()->{
                    var pixel=robot.getPixelColor(location.x+actual.getWidth()/4,location.y+actual.getHeight()/2);
                    return Math.abs(pixel.getRed()-pixel.getBlue())<5 && pixel.getBlue()>200;
                });
                check(playbackToggles.get()==4 && video.view().requested() && video.view().player()==renderer);
                SwingUtilities.invokeAndWait(()->{try{navigator.getClass().getMethod("expandPlayer").invoke(navigator);}catch(Exception e){throw new AssertionError(e);}});
                await(()->{try{return (boolean)playerSheet.getClass().getMethod("\u0528").invoke(playerSheet);}catch(Exception e){throw new AssertionError(e);}});
                await(()->video.windowVideoActive(actual));
                await(()->captionPixels(robot,actual)>60);
                check(video.view().requested() && video.view().player()==renderer);
                // Click the real native transport button after hide/recovery and sheet restore.
                await(()->{try{return ((Number)bottom.getClass().getMethod("progress").invoke(bottom)).floatValue()>=.999f;}
                    catch(Exception error){throw new AssertionError(error);}});
                robot.mouseMove(location.x+actual.getWidth()/2,location.y+actual.getHeight()-56);
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                await(()->playbackToggles.get()==5 && Boolean.TRUE.equals(playing.getValue()));
                robot.mousePress(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                robot.mouseRelease(java.awt.event.InputEvent.BUTTON1_DOWN_MASK);
                await(()->playbackToggles.get()==6 && Boolean.FALSE.equals(playing.getValue()));
                check(canvasToggles.get()==4);
                check(video.view().requested() && video.view().player()==renderer);
                updateProgress.invoke(null,progress.getConstructor(long.class,long.class).newInstance(4000L,6000L));
                await(()->{
                    if(uncaught.get()!=null)throw new AssertionError("Seek draw crashed",uncaught.get());
                    var origin=actual.getLocationOnScreen();
                    var pixel=robot.getPixelColor(origin.x+actual.getWidth()/2,origin.y+actual.getHeight()/2);
                    return pixel.getRed()>150 && pixel.getBlue()<60 && pixel.getGreen()<60;
                });
                check((boolean)nativeBool.invoke(handle,"pause") && (boolean)nativeBool.invoke(handle,"mute"));
                SwingUtilities.invokeAndWait(()->actual.setSize(960,650));
                await(()->{
                    var origin=actual.getLocationOnScreen();
                    var pixel=robot.getPixelColor(origin.x+actual.getWidth()/2,origin.y+actual.getHeight()/2);
                    return pixel.getRed()>150 && pixel.getBlue()<60;
                });
                var surface=new AtomicReference<SaltVideoSurface>();
                SwingUtilities.invokeAndWait(()->surface.set(video.surface(renderer,actual,()->{})));
                check(surface.get()!=null);
                SwingUtilities.invokeAndWait(()->surface.get().fail(new IllegalStateException("Synthetic draw failure")));
                await(()->!video.view().requested() && video.view().player()==null);
                check(Boolean.FALSE.equals(transportVisible.invoke(nativeTransport)));
                await(()->{try{return Boolean.TRUE.equals(captionActive.invoke(hitTest));}catch(Exception error){throw new AssertionError(error);}});
                check(toasts.size()==1 && uncaught.get()==null);
                SwingUtilities.invokeAndWait(()->video.disposeSurface(surface.get()));
            } finally {
                var actual=window.get();var origin=actual.getLocationOnScreen();
                javax.imageio.ImageIO.write(new java.awt.Robot().createScreenCapture(new java.awt.Rectangle(origin.x,origin.y,
                        actual.getWidth(),actual.getHeight())),"PNG",output.resolve("native-window-final.png").toFile());
                SwingUtilities.invokeAndWait(()->window.get().dispose());
            }
            check(Boolean.FALSE.equals(captionActive.invoke(hitTest)));
            } else {
                System.out.println("SKIP: interactive video window, screen capture and Robot input (explicit local opt-in required)");
                // Exercise the same failed-player cleanup without constructing a desktop surface.
                Method failed=SaltVideoBindings.class.getDeclaredMethod("failed",long.class);failed.setAccessible(true);
                SwingUtilities.invokeAndWait(()->{
                    try{failed.invoke(video,first);}catch(Exception failure){throw new AssertionError(failure);}
                });
                check(!video.view().requested() && video.view().player()==null && toasts.size()==1);
            }
            SwingUtilities.invokeAndWait(video::toggle);
            check(!video.view().requested() && video.view().player()==null);
            current.invoke(null,owned);await(()->video.view().available());
            long second=ticket.getLong(video);
            SwingUtilities.invokeAndWait(()->{
                try{start.invoke(video,second,null,clip);}catch(Exception failure){throw new AssertionError(failure);}
            });
            await(()->video.view().player()!=null && !video.view().loading());
            current.invoke(null,profile.mediaFactory().create("next","Next","","","",output.resolve("next.mp3").toString()));
            await(()->video.view().player()==null && !video.view().requested());
            }finally {stream.close();nativeSurface.close();}
        } finally {
            current.invoke(null, original);
            if (originalProgress != null) updateProgress.invoke(null, originalProgress);
            setPlaying.invoke(null, originalPlaying);
        }
        SwingUtilities.invokeAndWait(()->{});
        check(hooks.removed==hooks.installed && uncaught.get()==null);
        System.out.println("PASS: "+checks+" playback video hook, native bottom controls, pointer recovery, caption render, selection and disposal checks; "+output);
    }
}
