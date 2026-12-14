package io.github.yghfv.saltneri.plugin.ui;

import androidx.compose.runtime.*;
import androidx.compose.ui.ImageComposeScene;
import androidx.compose.ui.semantics.*;
import androidx.compose.ui.unit.*;
import com.xuncorp.spw.workshop.api.config.*;
import com.xuncorp.voxzen.ui.navigation.Navigator;
import com.xuncorp.voxzen.ui.navigation.ScreenRoute;
import io.github.yghfv.saltneri.plugin.library.*;
import java.lang.reflect.*;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.atomic.*;
import javax.swing.SwingUtilities;
import kotlin.Unit;
import kotlin.jvm.functions.*;
import kotlinx.coroutines.Dispatchers;
import static io.github.yghfv.saltneri.plugin.ui.HeaderSearchRenderTest.*;

/** Real secondary-page header/switches/navigation with in-memory configuration only. */
public final class NavigationUiRenderTest {
    private static int checks;
    private static void check(boolean ok) {checks++;if(!ok)throw new AssertionError("Navigation UI "+checks);}
    private static final class Config implements ConfigHelper {
        final Map<String,Object> values=new HashMap<>();boolean fail;int saves;
        @SuppressWarnings("unchecked") public <T>T get(String key,T fallback) {return (T)values.getOrDefault(key,fallback);}
        public void set(String key,Object value) {values.put(key,value);}
        public boolean save() {saves++;return !fail;}
        public boolean reload() {return true;}
        public Path getConfigPath() {return Path.of("fixture-only.json");}
    }
    static Object navigator() throws Exception {
        Constructor<?> wrapper=Class.forName("com.xuncorp.voxzen.ui.component.PlayerSheetState").getConstructors()[0];
        Constructor<?> state=wrapper.getParameterTypes()[0].getConstructors()[0];
        Object sheet=wrapper.newInstance(state.newInstance(state.getParameterTypes()[0].getEnumConstants()[0],DensityKt.Density(1f,1f),
                new androidx.compose.animation.core.TweenSpec<Float>(0,0,androidx.compose.animation.core.EasingKt.getLinearEasing()),
                (Function1<Object,Boolean>)v->true));
        Object track=Class.forName("com.xuncorp.voxzen.ui.navigation.ScreenRoute$Track").getField("INSTANCE").get(null);
        var stack=new androidx.navigation3.runtime.NavBackStack<androidx.navigation3.runtime.NavKey>();
        stack.add((androidx.navigation3.runtime.NavKey)track);
        return Class.forName("com.xuncorp.voxzen.ui.navigation.Navigator").getConstructors()[0].newInstance(track,Set.of(track),stack,sheet);
    }
    private static final String CAPTION="\u8bbe\u7f6e\u5165\u53e3\u59cb\u7ec8\u4fdd\u7559\uff0c\u5176\u4ed6\u6309\u94ae\u53ef\u81ea\u7531\u663e\u9690\u3002";
    private static void invoke(Method method,Object... args) {
        try {method.invoke(null,args);}
        catch(ReflectiveOperationException failure) {throw new AssertionError(failure);}
    }
    private static java.awt.image.BufferedImage pixels(ImageComposeScene scene,String name) throws Exception {
        try(var image=scene.render(System.nanoTime());var data=image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG,100,0)) {
            String directory=System.getProperty("salt.test.renderDir");
            if(directory!=null) {Files.createDirectories(Path.of(directory));Files.write(Path.of(directory,name+".png"),data.getBytes());}
            return javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(data.getBytes()));
        }
    }
    static void choiceClick(ImageComposeScene scene,String label) throws Exception {
        var selected=choiceNode(scene,label);
        check(selected!=null);check(Boolean.TRUE.equals(selected.getConfig().get(SemanticsActions.INSTANCE.getOnClick()).getAction().invoke()));render(scene);
    }
    private static SemanticsNode choiceNode(ImageComposeScene scene,String label) {
        var text=SemanticsProperties.INSTANCE.getText();var click=SemanticsActions.INSTANCE.getOnClick();
        SemanticsNode selected=null;
        for(var owner:scene.getSemanticsOwners()) {
            var queue=new ArrayDeque<SemanticsNode>();queue.add(owner.getRootSemanticsNode());
            while(!queue.isEmpty()) {
                var node=queue.removeFirst();var config=node.getConfig();
                boolean popup=false;
                for(var ancestor=node;ancestor!=null;ancestor=ancestor.getParent())
                    if(ancestor.getConfig().contains(SemanticsProperties.INSTANCE.getIsPopup())){popup=true;break;}
                if(popup && config.contains(text) && config.get(text).stream().anyMatch(t->t.getText().equals(label)) && config.contains(click)){selected=node;break;}
                queue.addAll(node.getChildren());
            }
            if(selected!=null)break;
        }
        return selected;
    }
    private static void anchoredChoice(ImageComposeScene scene,String title) throws Exception {
        var row=find(scene,title,SemanticsActions.INSTANCE.getOnClick()).getBoundsInWindow();
        click(scene,title);
        var option=choiceNode(scene,"直连（绕过代理）");
        check(option!=null);
        var menu=option.getBoundsInWindow();
        if(Math.abs(menu.getRight()-row.getRight())>20 || menu.getTop()<row.getBottom()-2
                || menu.getTop()>row.getBottom()+20)
            throw new AssertionError("Choice menu does not follow "+title+": row="+row+", popup="+menu);
        checks++;
        pixels(scene,"proxy-menu-"+title);
    }
    private static void popupPlacement() throws Exception {
        Object provider=Class.forName("io.github.yghfv.saltneri.plugin.ui.SettingPopupPositionProvider").getConstructor().newInstance();
        Method position=Arrays.stream(provider.getClass().getMethods()).filter(m->m.getName().startsWith("calculatePosition-")).findFirst().orElseThrow();
        // Normal row, bottom row, narrow window, offscreen anchor and oversized menu.
        int[][] fixtures={{16,104,884,165,900,1100,200,80,684,165},
                {16,940,884,1001,900,1100,200,180,684,760},
                {16,104,204,165,220,500,200,80,4,165},
                {-100,-80,120,-20,300,400,200,80,0,0},
                {16,100,200,160,220,200,400,300,0,0}};
        for(float density:new float[]{1f,1.5f,2f})for(var sample:fixtures) {
            int[] p=Arrays.stream(sample).map(v->Math.round(v*density)).toArray();
            Object bounds=new IntRect(p[0],p[1],p[2],p[3]);
            long window=IntSizeKt.IntSize(p[4],p[5]),menu=IntSizeKt.IntSize(p[6],p[7]);
            check(position.invoke(provider,bounds,window,LayoutDirection.Ltr,menu)
                    .equals(IntOffsetKt.IntOffset(p[8],p[9])));
        }
        check(position.invoke(provider,new IntRect(16,104,884,165),IntSizeKt.IntSize(900,1100),
                LayoutDirection.Rtl,IntSizeKt.IntSize(200,80)).equals(IntOffsetKt.IntOffset(16,165)));
    }
    @SuppressWarnings("unchecked")
    private static void secondaryPages(SaltNativeUi ui,Object nav,List<Object> stack,Function3<Object,Composer,Integer,Object> cached,
                                       ProvidableCompositionLocal<Object> local,Config config) throws Exception {
        var provided=new ArrayList<ProvidedValue<?>>(Arrays.asList(Host120Composition.values()));
        provided.add(local.provides(nav));
        var values=provided.toArray(ProvidedValue[]::new);
        var changes=new AtomicInteger();ui.settingsChanged(c->changes.incrementAndGet());
        for(var page:List.of(SettingsCatalog.Page.AUTO_SOURCE,SettingsCatalog.Page.QUALITY,SettingsCatalog.Page.HOME,SettingsCatalog.Page.PROXY,SettingsCatalog.Page.PLAY_HISTORY)) {
            ui.openConfiguration(page);SwingUtilities.invokeAndWait(()->{});
            check(ui.settingsPageKind(stack.getLast())==page);
            SwingUtilities.invokeAndWait(()->{
                var scene=new ImageComposeScene(900,1100,DensityKt.Density(1f,1f),LayoutDirection.Ltr,Dispatchers.getUnconfined(),(c,f)->{
                    CompositionLocalKt.CompositionLocalProvider(values,(composer,flags)->{cached.invoke(stack.getLast(),composer,flags);return Unit.INSTANCE;},c,0);
                    return Unit.INSTANCE;
                });
                try {
                    render(scene);
                    if(page==SettingsCatalog.Page.AUTO_SOURCE) {
                        for(var setting:ui.settingsItems(page)) {
                            check(find(scene,setting.title(),SemanticsProperties.INSTANCE.getToggleableState())!=null);
                            click(scene,setting.title());check(config.get(setting.key(),false));
                        }
                        check(!config.values.containsKey("bili.autoSourceSwitch"));
                        var setting=ui.settingsItems(page).getFirst();config.fail=true;int changed=changes.get();
                        click(scene,setting.title());check(config.get(setting.key(),false) && changes.get()==changed);config.fail=false;
                    } else if(page==SettingsCatalog.Page.PLAY_HISTORY) {
                        var switches=ui.settingsItems(page).stream().filter(setting->setting.type().equals("switch")).toList();
                        check(switches.size()==2);
                        for(var setting:switches) {
                            check(Boolean.FALSE.equals(ui.settingValue(setting)));
                            check(find(scene,setting.title(),SemanticsProperties.INSTANCE.getToggleableState())!=null);
                            click(scene,setting.title());check(config.get(setting.key(),false));
                            for(var other:switches)if(other!=setting)check(Boolean.FALSE.equals(ui.settingValue(other)));
                            click(scene,setting.title());check(!config.get(setting.key(),true));
                        }
                    } else if(page==SettingsCatalog.Page.PROXY) {
                        var sources=ui.settingsItems(page).stream().filter(s->s.type().equals("list")).toList();
                        check(sources.size()==5);
                        for(var setting:sources) {
                            check(ui.settingValue(setting).equals("direct"));
                            check(find(scene,setting.title(),SemanticsActions.INSTANCE.getOnClick())!=null);
                        }
                        for(var setting:sources) {
                            anchoredChoice(scene,setting.title());choiceClick(scene,"TUN 兼容直连");
                            check(config.get(setting.key(),"").equals("tun"));
                            for(var other:sources)if(other!=setting)check(ui.settingValue(other).equals("direct"));
                            anchoredChoice(scene,setting.title());choiceClick(scene,"使用系统代理");
                            check(config.get(setting.key(),"").equals("system"));
                            for(var other:sources)if(other!=setting)check(ui.settingValue(other).equals("direct"));
                            anchoredChoice(scene,setting.title());choiceClick(scene,"直连（绕过代理）");
                            check(config.get(setting.key(),"").equals("direct"));
                        }
                    } else {
                        var setting=page==SettingsCatalog.Page.QUALITY?ui.settingsItems(page).stream()
                                .filter(item->item.key().equals("bili.quality")).findFirst().orElseThrow():ui.settingsItems(page).getFirst();
                        click(scene,setting.title());
                        var label=page==SettingsCatalog.Page.QUALITY?"Hi-Res":"酷狗音乐";
                        check(find(scene,label,SemanticsActions.INSTANCE.getOnClick())!=null);
                        choiceClick(scene,label);
                        Object saved=config.get(setting.key(),"");
                        if(!saved.equals(page==SettingsCatalog.Page.QUALITY?"hires":"KUGOU"))throw new AssertionError("Choice not saved: "+setting.key()+"="+saved);
                        checks++;
                        check(find(scene,label,SemanticsActions.INSTANCE.getGetTextLayoutResult())!=null);
                        var invalid=new Object();check(!ui.changeSetting(setting,invalid));
                        if(page==SettingsCatalog.Page.QUALITY) {
                            var resolution=ui.settingsItems(page).stream().filter(item->item.key().equals("video.resolution")).findFirst().orElseThrow();
                            check(ui.settingValue(resolution).equals("1080"));
                            click(scene,resolution.title());choiceClick(scene,"720p");
                            check(config.get("video.resolution","").equals("720") && ui.settingValue(resolution).equals("720"));
                        }
                    }
                    pixels(scene,"settings-"+page.id());ui.settingsBack();check(!ui.settingsPage(stack.getLast()));
                } catch(Exception failure){throw new AssertionError(failure);}
                finally {scene.close();}
            });
        }
        check(changes.get()==26);
        ui.homePlaylistChoices(List.of(new io.github.yghfv.saltneri.plugin.host.SaltPlaylistGateway.Choice("91","Fixture local playlist",new Object())));
        var home=ui.settingsItems(SettingsCatalog.Page.HOME).getFirst();
        check(home.entries().contains("歌单 · Fixture local playlist") && home.values().contains("playlist:91"));
        check(ui.changeSetting(home,"playlist:91") && config.get("ui.home","").equals("playlist:91"));
        check(home.label("bad").equals("恢复上次"));
    }
    @SuppressWarnings("unchecked")
    private static void styleParity(SaltNativeUi ui,Object nav,Object route,Function3<Object,Composer,Integer,Object> cached,
                                    ProvidableCompositionLocal<Object> local) throws Exception {
        var theme=Class.forName("com.moriafly.salt.ui.SaltThemeKt").getMethod("ChangeSaltThemeIsDark",boolean.class,Function2.class,Composer.class,int.class);
        var screen=Class.forName("androidx.compose.ui.\u062b").getMethod("\u037f",
                androidx.compose.ui.Modifier.class,Function2.class,String.class,String.class,Function2.class,Function4.class,
                Class.forName("com.moriafly.salt.ui.screen.BasicScreenStyle"),Function4.class,Composer.class,int.class,int.class);
        var caption=Class.forName("com.moriafly.salt.ui.ItemOuterKt").getMethod("ItemOuterTitle",String.class,androidx.compose.ui.Modifier.class,Composer.class,int.class,int.class);
        var column=Class.forName("com.moriafly.salt.ui.RoundedColumnKt").getMethod("RoundedColumn-cf5BqRc",androidx.compose.ui.Modifier.class,
                androidx.compose.foundation.layout.PaddingValues.class,long.class,Function3.class,Composer.class,int.class,int.class);
        var lazy=Arrays.stream(androidx.compose.foundation.lazy.LazyDslKt.class.getMethods())
                .filter(m->m.getName().equals("LazyColumn") && m.getParameterCount()==13).findFirst().orElseThrow();
        Function2<Composer,Integer,Unit> back=(c,f)->{ui.secondaryBack(()->{ui.settingsBack();return Unit.INSTANCE;},androidx.compose.ui.Modifier.Companion,c);return Unit.INSTANCE;};
        Function3<androidx.compose.foundation.layout.ColumnScope,Composer,Integer,Unit> switches=(scope,c,f)->{
            for(String button:SidebarPolicy.BUTTONS)if(!button.equals("Settings"))ui.sidebarSwitch(button,ui.sidebarVisible(button),c);
            return Unit.INSTANCE;
        };
        Function4<androidx.compose.foundation.layout.BoxScope,androidx.compose.foundation.layout.PaddingValues,Composer,Integer,Unit> body=(scope,insets,c,f)->{
            Function1<androidx.compose.foundation.lazy.LazyListScope,Unit> items=list->{
                list.item(null,null,(item,composer,flags)->{invoke(caption,CAPTION,null,composer,0,2);return Unit.INSTANCE;});
                list.item(null,null,(item,composer,flags)->{
                    Function3<androidx.compose.foundation.layout.ColumnScope,Composer,Integer,Unit> controls=(s,c2,f2)->{
                        for(var setting:ui.settingsItems(SettingsCatalog.Page.SIDEBAR)) {
                            if(setting.key().equals("ui.hiddenSidebar") && !ui.sidebarOptimized())continue;
                            if(setting.type().equals("switch"))ui.settingSwitch(setting,c2);
                            else ui.settingAction(setting,()->{ui.repairSidebarSetting();return Unit.INSTANCE;},c2);
                        }
                        return Unit.INSTANCE;
                    };
                    invoke(column,null,null,0L,controls,composer,0,7);return Unit.INSTANCE;
                });
                list.item(null,null,(item,composer,flags)->{invoke(column,null,null,0L,switches,composer,0,7);return Unit.INSTANCE;});
                return Unit.INSTANCE;
            };
            invoke(lazy,androidx.compose.foundation.layout.SizeKt.fillMaxSize(androidx.compose.ui.Modifier.Companion,1f),
                    null,insets,false,null,null,null,false,null,items,c,0,506);
            return Unit.INSTANCE;
        };
        for(var dimensions:new int[][]{{1280,900,100},{520,950,100},{1140,1500,150},{520,420,100}}) {
            int width=dimensions[0],height=dimensions[1];float density=dimensions[2]/100f;
            for(boolean dark:new boolean[]{false,true}) {
                var scenes=new ArrayList<ImageComposeScene>();
                String name=width+"x"+height+"-"+(dark?"dark":"light");
                try {
                    for(boolean reference:new boolean[]{false,true}) {
                        scenes.add(new ImageComposeScene(width,height,DensityKt.Density(density,1f),LayoutDirection.Ltr,Dispatchers.getUnconfined(),(c,f)->{
                            Function2<Composer,Integer,Unit> content=(composer,flags)->{
                                if(reference)invoke(screen,null,back,"\u4fa7\u680f\u7ba1\u7406",null,null,null,null,body,composer,0,121);
                                else cached.invoke(route,composer,flags);
                                return Unit.INSTANCE;
                            };
                            CompositionLocalKt.CompositionLocalProvider(new ProvidedValue[]{local.provides(nav)},(composer,flags)->{
                                invoke(theme,dark,content,composer,0);return Unit.INSTANCE;
                            },c,0);return Unit.INSTANCE;
                        }));
                    }
                    for(var scene:scenes)render(scene);
                    var actual=scenes.get(0);var expected=scenes.get(1);
                    var a=pixels(actual,name+"-sidebar");var b=pixels(expected,name+"-native");
                    int different=0;
                    for(int y=0;y<height;y++)for(int x=0;x<width;x++)if(a.getRGB(x,y)!=b.getRGB(x,y))different++;
                    if(different>width*height/1000)throw new AssertionError("Native settings style mismatch "+name+": "+different+" pixels");
                    checks++;
                    var label=find(actual,CAPTION,SemanticsActions.INSTANCE.getGetTextLayoutResult());
                    var nativeLabel=find(expected,CAPTION,SemanticsActions.INSTANCE.getGetTextLayoutResult());
                    check(label!=null && nativeLabel!=null && label.getBoundsInRoot().equals(nativeLabel.getBoundsInRoot()));
                    // Check outside the native settings card, whose height grows with platform rows.
                    if(height>420)check((a.getRGB(width-2,height-2)>>>24)==0 && (b.getRGB(width-2,height-2)>>>24)==0);
                    if(height==420) {
                        var scroll=find(actual,null,SemanticsActions.INSTANCE.getScrollBy());
                        check(scroll!=null);
                        check(Boolean.TRUE.equals(scroll.getConfig().get(SemanticsActions.INSTANCE.getScrollBy()).getAction().invoke(0f,10000f)));
                        render(actual);
                        var last=find(actual,io.github.yghfv.saltneri.plugin.auth.AccountPlatform.values()[
                                io.github.yghfv.saltneri.plugin.auth.AccountPlatform.values().length-1].label(),SemanticsProperties.INSTANCE.getToggleableState());
                        check(last!=null && last.getBoundsInRoot().getBottom()<=height);
                        var title=find(actual,"\u4fa7\u680f\u7ba1\u7406",SemanticsActions.INSTANCE.getGetTextLayoutResult());
                        check(title!=null && title.getBoundsInRoot().getTop()<56*density);
                    }
                } finally {for(var scene:scenes)scene.close();}
            }
        }
    }
    @SuppressWarnings("unchecked")
    private static void startupHome(SaltNativeUi ui, Config config, Navigator nav, String home,
                                    boolean playlistExists, boolean navigateWhileWaiting) throws Exception {
        config.set("ui.home",home);
        var preferences = new NavigationPreferences(config);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var rendered = new ArrayList<Object>();
        var local = com.xuncorp.voxzen.ui.navigation.AppNavigationKt.getLocalNavigator();
        List<?> stack = nav.getNavBackStack();
        Class<?> singleton = Class.forName(StartupHomeNavigation.SINGLETON);
        var slot = (Function3<Object,Composer,Integer,Object>)singleton.getMethod(StartupHomeNavigation.GETTER)
                .invoke(singleton.getField("INSTANCE").get(null));
        var block = slot.getClass().getDeclaredField("_block");
        block.setAccessible(true);
        Object original = block.get(slot);
        Method update = slot.getClass().getMethod("update",Object.class);
        Function3<Object,Composer,Integer,Unit> display = (scope,composer,flags) -> {
            rendered.add(stack.getLast());
            return Unit.INSTANCE;
        };
        update.invoke(slot,display);
        var scene = new AtomicReference<ImageComposeScene>();
        try (var startup = new StartupHomeNavigation(ui.getClass().getClassLoader(), () -> true, id -> {
            if (SwingUtilities.isEventDispatchThread()) throw new AssertionError("Playlist lookup on EDT");
            entered.countDown();
            try { return release.await(5,java.util.concurrent.TimeUnit.SECONDS) && playlistExists; }
            catch (InterruptedException e) { throw new AssertionError(e); }
        })) {
            SwingUtilities.invokeAndWait(()->{
                scene.set(new ImageComposeScene(64,64,DensityKt.Density(1f,1f),LayoutDirection.Ltr,Dispatchers.getUnconfined(),(c,f)->{
                    CompositionLocalKt.CompositionLocalProvider(new ProvidedValue[]{local.provides(nav)},(cc,ff)->{
                        slot.invoke(Unit.INSTANCE,cc,ff);
                        return Unit.INSTANCE;
                    },c,0);
                    return Unit.INSTANCE;
                }));
                try(var image=scene.get().render(System.nanoTime())) { check(rendered.isEmpty()); }
            });
            startup.configure(preferences);
            if(home.startsWith("playlist:")) check(entered.await(2,java.util.concurrent.TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(()->{
                try(var image=scene.get().render(System.nanoTime())) { check(rendered.isEmpty()); }
                if(navigateWhileWaiting)nav.navigate(ScreenRoute.Settings.INSTANCE);
                startup.pagesReady(ui);
            });
            release.countDown();
            Object expected = navigateWhileWaiting ? ScreenRoute.Settings.INSTANCE :
                    home.startsWith("playlist:") ? (playlistExists ? new ScreenRoute.PlaylistContent(home.substring(9)) : ScreenRoute.Track.INSTANCE)
                    : new ScreenRoute.ModConfigContent(SaltNativeUi.PLUGIN_ID + "/native/BILIBILI");
            SwingUtilities.invokeAndWait(()->{
                try { render(scene.get()); }
                catch(Exception e){throw new AssertionError(e);}
                check(!rendered.isEmpty() && rendered.stream().allMatch(expected::equals));
                check(stack.getLast().equals(expected) && stack.size()==(navigateWhileWaiting?2:1));
            });
            if (expected instanceof ScreenRoute.ModConfigContent) check(config.get("ui.lastPage","").equals("BILIBILI"));
        } finally {
            release.countDown();
            SwingUtilities.invokeAndWait(()->{ if(scene.get()!=null)scene.get().close(); });
            update.invoke(slot,original);
        }
    }
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        popupPlacement();
        var config=new Config();
        var manager=(ConfigManager)Proxy.newProxyInstance(ConfigManager.class.getClassLoader(),new Class<?>[]{ConfigManager.class},(p,m,a)->{
            if(m.getName().equals("getConfig"))return config;
            if(m.getName().contains("ConfigChangeListener"))return null;
            throw new AssertionError(m);
        });
        var permitted=new AtomicBoolean(true);
        try(var player=new OnlinePlaybackController(p->null,permitted::get,()->false,(a,s)->{throw new AssertionError("Playback");});
            var library=new LibraryController(p->null,permitted::get,t->{throw new AssertionError("Playback");},()->{});
            var ui=new SaltNativeUi(NavigationUiRenderTest.class.getClassLoader(),new NativePageRenderTest.Hooks(),
                    new NativeDesk(library,player,p->null,(p,a)->{},permitted::get),permitted::get)) {
            Object nav=navigator();var stack=(List<Object>)nav.getClass().getMethod("getNavBackStack").invoke(nav);
            var field=SaltNativeUi.class.getDeclaredField("navigator");field.setAccessible(true);field.set(ui,nav);
            ui.configuration(manager);
            startupHome(ui,config,(Navigator)nav,"BILIBILI",false,false);
            startupHome(ui,config,(Navigator)navigator(),"restore",false,false);
            startupHome(ui,config,(Navigator)navigator(),"playlist:exists",true,false);
            startupHome(ui,config,(Navigator)navigator(),"playlist:removed",false,false);
            startupHome(ui,config,(Navigator)navigator(),"playlist:changed",true,true);
            check(ui.platform(stack.getLast())==io.github.yghfv.saltneri.plugin.auth.AccountPlatform.BILIBILI);
            ui.openSidebarConfiguration();SwingUtilities.invokeAndWait(()->{});
            check(ui.settingsPage(stack.getLast()));
            var local=(ProvidableCompositionLocal<Object>)Class.forName("com.xuncorp.voxzen.ui.navigation.AppNavigationKt").getMethod("getLocalNavigator").invoke(null);
            var singleton=Class.forName(SaltPageContentBinding.SINGLETON);
            var cached=(Function3<Object,Composer,Integer,Object>)singleton.getMethod(SaltPageContentBinding.GETTER).invoke(singleton.getField("INSTANCE").get(null));
            SwingUtilities.invokeAndWait(()->{
                var scene=new ImageComposeScene(760,1000,DensityKt.Density(1f,1f),LayoutDirection.Ltr,Dispatchers.getUnconfined(),(c,f)->{
                    CompositionLocalKt.CompositionLocalProvider(new ProvidedValue[]{local.provides(nav)},(composer,flags)->{
                        cached.invoke(stack.getLast(),composer,flags);return Unit.INSTANCE;
                    },c,0);return Unit.INSTANCE;
                });
                try {
                    render(scene);
                    pixels(scene,"sidebar-before-scroll");
                    check(find(scene,"\u4fa7\u680f\u7ba1\u7406",null)!=null);
                    check(find(scene,"修复侧栏入口",SemanticsActions.INSTANCE.getOnClick())!=null);
                    var scroll=find(scene,null,SemanticsActions.INSTANCE.getScrollBy());
                    check(scroll!=null && Boolean.TRUE.equals(scroll.getConfig().get(SemanticsActions.INSTANCE.getScrollBy()).getAction().invoke(0f,10000f)));
                    render(scene);
                    pixels(scene,"sidebar-after-scroll");
                    check(find(scene,"Bilibili",SemanticsProperties.INSTANCE.getToggleableState())!=null);
                    check(find(scene,"ui.sidebar.Settings",SemanticsProperties.INSTANCE.getToggleableState())==null);
                    click(scene,"Bilibili");check(config.get("ui.sidebar.BILIBILI",true)==false && !ui.sidebarVisible("BILIBILI"));
                    config.fail=true;click(scene,"Bilibili");
                    check(config.get("ui.sidebar.BILIBILI",true)==false && !ui.sidebarVisible("BILIBILI"));
                    config.fail=false;click(scene,"Bilibili");check(ui.sidebarVisible("BILIBILI"));
                    ui.settingsBack();check(!ui.settingsPage(stack.getLast()));
                }catch(Exception failure){throw new AssertionError(failure);}
                finally {scene.close();}
            });
            ui.openSidebarConfiguration();SwingUtilities.invokeAndWait(()->{});
            SwingUtilities.invokeAndWait(()->{
                try {styleParity(ui,nav,stack.getLast(),cached,local);}
                catch(Exception failure) {throw new AssertionError(failure);}
            });
            ui.settingsBack();
            secondaryPages(ui,nav,stack,cached,local,config);
            permitted.set(false);check(!ui.settingsPage(stack.getLast()));
        }
        System.out.println("PASS: "+checks+" startup/settings/native switch/failed-save/back/light-dark-DPI-native-style/scroll render checks; no installed config");
    }
}
