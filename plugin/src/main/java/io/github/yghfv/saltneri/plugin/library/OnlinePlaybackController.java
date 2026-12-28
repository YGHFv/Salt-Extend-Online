package io.github.yghfv.saltneri.plugin.library;

import io.github.yghfv.saltneri.core.TrackKey;
import io.github.yghfv.saltneri.plugin.auth.*;
import io.github.yghfv.saltneri.plugin.PlaybackSettings;
import io.github.yghfv.saltneri.plugin.bilibili.*;
import io.github.yghfv.saltneri.plugin.netease.*;
import io.github.yghfv.saltneri.plugin.net.PlatformResolutionController;
import io.github.yghfv.saltneri.plugin.host.Salt1193PlaybackSession.Metadata;
import io.github.yghfv.saltneri.plugin.transport.MediaLease;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.function.*;
import java.util.concurrent.*;

/** Preparation is inert; an explicit double-click owns a cancellable, one-use resolve-and-play intent. */
public final class OnlinePlaybackController implements AutoCloseable {
    /** Fixed categories safe to include in a diagnostic export; messages and causes are excluded. */
    public enum DiagnosticFailure { NONE, AUDIO_RESOLUTION, ADAPTER_SETUP, PLAY_STATE_CHANGED, QUEUE_SUBMIT, PLAYLIST_SUBMIT }
    public enum DiagnosticFailureDetail { NONE, NO_SUCH_METHOD, NO_CLASS_DEF_FOUND, ABSTRACT_METHOD, INCOMPATIBLE_CLASS_CHANGE, UNSATISFIED_LINK, ILLEGAL_ACCESS, INVOCATION_TARGET, SECURITY, IO, ILLEGAL_STATE, UNSUPPORTED_OPERATION, CLASS_CAST, NULL_POINTER, ILLEGAL_ARGUMENT, LINKAGE, REFLECTION, OTHER }

    public record Target(AccountPlatform platform, String id) { }
    public record Audio(TrackKey key, Metadata metadata, MediaLease lease, Instant expiresAt, Target target, TrackKey sourceKey,
                        java.net.URI coverSource, io.github.yghfv.saltneri.plugin.ui.CoverMode coverMode) {
        public Audio(TrackKey key, Metadata metadata, MediaLease lease, Instant expiresAt, Target target, TrackKey sourceKey) {
            this(key,metadata,lease,expiresAt,target,sourceKey,null,io.github.yghfv.saltneri.plugin.ui.CoverMode.FIT);
        }
        public Audio {
            coverSource=CoverSource.original(coverSource);
            coverMode=coverMode==null?io.github.yghfv.saltneri.plugin.ui.CoverMode.FIT:coverMode;
        }
        public Audio(TrackKey key, Metadata metadata, MediaLease lease, Instant expiresAt, Target target) {this(key,metadata,lease,expiresAt,target,key);}
        public Audio(TrackKey key, Metadata metadata, MediaLease lease, Instant expiresAt) { this(key,metadata,lease,expiresAt,null); }
        public static Audio from(BiliClient.Resolved r) { return new Audio(r.key(), r.metadata(), r.lease(), r.expiresAt()); }
        public static Audio from(NeteaseClient.Resolved r) { return new Audio(r.key(), r.metadata(), r.lease(), r.expiresAt()); }
        public static Audio from(io.github.yghfv.saltneri.plugin.qqmusic.QqMusicClient.Resolved r) {return new Audio(r.key(),r.metadata(),r.lease(),r.expiresAt());}
        Audio withCover(java.net.URI source, io.github.yghfv.saltneri.plugin.ui.CoverMode mode) {
            return new Audio(key, metadata, lease, expiresAt, target, sourceKey, source, mode);
        }
        public boolean transportMatches() {
            return sourceKey!=null && sourceKey.platform().name().equals(lease.platform().name()) && lease.isActive()
                    && (sourceKey.equals(key) || key.platform()!=TrackKey.Platform.BILIBILI
                        && sourceKey.platform()==TrackKey.Platform.BILIBILI && target!=null
                        && key.platform().name().equals(target.platform().name())
                        && key.equals(NeteaseAutoSourceResolver.originalKey(target)));
        }
        @Override public String toString() { return "PreparedAudio[" + key.stableId() + ", URL redacted]"; }
    }
    public enum QueueAction { PLAY, AFTER_CURRENT, AFTER_LAST_ADDED, AT_QUEUE_END }
    @FunctionalInterface public interface Player {
        void play(Audio audio, BooleanSupplier active) throws Exception;
        default boolean submitCached(Target target,AccountCredentials account,BooleanSupplier active,QueueAction action) throws Exception {
            return false;
        }
        default void insert(Audio audio, BooleanSupplier active, QueueAction action) throws Exception {
            throw new UnsupportedOperationException("Queue insertion unavailable");
        }
    }
    private final Function<AccountPlatform, AccountCredentials> accounts;
    private final BooleanSupplier authorized, armed;
    private final Player player;
    private final PlatformResolutionController<Target, String, Audio> resolver;
    private volatile AccountPlatform platform = AccountPlatform.NETEASE;
    private AccountCredentials selected;
    private volatile String token = "";
    private String status = "No track prepared.";
    private boolean consumed;
    private boolean submissionFailed;
    private DiagnosticFailure diagnosticFailure = DiagnosticFailure.NONE;
    private DiagnosticFailureDetail diagnosticFailureDetail = DiagnosticFailureDetail.NONE;
    private final java.util.Set<MediaLease> transferred=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private record PlayIntent(String token, Runnable setup, long deadline, QueueAction action) { }
    private PlayIntent intent;
    private Target preparedTarget;
    private final ExecutorService playbackWorker;
    public OnlinePlaybackController(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier authorized, BooleanSupplier armed, Player player) {
        this(accounts, authorized, armed, player, Clock.systemUTC(), null);
    }
    public OnlinePlaybackController(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier authorized, BooleanSupplier armed, Player player, Supplier<PlaybackSettings> settings) {
        this(accounts,authorized,armed,player,Clock.systemUTC(),null,settings);
    }
    public OnlinePlaybackController(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier authorized, BooleanSupplier armed,
                                    Player player, Clock clock, Function<AccountCredentials, PlatformResolutionController.Resolver<Target, String, Audio>> testResolver) {
        this(accounts,authorized,armed,player,clock,testResolver,()->PlaybackSettings.DEFAULT);
    }
    private OnlinePlaybackController(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier authorized, BooleanSupplier armed,
                                    Player player, Clock clock, Function<AccountCredentials, PlatformResolutionController.Resolver<Target, String, Audio>> testResolver, Supplier<PlaybackSettings> settings) {
        this.accounts = accounts; this.authorized = authorized; this.armed = armed; this.player = player;
        resolver = new PlatformResolutionController<>("Online", account -> testResolver == null ? (target, quality, scope, request) -> resolveAudio(account,target,scope,request,settings.get(),accounts)
            : testResolver.apply(account), () -> accounts.apply(platform), authorized, clock, Audio::expiresAt,
                audio -> "\u97f3\u8f68\u5df2\u51c6\u5907\uff0c\u5c1a\u672a\u64ad\u653e\u3002",
                error -> "音轨加载失败 ["+playbackFailureReason(error)+"]");
        resolver.onDiscard(audio->{if(!transferred.remove(audio.lease()))audio.lease().release();});
        playbackWorker = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "salt-neri-doubleclick-play"); thread.setDaemon(true); return thread;
        });
    }
    public static Audio resolveAudio(AccountCredentials account, Target target, String scope, io.github.yghfv.saltneri.plugin.net.RequestScope request) throws Exception {
            return resolveAudio(account,target,scope,request,PlaybackSettings.DEFAULT);
    }
    public static Audio resolveAudio(AccountCredentials account, Target target, String scope, io.github.yghfv.saltneri.plugin.net.RequestScope request, PlaybackSettings settings) throws Exception {
            return resolveAudio(account,target,scope,request,settings,p->null);
    }
    public static Audio resolveAudio(AccountCredentials account, Target target, String scope, io.github.yghfv.saltneri.plugin.net.RequestScope request, PlaybackSettings settings,Function<AccountPlatform,AccountCredentials> accounts) throws Exception {
            Audio audio;
            if(target.platform()==AccountPlatform.APPLEMUSIC) {
                try {audio=new io.github.yghfv.saltneri.plugin.applemusic.AppleMusicClient(account).resolve(target.id(),scope,request);}
                catch(java.io.IOException unavailable) {
                    if(!settings.appleMusicAutoSourceSwitch() || !MusicAutoSourceResolver.eligible(target.platform(),unavailable))throw unavailable;
                    audio=MusicAutoSourceResolver.resolve(account,target,scope,request,settings,accounts,unavailable);
                }
            } else if(target.platform()==AccountPlatform.KUGOU) {
                try {
                    var r=new io.github.yghfv.saltneri.plugin.kugou.KugouClient(account).resolve(target.id(),settings.kugou(),scope,request);
                    audio=new Audio(r.key(),r.metadata(),r.lease(),r.expiresAt()).withCover(r.coverCandidate(),settings.coverMode());
                } catch(java.io.IOException unavailable) {
                    if(!settings.kugouAutoSourceSwitch() || !MusicAutoSourceResolver.eligible(target.platform(),unavailable))throw unavailable;
                    audio=MusicAutoSourceResolver.resolve(account,target,scope,request,settings,accounts,unavailable);
                }
            } else if (target.platform() == AccountPlatform.BILIBILI) {
                var resolved = new BiliClient(account).resolve(BiliTarget.parse(target.id()), settings.bili(), scope, request);
                audio=Audio.from(resolved).withCover(resolved.coverCandidate(),settings.coverMode());
            } else if(target.platform()==AccountPlatform.QQMUSIC) {
                try {
                    var resolved=new io.github.yghfv.saltneri.plugin.qqmusic.QqMusicClient(account).resolve(
                            io.github.yghfv.saltneri.plugin.qqmusic.QqMusicTarget.parse(target.id()),settings.qqmusic(),scope,request);
                    audio=Audio.from(resolved).withCover(resolved.coverCandidate(),settings.coverMode());
                } catch(io.github.yghfv.saltneri.plugin.qqmusic.QqMusicClient.TrackUnavailable unavailable) {
                    if(!settings.qqmusicAutoSourceSwitch())throw unavailable;
                    audio=QqMusicAutoSourceResolver.resolve(account,target,scope,request,settings,accounts,unavailable);
                }
            } else {
                try {
                    var resolved = new NeteaseClient(account).resolve(NeteaseTarget.parse(target.id()), settings.netease(), scope, request);
                    audio=Audio.from(resolved).withCover(resolved.coverCandidate(),settings.coverMode());
                } catch(NeteaseClient.TrackUnavailable unavailable) {
                    if(!settings.neteaseAutoSourceSwitch())throw unavailable;
                    audio=NeteaseAutoSourceResolver.resolve(account,target,scope,request,settings,accounts,unavailable);
                }
            }
            return new Audio(audio.key(),audio.metadata(),audio.lease(),audio.expiresAt(),target,audio.sourceKey(),audio.coverSource(),audio.coverMode());
    }
    @FunctionalInterface public interface PlaylistPlayer { void play(LibraryController.Playlist list, BooleanSupplier active) throws Exception; }
    public synchronized void playPlaylist(LibraryController.Playlist list, Runnable setup, PlaylistPlayer submit) {
        invalidate("Preparing playlist"); platform=list.platform(); selected=list.account(); token=UUID.randomUUID().toString(); String expected=token;
        BooleanSupplier accountActive=()->authorized.getAsBoolean() && accounts.apply(list.platform())==list.account() && (list.account()==null || list.account().isActive());
        var published=new java.util.concurrent.atomic.AtomicBoolean();
        playbackWorker.execute(()->{
            try {
                synchronized(this) { if(!token.equals(expected) || !accountActive.getAsBoolean()) return; }
                if(!armed.getAsBoolean()) setup.run();
                submit.play(list,()->accountActive.getAsBoolean() && (published.get() || token.equals(expected)));
                published.set(true);
                synchronized(this) { if(token.equals(expected)) { consumed=true; status=""; } }
            } catch(Exception | LinkageError failure) {
                synchronized(this) { if(token.equals(expected)) {
                    submissionFailed=true;
                    diagnosticFailure=DiagnosticFailure.PLAYLIST_SUBMIT;
                    diagnosticFailureDetail=failureDetail(failure);
                    String reason=playbackFailureReason(failure);
                    status="\u5408\u96c6\u64ad\u653e\u5931\u8d25 [PLAYLIST/"+reason+"]";
                } }
            }
        });
    }
    static String playbackFailureReason(Throwable failure) {
        if(failure instanceof java.io.IOException && failure.getMessage()!=null && failure.getMessage().matches("(APPLE|KUGOU)/[A-Z0-9_]{1,48}"))
            return failure.getMessage();
        if(failure instanceof AuthFailure safe)return safe.getMessage();
        if(failure instanceof io.github.yghfv.saltneri.plugin.qqmusic.QqMusicClient.MediaRejected rejected)
            return "QQ_MEDIA_"+rejected.reason().name();
        if(failure instanceof io.github.yghfv.saltneri.plugin.qqmusic.QqMusicHttp.Rejected denied)
            return (denied instanceof io.github.yghfv.saltneri.plugin.qqmusic.QqMusicClient.TrackUnavailable
                    ? "QQ_TRACK_UNAVAILABLE=":denied.httpStatus()?"QQ_HTTP=":"QQ_API=")+denied.code();
        if(failure instanceof io.github.yghfv.saltneri.plugin.net.MediaRangeProbe.Rejected denied)
            return "MEDIA_HTTP="+denied.status();
        if(failure instanceof NeteaseClient.PlatformRejected denied)
            return (denied instanceof NeteaseClient.TrackUnavailable?"TRACK_UNAVAILABLE=":"NETEASE_REJECTED=")+denied.code();
        if(failure instanceof java.net.SocketTimeoutException)return "NETWORK_TIMEOUT";
        if(failure instanceof java.net.UnknownHostException)return "NETWORK_DNS";
        if(failure instanceof javax.net.ssl.SSLException)return "NETWORK_TLS";
        return failure.getClass().getSimpleName();
    }
    public synchronized void prepare(Target target) {
        beginSelection(target);
        preparedTarget = target;
        resolver.start(target, "default");
    }
    private void beginSelection(Target target) {
        invalidate("Preparing selected track; no queue changes."); platform = target.platform(); selected = accounts.apply(platform);
        preparedTarget = target;
        token = UUID.randomUUID().toString();
    }
    public synchronized java.util.Map<String, Object> snapshot() {
        var state = resolver.snapshot(); Audio audio = state.resolved();
        boolean ready = audio != null && !consumed && accounts.apply(platform) == selected && (selected == null || selected.isActive());
        return java.util.Map.of("status", consumed ? status : intent != null && ready ? "\u6b63\u5728\u64ad\u653e\u6240\u9009\u66f2\u76ee" : state.status(),
                "ready", ready, "token", ready ? token : "", "title", ready ? audio.metadata().title() : "", "armed", armed.getAsBoolean(), "active", !token.isEmpty(),
                "error", submissionFailed ? status : state.failed() ? state.status() : "");
    }
    public synchronized void playSelected(Target target, Runnable setup) {
        submitSelected(target, setup, QueueAction.PLAY);
    }
    public synchronized void insertSelected(Target target, Runnable setup, QueueAction action) {
        if (action == null || action == QueueAction.PLAY) throw new IllegalArgumentException("Insertion position required");
        submitSelected(target, setup, action);
    }
    private void submitSelected(Target target, Runnable setup, QueueAction action) {
        boolean reuse = target.equals(preparedTarget) && !token.isEmpty() && !consumed
                && !resolver.snapshot().failed() && resolver.snapshot().resolved() != null;
        if (!reuse) beginSelection(target);
        else {
            submissionFailed = false;
            diagnosticFailure = DiagnosticFailure.NONE;
            diagnosticFailureDetail = DiagnosticFailureDetail.NONE;
        }
        PlayIntent pending = new PlayIntent(token, java.util.Objects.requireNonNull(setup), System.nanoTime() + TimeUnit.SECONDS.toNanos(30), action);
        intent = pending;
        if (reuse) {
            playbackWorker.execute(() -> dispatchPlayIntent(pending));
            return;
        }
        if(armed.getAsBoolean()) {
            AccountCredentials account=selected;
            playbackWorker.execute(()->submitCachedOrResolve(target,account,pending));
        } else resolveSelection(target,pending);
    }
    private void submitCachedOrResolve(Target target,AccountCredentials account,PlayIntent pending) {
        BooleanSupplier active=()->token.equals(pending.token()) && System.nanoTime()<pending.deadline() && authorized.getAsBoolean()
                && accounts.apply(target.platform())==account && (account==null || account.isActive());
        try {
            if(!active.getAsBoolean())return;
            boolean submitted=player.submitCached(target,account,active,pending.action());
            synchronized(this) {
                if(intent!=pending || !active.getAsBoolean())return;
                if(submitted) {
                    intent=null; consumed=true; status=submittedStatus(pending.action());
                } else resolveSelection(target,pending);
            }
        } catch(Exception | LinkageError failure) {
            synchronized(this) {
                if(intent!=pending)return;
                intent=null; consumed=true; queueFailed(failure);
            }
        }
    }
    private void resolveSelection(Target target,PlayIntent pending) {
        resolver.start(target, "default", () -> {
            synchronized (this) {
                if (intent == pending) playbackWorker.execute(() -> dispatchPlayIntent(pending));
            }
        });
    }
    private void dispatchPlayIntent(PlayIntent pending) {
        synchronized (this) {
            if (intent != pending) return;
            if (!pending.token().equals(token) || accounts.apply(platform) != selected || !authorized.getAsBoolean()
                    || selected != null && !selected.isActive() || System.nanoTime() >= pending.deadline()) { intent = null; return; }
            if (resolver.snapshot().resolved() == null) return;
            intent = null;
        }
        boolean setupComplete = false;
        try {
            validateConfirmation(pending.token());
            if (!armed.getAsBoolean()) pending.setup().run();
            setupComplete = true;
            submit(pending.token(), pending.action());
        } catch (Exception | LinkageError error) {
            synchronized (this) {
                if (!setupComplete && token.equals(pending.token()) && !consumed) adapterFailed(error);
                else if (setupComplete && token.equals(pending.token()) && !consumed) {
                    failPreparation("\u64ad\u653e\u672a\u63d0\u4ea4 [PLAY_STATE_CHANGED]\uff0c\u8bf7\u53cc\u51fb\u66f2\u76ee\u91cd\u8bd5\u3002");
                    diagnosticFailure=DiagnosticFailure.PLAY_STATE_CHANGED;
                    diagnosticFailureDetail=failureDetail(error);
                }
            }
        }
    }
    public synchronized AccountPlatform validateConfirmation(String capability) {
        validatedAudio(capability); return platform;
    }
    private Audio validatedAudio(String capability) {
        var state = resolver.snapshot(); Audio audio = state.resolved();
        if (!authorized.getAsBoolean() || selected != null && !selected.isActive() || accounts.apply(platform) != selected) throw new SecurityException("Account or permission changed");
        if (audio == null || consumed || token.isEmpty() || !token.equals(capability)) throw new IllegalStateException("Prepare and confirm the current track first");
        if (!audio.transportMatches() || !audio.key().platform().name().equals(platform.name()) || selected != null && !audio.lease().belongsTo(selected.accountScope())) throw new SecurityException("Prepared audio scope mismatch");
        return audio;
    }
    public synchronized void adapterFailed(Throwable failure) {
        // Retire preparation on setup failure; no queue attempt occurred and no automatic retry is safe.
        failPreparation("\u64ad\u653e\u9002\u914d\u542f\u7528\u5931\u8d25 [ADAPTER_SETUP]\uff0c\u672a\u63d0\u4ea4\u64ad\u653e\u3002\u8bf7\u68c0\u67e5\u6a21\u7ec4\u6388\u6743\u4e0e\u5bbf\u4e3b\u7248\u672c\u540e\u91cd\u65b0\u51c6\u5907\u3002");
        diagnosticFailure=DiagnosticFailure.ADAPTER_SETUP;
        diagnosticFailureDetail=failureDetail(failure);
    }
    /** Retained for callers that can identify the stage but do not have a throwable. */
    public synchronized void adapterFailed() { adapterFailed(null); }
    private void failPreparation(String detail) { submissionFailed = true; status = detail; resolver.invalidate(detail); }

    public synchronized DiagnosticFailure diagnosticFailure() {
        if (diagnosticFailure == DiagnosticFailure.NONE && resolver.snapshot().failed())
            return DiagnosticFailure.AUDIO_RESOLUTION;
        return diagnosticFailure;
    }
    public synchronized DiagnosticFailureDetail diagnosticFailureDetail() { return diagnosticFailureDetail; }

    public static DiagnosticFailureDetail failureDetail(Throwable failure) {
        if (failure == null) return DiagnosticFailureDetail.OTHER;
        // Setup wrappers often retain reflection/bootstrap failures as causes. Classify a bounded cause chain, never its text.
        Throwable root = failure;
        var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable,Boolean>());
        for (int depth = 0; depth < 8 && root != null && seen.add(root); depth++) {
            Throwable cause = root instanceof java.lang.reflect.InvocationTargetException invocation ? invocation.getTargetException() : root.getCause();
            if (cause == null || cause == root) break;
            root = cause;
        }
        if (root instanceof NoSuchMethodException) return DiagnosticFailureDetail.NO_SUCH_METHOD;
        if (root instanceof NoClassDefFoundError) return DiagnosticFailureDetail.NO_CLASS_DEF_FOUND;
        if (root instanceof AbstractMethodError) return DiagnosticFailureDetail.ABSTRACT_METHOD;
        if (root instanceof IncompatibleClassChangeError) return DiagnosticFailureDetail.INCOMPATIBLE_CLASS_CHANGE;
        if (root instanceof UnsatisfiedLinkError) return DiagnosticFailureDetail.UNSATISFIED_LINK;
        if (root instanceof IllegalAccessException) return DiagnosticFailureDetail.ILLEGAL_ACCESS;
        if (root instanceof SecurityException) return DiagnosticFailureDetail.SECURITY;
        if (root instanceof java.io.IOException) return DiagnosticFailureDetail.IO;
        if (root instanceof UnsupportedOperationException) return DiagnosticFailureDetail.UNSUPPORTED_OPERATION;
        if (root instanceof IllegalStateException) return DiagnosticFailureDetail.ILLEGAL_STATE;
        if (root instanceof ClassCastException) return DiagnosticFailureDetail.CLASS_CAST;
        if (root instanceof NullPointerException) return DiagnosticFailureDetail.NULL_POINTER;
        if (root instanceof IllegalArgumentException) return DiagnosticFailureDetail.ILLEGAL_ARGUMENT;
        if (root instanceof java.lang.reflect.InvocationTargetException) return DiagnosticFailureDetail.INVOCATION_TARGET;
        if (root instanceof LinkageError) return DiagnosticFailureDetail.LINKAGE;
        if (root instanceof ReflectiveOperationException) return DiagnosticFailureDetail.REFLECTION;
        return DiagnosticFailureDetail.OTHER;
    }
    public synchronized void play(String capability) throws Exception {
        submit(capability, QueueAction.PLAY);
    }
    private synchronized void submit(String capability, QueueAction action) throws Exception {
        Audio audio = validatedAudio(capability);
        if (!armed.getAsBoolean()) throw new IllegalStateException("Arm the adapter in Salt first");
        AccountCredentials playingAccount = selected; AccountPlatform playingPlatform = platform;
        consumed = true; status = "\u6b63\u5728\u5411 Salt \u63d0\u4ea4\u64ad\u653e\uff0c\u4e0d\u81ea\u52a8\u91cd\u8bd5";
        try {
            BooleanSupplier active = () -> authorized.getAsBoolean() && (playingAccount == null || playingAccount.isActive()) && accounts.apply(playingPlatform) == playingAccount;
            if (action == QueueAction.PLAY) player.play(audio, active); else player.insert(audio, active, action);
            transferred.add(audio.lease());
            status = submittedStatus(action);
        } catch (Exception | LinkageError failure) {
            audio.lease().release();queueFailed(failure);
            throw failure;
        }
    }
    private static String submittedStatus(QueueAction action) {
        return action == QueueAction.PLAY
                ? "已向 Salt 提交播放 [SUBMITTED]；请检查底部播放器和声音，提交不代表已发声。"
                : "已向 Salt 提交插播 [SUBMITTED]，不改变当前播放状态。";
    }
    private void queueFailed(Throwable failure) {
        submissionFailed=true; diagnosticFailure=DiagnosticFailure.QUEUE_SUBMIT;diagnosticFailureDetail=failureDetail(failure);
        status="播放提交失败 [QUEUE_SUBMIT/"+failure.getClass().getSimpleName()+"]，不自动重试。";
    }
    public synchronized void invalidate(String detail) {
        intent = null; token = ""; consumed = false; submissionFailed = false;
        preparedTarget = null;
        diagnosticFailure=DiagnosticFailure.NONE;diagnosticFailureDetail=DiagnosticFailureDetail.NONE;
        resolver.invalidate(detail); status = detail;
    }
    public synchronized void accountChanged(AccountPlatform changed) { if (platform == changed) invalidate("Account changed; old preparation retired."); }
    @Override public synchronized void close() { invalidate("Online playback disabled."); playbackWorker.shutdownNow(); resolver.close(); }
}
