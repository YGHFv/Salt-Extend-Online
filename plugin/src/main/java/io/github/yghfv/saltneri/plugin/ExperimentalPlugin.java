package io.github.yghfv.saltneri.plugin;

import com.xuncorp.spw.workshop.api.PluginContext;
import com.xuncorp.spw.workshop.api.PluginPermission;
import com.xuncorp.spw.workshop.api.SpwPlugin;
import com.xuncorp.spw.workshop.api.WorkshopApi;
import com.xuncorp.spw.workshop.api.config.ConfigHelper;
import com.xuncorp.spw.workshop.api.config.ConfigManager;
import io.github.yghfv.saltneri.plugin.bilibili.BiliAudioSelector;
import io.github.yghfv.saltneri.plugin.bilibili.BiliResolutionController;
import io.github.yghfv.saltneri.plugin.bilibili.BiliTarget;
import io.github.yghfv.saltneri.plugin.netease.NeteaseClient;
import io.github.yghfv.saltneri.plugin.netease.NeteaseResolutionController;
import io.github.yghfv.saltneri.plugin.netease.NeteaseTarget;
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import io.github.yghfv.saltneri.plugin.auth.AccountLoginController;
import io.github.yghfv.saltneri.plugin.auth.EncryptedAccountStore;
import io.github.yghfv.saltneri.plugin.ui.NativeDesk;
import io.github.yghfv.saltneri.plugin.ui.SaltNativeUi;
import io.github.yghfv.saltneri.plugin.ui.StartupHomeNavigation;
import io.github.yghfv.saltneri.plugin.host.Salt1193DiagnosticRuntime;
import io.github.yghfv.saltneri.plugin.host.Salt1193Probe;
import io.github.yghfv.saltneri.plugin.host.SaltPlaylistGateway;
import io.github.yghfv.saltneri.plugin.host.SaltPowerSaving;
import io.github.yghfv.saltneri.plugin.library.*;
import io.github.yghfv.saltneri.plugin.auth.AccountCredentials;
import io.github.yghfv.saltneri.plugin.transport.MediaLease;
import io.github.yghfv.saltneri.plugin.diagnostics.DiagnosticExport;
import io.github.yghfv.saltneri.plugin.diagnostics.DiagnosticExport.Flag;
import io.github.yghfv.saltneri.plugin.diagnostics.DiagnosticExport.Counter;
import java.io.IOException;
import java.util.function.Consumer;

/** Separate opt-in artifact. Native UI hooks do not start network requests or playback. */
public final class ExperimentalPlugin extends SpwPlugin {
    private static volatile ExperimentalPlugin active;
    private volatile Salt1193Probe.Result profile;
    private volatile String status = "Experimental plugin disabled.";
    private volatile Salt1193DiagnosticRuntime runtime;
    private volatile boolean adapterInitializing;
    private volatile long adapterAttempts;
    private volatile OnlinePlaybackController.DiagnosticFailureDetail adapterFailure=OnlinePlaybackController.DiagnosticFailureDetail.NONE;
    private volatile boolean stopped = true;
    private volatile Object generation;
    private io.github.yghfv.saltneri.plugin.host.DeferredPluginStartup startup;
    private volatile io.github.yghfv.saltneri.plugin.host.DeferredNativeActivation nativeActivation;
    private SaltPowerSaving powerSaving;
    private io.github.yghfv.saltneri.plugin.host.DeferredPluginStartup supportStartup;
    private boolean retiring;
    private volatile boolean supportReady;
    private volatile boolean startupReady;
    private volatile DiagnosticExport diagnosticExport;
    private volatile BiliResolutionController bili;
    private volatile NeteaseResolutionController netease;
    private ConfigManager configManager;
    private Consumer<ConfigHelper> configListener;
    private volatile AccountLoginController biliLogin, neteaseLogin, qqmusicLogin, appleMusicLogin, kugouLogin;
    private volatile OnlinePlaybackController online;
    private volatile LibraryController library;
    private volatile SaltNativeUi nativeUi;
    private StartupHomeNavigation startupHome;
    private volatile AccountPlatform warmingHome;
    private volatile io.github.yghfv.saltneri.plugin.ui.SaltVideoBindings playbackVideo;
    private String playbackVideoFailure = "";
    private NativeDesk desk;
    private volatile io.github.yghfv.saltneri.plugin.host.SavedTrackStore savedTracks;
    private SavedPlaylistController savedPlaylists;
    private PlatformPlaylistController platformPlaylists;
    private java.util.concurrent.ScheduledExecutorService savedRestore;
    private io.github.yghfv.saltneri.plugin.host.SavedPlaybackRecovery savedRecovery;
    private io.github.yghfv.saltneri.plugin.host.SavedStartupPreparation startupPreparation;
    private io.github.yghfv.saltneri.plugin.host.WindowsMediaIdentity mediaIdentity;
    private volatile String mediaIdentityStatus="not registered";
    private volatile PlaybackSettings settings=PlaybackSettings.DEFAULT;
    private volatile boolean neteaseHistory, biliHistory;
    private io.github.yghfv.saltneri.plugin.ui.NavigationPreferences navigationPreferences;
    private void applySettings(ConfigHelper config) {
        io.github.yghfv.saltneri.plugin.net.SourceProxySettings.configure(key->config.get(key,""));
        PlaybackSettings previous=settings;
        var parsed=PlaybackSettings.parse(config.get("bili.quality","high"),config.get("netease.quality","standard"),config.get("cache.limitMiB","2048"),config.get("cover.mode","fit"));
        settings=new PlaybackSettings(parsed.bili(),parsed.netease(),parsed.cacheBytes(),parsed.coverMode(),config.get("netease.autoSourceSwitch",false),
                io.github.yghfv.saltneri.plugin.qqmusic.QqMusicClient.Quality.fromKey(config.get("qqmusic.quality","standard")),config.get("qqmusic.autoSourceSwitch",false),config.get("kugou.quality","128"),
                config.get("kugou.autoSourceSwitch",false),config.get("applemusic.autoSourceSwitch",false),
                io.github.yghfv.saltneri.plugin.video.VideoResolution.parse(config.get("video.resolution","1080")));
        neteaseHistory=config.get("netease.playHistorySync",false);
        biliHistory=config.get("bili.playHistorySync",false);
        Salt1193DiagnosticRuntime current=runtime;
        if(current!=null) {
            current.playHistory(neteaseHistory,biliHistory);
            current.cacheLimit(settings.cacheBytes());
        }
        var video=playbackVideo; if(video!=null)video.cacheLimit(settings.cacheBytes());
        LibraryController catalog=library; if(catalog!=null) catalog.pageLimit(CatalogPaging.parse(config.get("catalog.pageLimit","30")));
        SaltNativeUi ui=nativeUi; if(ui!=null) applySidebarSettings(ui,config);
        if(!previous.qualityKey().equals(settings.qualityKey())) {
            if(bili!=null)bili.invalidate("Playback preferences changed; prepare again explicitly.");
            if(netease!=null)netease.invalidate("Playback preferences changed; prepare again explicitly.");
            if(online!=null)online.invalidate("Playback preferences changed; prepare again explicitly.");
        }
    }
    private void applySidebarSettings(SaltNativeUi ui,ConfigHelper config) {
        var hidden=new java.util.HashSet<String>();
        for(String button:io.github.yghfv.saltneri.plugin.ui.SidebarPolicy.BUTTONS)
            if(!config.get("ui.sidebar."+button,true))hidden.add(button);
        ui.sidebarSettings(config.get("ui.sidebarOptimization",false),config.get("ui.hiddenSidebar",false),config.get("ui.hideSidebarToggle",false),hidden);
        ui.configuration(configManager);
        ui.settingsChanged(this::applySettings);
    }

    public ExperimentalPlugin(PluginContext context) { super(context); }

    @Override public synchronized void start() {
        if (!stopped) return;
        if(retiring)throw new IllegalStateException("Previous plugin generation still retiring");
        io.github.yghfv.saltneri.plugin.ui.NativeWindowCallbackRetention.capture();
        stopped = false;
        diagnosticExport = new DiagnosticExport(ExperimentalPlugin.class.getClassLoader());
        active = this;
        Object started = new Object(); generation = started;
        startupReady = false;
        supportReady = false;
        status = "Checking native UI capabilities; no network or queue changes.";
        installStartupHome(started);
        // Bounded bytecode registrations must precede the host's disk-queue restore.
        // It performs no persistence, network access, native audio work or AWT wait.
        ensureStartupPreparation();
        startup = new io.github.yghfv.saltneri.plugin.host.DeferredPluginStartup(this, () -> {
            if (generation != started || stopped) return;
            initialize(started);
            requestNativeActivation(started);
        }, failure -> {
            synchronized (this) {
                if (generation != started) return;
                closeStartupHome();
                status = "Plugin initialization failed (" + failure.getClass().getSimpleName() + "); restart Salt to retry.";
            }
        });
    }
    private void installStartupHome(Object owner) {
        if (startupHome != null || !granted()) return;
        try {
            startupHome = new StartupHomeNavigation(WorkshopApi.class.getClassLoader(), () -> generation == owner && granted());
            if (navigationPreferences != null) startupHome.configure(navigationPreferences);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            closeStartupHome();
        }
    }
    private void closeStartupHome() {
        if (startupHome != null) { startupHome.close(); startupHome = null; }
    }
    private void ensureStartupPreparation() {
        if(startupPreparation!=null || !"1.21.0".equals(getPluginContext().getSpwVersion()) || !granted())return;
        try {
            Object owner=generation;
            startupPreparation=new io.github.yghfv.saltneri.plugin.host.SavedStartupPreparation(
                    io.github.yghfv.saltneri.plugin.host.SavedStartupPreparation.defaultDirectory(),
                    io.github.yghfv.saltneri.plugin.host.SavedStartupPreparation.nativeHost(WorkshopApi.class.getClassLoader()),
                    io.github.yghfv.saltneri.plugin.host.Salt1193EngineLink.hooks(WorkshopApi.hookRegistrar()),
                    ()->generation==owner && granted());
        } catch(ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            status="Saved startup selection binding unavailable ("+unsupported.getClass().getSimpleName()+")";
        }
    }
    private void requestNativeActivation(Object started) {
        nativeActivation=new io.github.yghfv.saltneri.plugin.host.DeferredNativeActivation(this,
                ()->generation==started && !stopped,this::granted,
                ()->nativeUi!=null && nativeUi.available(),this::ensureNativeUi,snapshot->{
                    if(snapshot.phase()==io.github.yghfv.saltneri.plugin.host.DeferredNativeActivation.Phase.INSTALLING) {
                        status="正在后台安装模组界面，请稍候。";
                    } else if(snapshot.phase()==io.github.yghfv.saltneri.plugin.host.DeferredNativeActivation.Phase.WAITING_PERMISSION) {
                        closeStartupHome();
                        status="请在模组管理中授予 CLASS_TRANSFORM 权限，再重新启用模组。";
                        if(snapshot.attempts()==30)toast(status,WorkshopApi.Ui.ToastType.Warning);
                        if(nativeActivation!=null && nativeActivation.finished())startupReady=true;
                    } else if(snapshot.phase()==io.github.yghfv.saltneri.plugin.host.DeferredNativeActivation.Phase.READY) {
                        if (powerSaving == null) powerSaving = SaltPowerSaving.suspend(WorkshopApi.class.getClassLoader());
                        startupReady=true;
                        if(supportStartup==null) supportStartup=new io.github.yghfv.saltneri.plugin.host.DeferredPluginStartup(
                                this,()->{},()->initializeSupport(started),
                                failure->{supportReady=true;status="后台播放准备失败（"+failure.getClass().getSimpleName()+"），请导出诊断日志。";});
                    } else if(snapshot.phase()==io.github.yghfv.saltneri.plugin.host.DeferredNativeActivation.Phase.FAILED) {
                        closeStartupHome();
                        startupReady=true;
                        status="模组界面安装失败（"+snapshot.failure().name()+"），请导出诊断日志。";
                        toast(status,WorkshopApi.Ui.ToastType.Error);
                    }
                });
    }
    /** The startup worker holds the lifecycle monitor, so stop drains it before PF4J closes our loader. */
    private void initialize(Object started) {
        configManager = WorkshopApi.manager().createConfigManager();
        ConfigHelper initialConfig = configManager.getConfig();
        navigationPreferences=new io.github.yghfv.saltneri.plugin.ui.NavigationPreferences(initialConfig);
        if (startupHome != null) startupHome.configure(navigationPreferences);
        applySettings(initialConfig);
        EncryptedAccountStore accounts = new EncryptedAccountStore(configManager.getConfig().getConfigPath().getParent());
        biliLogin = new AccountLoginController(AccountPlatform.BILIBILI, this::granted, accounts, () -> accountChanged(AccountPlatform.BILIBILI));
        neteaseLogin = new AccountLoginController(AccountPlatform.NETEASE, this::granted, accounts, () -> accountChanged(AccountPlatform.NETEASE));
        qqmusicLogin = new AccountLoginController(AccountPlatform.QQMUSIC, this::granted, accounts, () -> accountChanged(AccountPlatform.QQMUSIC));
        appleMusicLogin = new AccountLoginController(AccountPlatform.APPLEMUSIC, this::granted, accounts, () -> accountChanged(AccountPlatform.APPLEMUSIC));
        kugouLogin = new AccountLoginController(AccountPlatform.KUGOU, this::granted, accounts, () -> accountChanged(AccountPlatform.KUGOU));
        bili = new BiliResolutionController(this::granted, () -> biliLogin == null ? null : biliLogin.credentials());
        netease = new NeteaseResolutionController(this::granted, () -> neteaseLogin == null ? null : neteaseLogin.credentials());
        online = new OnlinePlaybackController(this::credentials, this::granted, this::adapterArmed, new OnlinePlaybackController.Player() {
            public void play(OnlinePlaybackController.Audio audio, java.util.function.BooleanSupplier active) throws Exception {
                submit(audio, active, OnlinePlaybackController.QueueAction.PLAY);
            }
            public void insert(OnlinePlaybackController.Audio audio, java.util.function.BooleanSupplier active, OnlinePlaybackController.QueueAction action) throws Exception {
                submit(audio, active, action);
            }
            public boolean submitCached(OnlinePlaybackController.Target target,AccountCredentials account,java.util.function.BooleanSupplier active,
                                        OnlinePlaybackController.QueueAction action) throws Exception {
                Salt1193DiagnosticRuntime current=runtime;
                return current!=null && current.submitCached(target,account,active,action);
            }
            private void submit(OnlinePlaybackController.Audio audio, java.util.function.BooleanSupplier activeAccount, OnlinePlaybackController.QueueAction action) throws Exception {
            Salt1193DiagnosticRuntime current = runtime;
            if (current == null || current.isClosed()) throw new IllegalStateException("Arm the adapter first");
            current.submitOnline(audio,activeAccount,action);
            }
        },()->settings);
        OnlinePlaybackController startedOnline = online;
        library = new LibraryController(this::credentials, this::granted, startedOnline::prepare,
                () -> startedOnline.invalidate("\u5217\u8868\u5df2\u5207\u6362\uff0c\u8bf7\u9009\u62e9\u66f2\u76ee\u51c6\u5907\u97f3\u8f68\uff08\u672a\u64ad\u653e\uff09"));
        library.pageLimit(CatalogPaging.parse(initialConfig.get("catalog.pageLimit","30")));
        desk = new NativeDesk(library, online, platform -> login(platform).snapshot(), (platform, operation) -> {
            try { nativeAction(platform, operation); }
            catch (RuntimeException failure) { throw failure; }
            catch (Exception failure) { throw new IllegalStateException("Native action failed", failure); }
        }, () -> generation == started && granted());
        desk.cookieLogin((platform,cookie)->{
            synchronized(ExperimentalPlugin.this) {
                if(generation!=started || !granted())throw new java.util.concurrent.CancellationException();
                if(nativeUi!=null)nativeUi.cancelPendingLogin(platform);
                login(platform).startCookieLogin(cookie,true);
            }
        });
        desk.errorToast(text -> toast(text,WorkshopApi.Ui.ToastType.Error));
        platformPlaylists=new PlatformPlaylistController(new PlatformPlaylistGateway(),this::credentials,
                ()->generation==started && granted(),library::currentRow,library::playlistsChanged,
                text->toast(text,text.startsWith("已")?WorkshopApi.Ui.ToastType.Success:WorkshopApi.Ui.ToastType.Error));
        desk.platformPlaylists(platformPlaylists);
        desk.coverMode(()->settings.coverMode());
        desk.platformHome(navigationPreferences::platformHome);
        desk.preferences(new io.github.yghfv.saltneri.plugin.ui.CatalogPreferences(configManager.getConfig("catalog-ui.json")));
        desk.playlistPlayer(list -> startedOnline.playPlaylist(list, () -> {
            try { arm(); } catch(Exception failure) { throw new IllegalStateException("Adapter unavailable"); }
        }, (playlist,valid) -> {
            Salt1193DiagnosticRuntime current=runtime;
            if(current==null) throw new IllegalStateException("Adapter unavailable");
            current.playPlaylist(playlist,valid);
        }));
        configListener = config -> {
            applySettings(config);
            boolean remember = true;
            AccountLoginController a = biliLogin, b = neteaseLogin;
            if (a != null) a.setRememberEnabled(remember);
            if (b != null) b.setRememberEnabled(remember);
            if (qqmusicLogin != null) qqmusicLogin.setRememberEnabled(remember);
            if(kugouLogin!=null)kugouLogin.setRememberEnabled(remember);
        };
        configManager.addConfigChangeListener(configListener);
    }
    /** Slow persistence, playback bindings and shell registration cannot delay sidebar activation. */
    private void initializeSupport(Object started) {
        if(generation!=started || !granted())return;
        profile = Salt1193Probe.inspect(WorkshopApi.class.getClassLoader(),
                getPluginContext().getSpwVersion(), getPluginContext().getSpwChannel().name());
        SaltPlaylistGateway restoreGateway = null;
        try {
            var store=new io.github.yghfv.saltneri.plugin.host.SavedTrackStore(configManager.getConfig().getConfigPath().getParent().resolve("saved-online-tracks"));
            synchronized(this) {
                if(generation!=started || !granted()){store.close();return;}
                savedTracks=store;
            }
            var gateway=new SaltPlaylistGateway(WorkshopApi.class.getClassLoader());
            restoreGateway = gateway;
            savedPlaylists=new SavedPlaylistController(new SavedPlaylistController.Gateway() {
                public java.util.List<io.github.yghfv.saltneri.plugin.host.SaltPlaylistGateway.Choice> choices() throws Exception {return gateway.choices();}
                public void add(OnlinePlaybackController.Target target,Catalog.Item row,io.github.yghfv.saltneri.plugin.host.SaltPlaylistGateway.Choice choice,java.util.function.BooleanSupplier valid) throws Exception {
                    if(!valid.getAsBoolean()) throw new java.util.concurrent.CancellationException();
                    io.github.yghfv.saltneri.plugin.host.SavedTrackStore store;
                    synchronized(ExperimentalPlugin.this) {
                        if(generation!=started || !granted()) throw new java.util.concurrent.CancellationException();
                        store=savedTracks;
                    }
                    var entry=store.save(target,row);
                    synchronized(ExperimentalPlugin.this) {
                        if(generation!=started || !granted() || savedTracks!=store)throw new java.util.concurrent.CancellationException();
                        arm();
                    }
                    gateway.add(entry,choice,valid);
                }
            },()->generation==started && granted());
            desk.savedPlaylists(savedPlaylists);
        } catch(Exception failure) { status="Native saved playlists unavailable ("+failure.getClass().getSimpleName()+")"; }
        if(generation!=started || !granted())return;
        try { activateNativeFeatures(started); }
        catch(Exception | LinkageError failure) {status="Native playback support unavailable ("+failure.getClass().getSimpleName()+")";}
        if(generation!=started || !granted())return;
        supportReady=true;
        if(savedTracks!=null && !savedTracks.entries().isEmpty()) {
            synchronized(this) {
                if(generation!=started || !granted())return;
            savedRestore=java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"salt-online-playlist-restore");t.setDaemon(true);return t;});
            var attempts=new java.util.concurrent.atomic.AtomicInteger();
            savedRestore.scheduleWithFixedDelay(()->{
                synchronized(ExperimentalPlugin.this) {
                    if(generation!=started || stopped) return;
                    try { arm(); savedRestore.shutdown(); }
                    catch(Exception | LinkageError failure) {
                        if(attempts.incrementAndGet()>=60) {status="Saved playlist playback adapter unavailable; reopen the plugin page and retry.";savedRestore.shutdown();}
                    }
                }
            },0,1,java.util.concurrent.TimeUnit.SECONDS);
            }
            if (restoreGateway != null && profile.matched()) {
                try { restoreGateway.restoreMetadata(savedTracks, () -> generation == started && granted()); }
                catch (Exception | LinkageError failure) {
                    if (generation == started) status="Saved playlist metadata restore failed ("+failure.getClass().getSimpleName()+")";
                }
            }
        }
    }
    private void activateNativeFeatures(Object started) throws Exception {
        if(generation!=started || !granted())throw new SecurityException("Native activation no longer permitted");
        if(savedRecovery==null && savedTracks!=null && profile.matched()) try {
            savedRecovery=new io.github.yghfv.saltneri.plugin.host.SavedPlaybackRecovery(
                    io.github.yghfv.saltneri.plugin.host.SavedPlaybackRecovery.nativeHost(WorkshopApi.class.getClassLoader(),profile),
                    io.github.yghfv.saltneri.plugin.host.Salt1193EngineLink.hooks(WorkshopApi.hookRegistrar()),
                    ()->generation==started && granted(),savedTracks::owns,()->{
                        if(!adapterArmed()) try {arm();} catch(Exception failure) {throw new IllegalStateException("Playback adapter unavailable");}
                    });
        } catch(ReflectiveOperationException | RuntimeException failure) {status="Saved playback recovery unavailable";}
        if(generation!=started || !granted())return;
        ensurePlaybackVideo(started);
        supportReady=true;
        if(mediaIdentity==null) {
            try {
                mediaIdentity=io.github.yghfv.saltneri.plugin.host.WindowsMediaIdentity.install();
                mediaIdentityStatus=mediaIdentity==null?"not Windows":"Salt Player for Windows (Start Menu registered; restart for shell refresh)";
            }
            catch(RuntimeException | LinkageError failure) { mediaIdentityStatus="registration failed: "+failure.getClass().getSimpleName(); }
        }
    }

    private boolean granted() {
        return !stopped && WorkshopApi.manager().isPermissionGranted(PluginPermission.CLASS_TRANSFORM);
    }
    private void accountChanged(AccountPlatform platform) {
        OnlinePlaybackController player = online; if (player != null) player.accountChanged(platform);
        LibraryController browser = library; if (browser != null) browser.accountChanged(platform);
        if(browser!=null && warmingHome==platform && credentials(platform)!=null)
            browser.preloadHome(platform,navigationPreferences.platformHome(platform));
        Salt1193DiagnosticRuntime currentRuntime = runtime;
        if (currentRuntime != null) currentRuntime.revokePlatform(MediaLease.Platform.valueOf(platform.name()));
        if (platform == AccountPlatform.BILIBILI) {
            BiliResolutionController resolver = bili;
            if (resolver != null) resolver.invalidate("Bilibili account revision changed; old prepared resolution retired. Resolve explicitly again.");
        } else if(platform==AccountPlatform.NETEASE) {
            NeteaseResolutionController resolver = netease;
            if (resolver != null) resolver.invalidate("NetEase account revision changed; old prepared resolution retired. Resolve explicitly again.");
        }
    }
    private AccountLoginController login(AccountPlatform platform) { return switch(platform) {case BILIBILI -> biliLogin;case NETEASE -> neteaseLogin;case QQMUSIC -> qqmusicLogin;case APPLEMUSIC -> appleMusicLogin;case KUGOU -> kugouLogin;}; }
    private AccountCredentials credentials(AccountPlatform platform) { AccountLoginController controller = login(platform); return controller == null ? null : controller.credentials(); }
    private boolean adapterArmed() { Salt1193DiagnosticRuntime current = runtime; return current != null && !current.isClosed(); }
    private synchronized void ensureNativeUi() throws Exception {
        if (stopped || !granted()) throw new SecurityException("Experimental permission required");
        installStartupHome(generation);
        ensureStartupPreparation();
        if (nativeUi == null || !nativeUi.available()) {
            if(javax.swing.SwingUtilities.isEventDispatchThread()) {
                startupReady=false;
                if(nativeActivation!=null)nativeActivation.close();
                requestNativeActivation(generation);
                throw new IllegalStateException("Native UI repair scheduled in background");
            }
            if (nativeUi != null) nativeUi.close();
            Object owner = generation;
            AccountPlatform home=startupHome==null?null:navigationPreferences.initialPlatform();
            warmingHome=home;
            try {
                if(home!=null) {
                    login(home).restoreOnStartup(true);
                    var view=navigationPreferences.platformHome(home);
                    if(view==Catalog.View.DISCOVER || credentials(home)!=null)library.preloadHome(home,view);
                }
                for(var platform:AccountPlatform.values())if(platform!=home)login(platform).restoreOnStartup(true);
                nativeUi = new SaltNativeUi(WorkshopApi.class.getClassLoader(), WorkshopApi.hookRegistrar(), desk,
                        () -> generation == owner && granted());
            } finally {warmingHome=null;}
            if (startupHome != null) startupHome.pagesReady(nativeUi);
            applySidebarSettings(nativeUi,configManager.getConfig());
        }
        status = "Salt native UI installed; playback support prepares in background.";
    }
    private void ensurePlaybackVideo(Object owner) {
        if(playbackVideo==null && savedTracks!=null && generation==owner && granted()) {
            try {
                var video=new io.github.yghfv.saltneri.plugin.ui.SaltVideoBindings(WorkshopApi.class.getClassLoader(),
                        WorkshopApi.hookRegistrar(),()->generation==owner && granted(),
                        (id,path)->savedTracks==null?null:savedTracks.find(id,path),this::credentials,
                        text->toast(text,WorkshopApi.Ui.ToastType.Error),()->settings.videoResolution());
                synchronized(this) {
                    if(generation!=owner || !granted()){video.close();return;}
                    playbackVideo=video;video.cacheLimit(settings.cacheBytes());playbackVideoFailure="";
                }
            } catch(Exception | LinkageError unavailable) {
                playbackVideoFailure="; playback video unavailable: "+unavailable.getClass().getSimpleName();
            }
        }
    }
    private synchronized void openListeningDesk() throws Exception {
        ensureNativeUi(); nativeUi.open(AccountPlatform.NETEASE);
        status = "\u5df2\u8bf7\u6c42\u8fdb\u5165\u7f51\u6613\u4e91\uff1b\u9875\u9762\u51fa\u73b0\u540e\u9009\u62e9\u680f\u76ee\u3002\u4e0d\u6253\u5f00\u6d4f\u89c8\u5668\u3002";
    }
    private synchronized void reinstallNativeUi() throws Exception {
        ensureNativeUi();
        nativeUi.repairSidebar();
    }
    public static void openSidebarSettings() {
        openSettings(io.github.yghfv.saltneri.plugin.ui.SettingsCatalog.Page.SIDEBAR);
    }
    public static void openAutoSourceSettings() {openSettings(io.github.yghfv.saltneri.plugin.ui.SettingsCatalog.Page.AUTO_SOURCE);}
    public static void openQualitySettings() {openSettings(io.github.yghfv.saltneri.plugin.ui.SettingsCatalog.Page.QUALITY);}
    public static void openProxySettings() {openSettings(io.github.yghfv.saltneri.plugin.ui.SettingsCatalog.Page.PROXY);}
    public static void openPlayHistorySettings() {openSettings(io.github.yghfv.saltneri.plugin.ui.SettingsCatalog.Page.PLAY_HISTORY);}
    public static void openHomeSettings() {openSettings(io.github.yghfv.saltneri.plugin.ui.SettingsCatalog.Page.HOME);}
    private static void openSettings(io.github.yghfv.saltneri.plugin.ui.SettingsCatalog.Page page) {
        ExperimentalPlugin plugin=active;
        if(plugin==null)return;
        if(!plugin.startupReady) {toast(plugin.status,WorkshopApi.Ui.ToastType.Warning);return;}
        try {plugin.ensureNativeUi();plugin.nativeUi.openConfiguration(page);}
        catch(Exception failure) {toast("Sidebar settings unavailable",WorkshopApi.Ui.ToastType.Error);}
    }
    private synchronized void startLogin(AccountPlatform platform) throws Exception {
        ensureNativeUi(); nativeUi.requestLogin(platform);
        status = platform.label()
                + "\uff1a\u5df2\u8bf7\u6c42\u626b\u7801\u9875\uff1b\u9875\u9762\u51fa\u73b0\u540e\u624d\u7533\u8bf7\u4e8c\u7ef4\u7801\u3002";
    }
    private synchronized void nativeAction(AccountPlatform platform, NativeDesk.Action operation) throws Exception {
        if (stopped || !granted()) throw new SecurityException("Experimental permission required");
        switch (operation) {
            case LOGIN -> login(platform).start(true);
            case WEB_LOGIN -> login(platform).startWebLogin(true);
            case RESTORE -> restoreLogin(platform);
            case LOGOUT -> logout(platform);
            case CANCEL_LOGIN -> login(platform).cancelLogin();
            case SWITCH_ACCOUNT -> { logout(platform); login(platform).start(true); }
            case ARM -> arm();
            case STOP -> disarm();
        }
    }
    private synchronized void restoreLogin(AccountPlatform platform) {
        if (stopped || !granted()) throw new SecurityException("Experimental permission required");
        login(platform).restoreSaved(); status = platform + " explicit secure restore/account check running in background.";
    }
    private synchronized void logout(AccountPlatform platform) {
        if (stopped) throw new IllegalStateException("Plugin disabled");
        if (nativeUi != null) nativeUi.cancelPendingLogin(platform);
        login(platform).logout(); status = platform + " plugin account cleared. Check status for saved-file deletion result.";
    }
    private synchronized void cancelPendingLogins() {
        if (nativeUi != null) nativeUi.cancelPendingLogin(null);
        if (biliLogin != null) biliLogin.cancelLogin(); if (neteaseLogin != null) neteaseLogin.cancelLogin();
        if (qqmusicLogin != null) qqmusicLogin.cancelLogin();
        if(kugouLogin!=null)kugouLogin.cancelLogin();
        if (appleMusicLogin != null) appleMusicLogin.cancelLogin();
        status = "Pending QR logins cancelled; verified memory accounts, if any, remain. Use explicit logout to remove them.";
    }

    private synchronized void arm() throws IOException, ReflectiveOperationException {
        if (stopped) throw new IllegalStateException("Plugin disabled");
        if(!supportReady)throw new IllegalStateException("Playback support still preparing");
        if (profile == null || !profile.matched()) throw new IllegalStateException("Required playback capabilities unavailable");
        if (!granted()) throw new SecurityException("CLASS_TRANSFORM not granted");
        adapterInitializing=true;
        try {
            if (runtime == null || runtime.isClosed()) {
                adapterAttempts++;
                runtime = Salt1193DiagnosticRuntime.open(WorkshopApi.class.getClassLoader(), profile,
                        WorkshopApi.hookRegistrar(), this::granted);
                runtime.settings(()->settings); runtime.accounts(this::credentials); runtime.cacheLimit(settings.cacheBytes());
                runtime.playHistory(neteaseHistory,biliHistory);
                runtime.errorToast(text->toast(text,WorkshopApi.Ui.ToastType.Error));
            }
        if(savedTracks!=null) runtime.savedTracks(savedTracks,new io.github.yghfv.saltneri.plugin.host.SavedTrackSession.Resolver() {
            public Object revision(AccountPlatform platform) {return java.util.Arrays.asList(credentials(platform),settings.qualityKey());}
            public OnlinePlaybackController.Audio resolve(io.github.yghfv.saltneri.plugin.host.SavedTrackStore.Entry entry,io.github.yghfv.saltneri.plugin.net.RequestScope request) throws Exception {
                AccountCredentials account=credentials(entry.target().platform());
                return OnlinePlaybackController.resolveAudio(account,entry.target(),account==null?"anonymous:saved:"+java.util.UUID.randomUUID():account.accountScope(),request,settings,ExperimentalPlugin.this::credentials);
            }
            public io.github.yghfv.saltneri.plugin.host.OnlineLyrics.Source lyrics(io.github.yghfv.saltneri.plugin.host.SavedTrackStore.Entry entry) {
                return switch(entry.target().platform()) {
                    case NETEASE -> request->new io.github.yghfv.saltneri.plugin.netease.NeteaseLyricsClient(credentials(AccountPlatform.NETEASE)).load(Long.parseLong(entry.target().id()),request);
                    case QQMUSIC -> request->new io.github.yghfv.saltneri.plugin.qqmusic.QqMusicClient(credentials(AccountPlatform.QQMUSIC)).lyrics(io.github.yghfv.saltneri.plugin.qqmusic.QqMusicTarget.parse(entry.target().id()),request);
                    case KUGOU -> request->new io.github.yghfv.saltneri.plugin.kugou.KugouClient(credentials(AccountPlatform.KUGOU)).lyrics(entry.target().id(),request);
                    case BILIBILI -> {
                        var target=io.github.yghfv.saltneri.plugin.bilibili.BiliTarget.parse(entry.target().id());
                        yield target.isAudio()
                                ? request->new io.github.yghfv.saltneri.plugin.bilibili.BiliClient(credentials(AccountPlatform.BILIBILI)).lyrics(target.audioSid(),request)
                                : null;
                    }
                    case APPLEMUSIC -> null;
                };
            }
        });
        adapterFailure=OnlinePlaybackController.DiagnosticFailureDetail.NONE;
        status = "Experimental adapter armed. No audio enqueued. NetEase, QQ Music, Kugou and Bilibili audio lyrics load only for owned playing items.";
        } catch(IOException | ReflectiveOperationException | RuntimeException | LinkageError failure) {
            adapterFailure=OnlinePlaybackController.failureDetail(failure);
            throw failure;
        } finally {adapterInitializing=false;}
    }

    private synchronized void play() throws ReflectiveOperationException {
        if (stopped || runtime == null || runtime.isClosed()) throw new IllegalStateException("Arm the adapter first");
        runtime.playTone();
        status = "2-second local test tone submitted to Salt. This changes playback; audible success must be checked manually.";
    }

    private synchronized void disarm() {
        try {
            if (bili != null) bili.invalidate("Bilibili operation cancelled; no platform audio played.");
            if (netease != null) netease.invalidate("NetEase operation cancelled; no platform audio played.");
            if (online != null) online.invalidate("Experimental playback stopped; prepare again explicitly.");
            if (runtime != null) runtime.close();
        }
        finally { runtime = null; status = "Adapter stopped; host queue left unchanged. Cached audio may briefly drain."; }
    }

    @Override public void stop() {
        io.github.yghfv.saltneri.plugin.ui.NativeWindowCallbackRetention.capture();
        io.github.yghfv.saltneri.plugin.host.DeferredPluginStartup initial, support;
        io.github.yghfv.saltneri.plugin.host.DeferredNativeActivation activation;
        synchronized(this) {
            if(retiring || stopped)return;
            retiring=true;
            stopped=true;generation=null;startupReady=false;supportReady=false;
            if (powerSaving != null) {
                powerSaving.close();
                powerSaving = null;
            }
            initial=startup;startup=null;
            support=supportStartup;supportStartup=null;
            activation=nativeActivation;nativeActivation=null;
        }
        try {
            if(initial!=null)initial.close();
            if(activation!=null)activation.close();
            // Support can need this monitor to discard a result. Never retain it while draining.
            if(support!=null)support.close();
        } finally {
            synchronized(this) {
                try { cleanup(); }
                finally {retiring=false;}
            }
        }
    }
    private void cleanup() {
        closeStartupHome();
        DiagnosticExport exporter=diagnosticExport;
        diagnosticExport=null;
        if(exporter!=null) exporter.close();
        io.github.yghfv.saltneri.plugin.net.SourceProxySettings.reset();
        if(playbackVideo!=null){playbackVideo.close();playbackVideo=null;}
        if(savedRecovery!=null) {savedRecovery.close();savedRecovery=null;}
        if(startupPreparation!=null) {startupPreparation.close();startupPreparation=null;}
        if(savedRestore!=null) {savedRestore.shutdownNow();savedRestore=null;}
        if(savedPlaylists!=null) {savedPlaylists.close();savedPlaylists=null;}
        if(platformPlaylists!=null) {platformPlaylists.close();platformPlaylists=null;}
        if(mediaIdentity!=null) { mediaIdentity.close(); mediaIdentity=null; }
        try { disarm(); }
        finally {
            try {
                if (nativeUi != null) { nativeUi.close(); nativeUi = null; }
                if (desk != null) { desk.close(); desk = null; }
                if (library != null) { library.close(); library = null; }
                if (online != null) { online.close(); online = null; }
                if (savedTracks != null) {savedTracks.close();savedTracks=null;}
                if (biliLogin != null) { biliLogin.close(); biliLogin = null; }
                if (neteaseLogin != null) { neteaseLogin.close(); neteaseLogin = null; }
                if (qqmusicLogin != null) { qqmusicLogin.close(); qqmusicLogin = null; }
                if(kugouLogin!=null){kugouLogin.close();kugouLogin=null;}
                if (appleMusicLogin != null) { appleMusicLogin.close(); appleMusicLogin = null; }
                if (bili != null) { bili.close(); bili = null; }
                if (netease != null) { netease.close(); netease = null; }
                if (configManager != null && configListener != null) configManager.removeConfigChangeListener(configListener);
            } finally {
                configManager = null; configListener = null; navigationPreferences = null;
                if (active == this) active = null;
                profile = null; status = "Experimental plugin disabled.";
            }
        }
    }

    @FunctionalInterface private interface Action { void run(ExperimentalPlugin plugin) throws Exception; }
    private static void action(Action action) { action(action, false); }
    private static void action(Action action, boolean includeResolution) {
        ExperimentalPlugin plugin = active;
        if (plugin == null) { toast("Experimental plugin disabled.", WorkshopApi.Ui.ToastType.Warning); return; }
        // An early settings click must never wait on reflection, disk IO or hook installation.
        if (!plugin.startupReady) { toast(plugin.status, WorkshopApi.Ui.ToastType.Warning); return; }
        try {
            action.run(plugin);
            String detail = plugin.status;
            BiliResolutionController bili = plugin.bili;
            if (includeResolution && bili != null) detail += "\n" + bili.snapshot().status();
            NeteaseResolutionController netease = plugin.netease;
            if (includeResolution && netease != null) detail += "\n" + netease.snapshot().status();
            OnlinePlaybackController online = plugin.online;
            if (includeResolution && online != null) detail += "\n" + online.snapshot().get("status");
            if (includeResolution) {
                AccountLoginController biliAccount = plugin.biliLogin, neteaseAccount = plugin.neteaseLogin;
                if (biliAccount != null) detail += "\nBilibili: " + biliAccount.snapshot().status();
                if (neteaseAccount != null) detail += "\nNetEase: " + neteaseAccount.snapshot().status();
                if (plugin.qqmusicLogin != null) detail += "\nQQ Music: " + plugin.qqmusicLogin.snapshot().status();
            }
            toast(detail, WorkshopApi.Ui.ToastType.Warning);
        }
        catch (SecurityException denied) { toast("CLASS_TRANSFORM permission is required. The action was stopped.", WorkshopApi.Ui.ToastType.Error); }
        catch (Exception | LinkageError failure) {
            // Exceptions may contain host paths or future platform data; show only a safe category.
            toast("Experimental action failed: " + failure.getClass().getSimpleName() + ". Check host profile and permissions.",
                    WorkshopApi.Ui.ToastType.Error);
        }
    }
    private static void toast(String text, WorkshopApi.Ui.ToastType type) { WorkshopApi.ui().toast(text, type); }
    public static void showStatus() { action(plugin -> {
        Salt1193DiagnosticRuntime runtime = plugin.runtime;
        if (runtime != null && runtime.isClosed()) plugin.status = "Adapter closed, possibly due to permission revocation.";
        SaltNativeUi ui = plugin.nativeUi;
        plugin.status = (ui == null ? "Native UI: not installed" : ui.diagnostics())
                + "\nBilibili=" + (plugin.biliLogin == null ? "OFF" : plugin.biliLogin.snapshot().phase().name())
                + ", NetEase=" + (plugin.neteaseLogin == null ? "OFF" : plugin.neteaseLogin.snapshot().phase().name())
                + ", QQMusic=" + (plugin.qqmusicLogin == null ? "OFF" : plugin.qqmusicLogin.snapshot().phase().name())
                + ", adapter=" + plugin.adapterArmed()
                + "\nWindows media app: " + plugin.mediaIdentityStatus;
    }); }
    /** Available even while startup is pending; collecting diagnostics must never wait on initialization. */
    public static void exportLogs() {
        ExperimentalPlugin plugin = active;
        DiagnosticExport exporter=plugin==null?null:plugin.diagnosticExport;
        if (exporter == null) { toast("模组尚未启用，无法导出诊断日志。", WorkshopApi.Ui.ToastType.Warning); return; }
        try {
            String appData = System.getenv("APPDATA");
            java.nio.file.Path source = appData == null ? java.nio.file.Path.of(System.getProperty("user.home"), "AppData", "Roaming", "Salt Player for Windows", "logs.txt")
                    : java.nio.file.Path.of(appData, "Salt Player for Windows", "logs.txt");
            java.nio.file.Path directory = java.nio.file.Path.of(System.getProperty("user.home"), "Downloads", "Salt-Extend-Diagnostics");
            if (!exporter.start(source, directory, plugin::exportState,
                    filename -> toast("诊断日志已导出到用户目录下的 Downloads\\Salt-Extend-Diagnostics\\" + filename, WorkshopApi.Ui.ToastType.Success),
                    () -> toast("诊断日志导出失败，请检查下载目录的写入权限后重试。", WorkshopApi.Ui.ToastType.Error))) {
                toast("诊断日志正在导出，请稍候。", WorkshopApi.Ui.ToastType.Warning);
            } else toast("正在后台导出脱敏诊断日志…", WorkshopApi.Ui.ToastType.Warning);
        } catch (RuntimeException failure) { toast("无法创建诊断导出任务，请检查下载目录。", WorkshopApi.Ui.ToastType.Error); }
    }
    private DiagnosticExport.State exportState() {
        var flags = new java.util.EnumMap<Flag,Boolean>(Flag.class);
        var counters = new java.util.EnumMap<Counter,Long>(Counter.class);
        var phases = new java.util.EnumMap<AccountPlatform,AccountLoginController.Phase>(AccountPlatform.class);
        flags.put(Flag.STARTUP_READY,startupReady);
        flags.put(Flag.PLAYBACK_SUPPORT_READY,supportReady);
        flags.put(Flag.STOPPED,stopped);
        Salt1193Probe.Result hostProfile=profile;
        flags.put(Flag.HOST_MATCHED,hostProfile!=null && hostProfile.matched());
        flags.put(Flag.CLASS_TRANSFORM_GRANTED,granted());
        Salt1193DiagnosticRuntime currentRuntime=runtime;
        flags.put(Flag.ADAPTER_PRESENT,currentRuntime!=null && !currentRuntime.isClosed());
        flags.put(Flag.ADAPTER_INITIALIZING,adapterInitializing);
        counters.put(Counter.ADAPTER_ATTEMPTS,adapterAttempts);
        flags.put(Flag.VIDEO_PRESENT,playbackVideo!=null);
        SaltNativeUi ui=nativeUi;
        flags.put(Flag.UI_PRESENT,ui!=null);
        if(ui!=null) {
            var s=ui.exportState();
            flags.put(Flag.UI_BOUND,s.bound());
            flags.put(Flag.LOGIN_PENDING,s.loginPending());
            counters.put(Counter.UI_DISPATCHED,(long)s.dispatched());
            counters.put(Counter.UI_SELECTED,(long)s.selected());
            counters.put(Counter.UI_RENDERED,(long)s.rendered());
        }
        PlaybackSettings currentSettings=settings;
        counters.put(Counter.CACHE_MIB,currentSettings.cacheBytes()/PlaybackSettings.MIB);
        counters.put(Counter.VIDEO_RESOLUTION,(long)currentSettings.videoResolution().height());
        for(AccountPlatform platform:AccountPlatform.values()) {
            AccountLoginController account=switch(platform){case BILIBILI->biliLogin;case NETEASE->neteaseLogin;case QQMUSIC->qqmusicLogin;case APPLEMUSIC->appleMusicLogin;case KUGOU->kugouLogin;};
            if(account!=null) phases.put(platform,account.diagnosticPhase());
        }
        var activation=nativeActivation;
        OnlinePlaybackController currentOnline=online;
        return new DiagnosticExport.State(getPluginContext().getPluginVersion(),getPluginContext().getSpwVersion(),flags,counters,phases,
                activation==null?null:activation.snapshot(),
                adapterFailure!=OnlinePlaybackController.DiagnosticFailureDetail.NONE?OnlinePlaybackController.DiagnosticFailure.ADAPTER_SETUP:
                    currentOnline==null?OnlinePlaybackController.DiagnosticFailure.NONE:currentOnline.diagnosticFailure(),
                adapterFailure!=OnlinePlaybackController.DiagnosticFailureDetail.NONE?adapterFailure:
                    currentOnline==null?OnlinePlaybackController.DiagnosticFailureDetail.NONE:currentOnline.diagnosticFailureDetail(),
                currentRuntime==null?null:currentRuntime.recoverySnapshot());
    }
    private synchronized void resolveBili() {
        if (stopped || bili == null) throw new IllegalStateException("Plugin disabled");
        if (!granted()) throw new SecurityException("CLASS_TRANSFORM not granted");
        ConfigHelper config = configManager.getConfig();
        bili.start(BiliTarget.parse(config.get("bili.target", "")), BiliAudioSelector.Quality.fromKey(config.get("bili.quality", "high")));
        status = bili.snapshot().status();
    }
    public static void resolveBilibili() { action(ExperimentalPlugin::resolveBili); }
    private synchronized void resolveNeteaseSong() {
        if (stopped || netease == null) throw new IllegalStateException("Plugin disabled");
        if (!granted()) throw new SecurityException("CLASS_TRANSFORM not granted");
        ConfigHelper config = configManager.getConfig();
        netease.start(NeteaseTarget.parse(config.get("netease.target", "")), NeteaseClient.Quality.fromKey(config.get("netease.quality", "standard")));
        status = netease.snapshot().status();
    }
    public static void resolveNetease() { action(ExperimentalPlugin::resolveNeteaseSong); }
    public static void openLibrary() { action(ExperimentalPlugin::openListeningDesk); }
    public static void installNativeUi() { action(ExperimentalPlugin::reinstallNativeUi); }
    public static void prepareBilibili() { action(plugin -> {
        String target = plugin.configManager.getConfig().get("bili.target", ""); BiliTarget.parse(target);
        plugin.online.prepare(new OnlinePlaybackController.Target(AccountPlatform.BILIBILI, target)); plugin.status = "Preparing Bilibili for explicit playback; no queue change.";
    }); }
    public static void prepareNetease() { action(plugin -> {
        String target = plugin.configManager.getConfig().get("netease.target", ""); NeteaseTarget.parse(target);
        plugin.online.prepare(new OnlinePlaybackController.Target(AccountPlatform.NETEASE, target)); plugin.status = "Preparing NetEase standard audio for explicit playback; no queue change.";
    }); }
    public static void playPrepared() { action(plugin -> {
        plugin.online.play((String)plugin.online.snapshot().get("token")); plugin.status = (String)plugin.online.snapshot().get("status");
    }); }
    public static void loginBilibili() { action(plugin -> plugin.startLogin(AccountPlatform.BILIBILI)); }
    public static void loginNetease() { action(plugin -> plugin.startLogin(AccountPlatform.NETEASE)); }
    public static void restoreBilibili() { action(plugin -> plugin.restoreLogin(AccountPlatform.BILIBILI)); }
    public static void restoreNetease() { action(plugin -> plugin.restoreLogin(AccountPlatform.NETEASE)); }
    public static void logoutBilibili() { action(plugin -> plugin.logout(AccountPlatform.BILIBILI)); }
    public static void logoutNetease() { action(plugin -> plugin.logout(AccountPlatform.NETEASE)); }
    public static void cancelLogins() { action(ExperimentalPlugin::cancelPendingLogins); }
    public static void armAdapter() { action(ExperimentalPlugin::arm); }
    public static void playTestTone() { action(ExperimentalPlugin::play); }
    public static void stopAdapter() { action(ExperimentalPlugin::disarm); }
    public static void clearCache() { action(plugin -> {
        Salt1193DiagnosticRuntime current=plugin.runtime;
        if(current!=null) current.clearCache();
        if(plugin.playbackVideo!=null)plugin.playbackVideo.clearCache();
        plugin.status="已提交后台清理本插件音频和视频缓存，不清空播放队列或登录。";
    }); }
}
