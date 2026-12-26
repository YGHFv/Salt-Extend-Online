package io.github.yghfv.saltneri.plugin.host;

import io.github.yghfv.saltneri.core.TrackKey;
import io.github.yghfv.saltneri.plugin.auth.AccountCredentials;
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import io.github.yghfv.saltneri.plugin.bilibili.BiliClient;
import io.github.yghfv.saltneri.plugin.net.RequestScope;
import io.github.yghfv.saltneri.plugin.netease.NeteaseScrobbleUploader;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

final class PlayHistoryReporter implements AutoCloseable {
    record Report(TrackKey key, long listenedMs, long positionMs, long durationMs, boolean completed) { }
    interface Sender { void send(AccountCredentials account, Report report, RequestScope request) throws IOException; }

    private static final class Listen {
        final TrackKey key;
        final AccountCredentials account;
        final Object consent;
        long position, duration, lastMovement, listened, lastReport;
        boolean playing;

        Listen(TrackKey key, AccountCredentials account, Object consent) {
            this.key = key;
            this.account = account;
            this.consent = consent;
        }

        boolean nearEnd() {
            return duration > 0 && position >= duration - Math.min(3000, duration / 10);
        }
    }

    private final Function<AccountPlatform, AccountCredentials> accounts;
    private final BooleanSupplier active;
    private final Sender sender;
    private final ThreadPoolExecutor uploads = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), Thread.ofPlatform().daemon().name("salt-play-history").factory(),
            new ThreadPoolExecutor.DiscardOldestPolicy());
    private volatile Object neteaseConsent, biliConsent;
    private Listen current;
    private boolean closed;

    PlayHistoryReporter(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier active) {
        this(accounts, active, new Sender() {
            private AccountCredentials biliOwner;
            private BiliClient biliClient;
            @Override public void send(AccountCredentials account, Report report, RequestScope request) throws IOException {
                if (account.platform() == AccountPlatform.NETEASE) {
                    new NeteaseScrobbleUploader().upload(account, Long.parseLong(report.key().remoteId()),
                            Math.max(1, report.listenedMs() / 1000), report.durationMs() / 1000, report.completed(), request);
                } else {
                    if (biliOwner != account) { biliOwner = account; biliClient = new BiliClient(account); }
                    biliClient.reportPlayHeartbeat(report.key(), report.completed() ? -1 : report.positionMs() / 1000, request);
                }
            }
        });
    }

    PlayHistoryReporter(Function<AccountPlatform, AccountCredentials> accounts, BooleanSupplier active, Sender sender) {
        this.accounts = accounts;
        this.active = active;
        this.sender = sender;
        uploads.allowCoreThreadTimeOut(true);
    }

    synchronized void configure(boolean netease, boolean bili) {
        if (closed) return;
        if (netease != (neteaseConsent != null)) neteaseConsent = netease ? new Object() : null;
        if (bili != (biliConsent != null)) biliConsent = bili ? new Object() : null;
        if (current != null && consent(current.key) != current.consent) current = null;
    }

    boolean enabled() { return neteaseConsent != null || biliConsent != null; }

    private Object consent(TrackKey key) {
        if (key == null) return null;
        return switch (key.platform()) {
            case NETEASE -> neteaseConsent;
            case BILIBILI -> biliConsent;
            default -> null;
        };
    }

    void sample(TrackKey key, String scope, boolean playing, long position, long duration, long now) {
        Object permission = consent(key);
        var account = permission == null ? null : accounts.apply(AccountPlatform.valueOf(key.platform().name()));
        if (account != null && (!account.accountScope().equals(scope) || !account.isActive())) account = null;
        synchronized (this) {
            if (closed || permission != consent(key)) return;
            if (current != null && (!current.key.equals(key) || current.account != account)) {
                report(current, current.nearEnd());
                current = null;
            }
            if (account == null) return;
            position = Math.max(0, position);
            if (current != null && current.nearEnd() && position < current.position && position <= 1000
                    && current.listened * 2 >= current.duration) {
                report(current, true);
                current = null;
            }
            if (current == null) {
                if (!playing) return;
                current = new Listen(key, account, permission);
            }
            var listen = current;
            long movement = position - listen.position;
            if (listen.playing && movement != 0) {
                long elapsed = now - listen.lastMovement;
                if (elapsed > 0 && elapsed <= 2500 && movement > 0 && movement <= elapsed * 4 + 250)
                    listen.listened += elapsed;
            }
            if (!listen.playing || movement != 0) listen.lastMovement = now;
            boolean paused = listen.playing && !playing;
            listen.playing = playing;
            listen.position = position;
            if (duration > 0) listen.duration = duration;
            if (paused && listen.nearEnd()) {
                report(listen, true);
                current = null;
            } else if (key.platform() == TrackKey.Platform.BILIBILI && (paused || listen.listened - listen.lastReport >= 15_000)) {
                report(listen, false);
            }
        }
    }

    private void report(Listen listen, boolean completed) {
        if (listen.listened == 0) return;
        if (listen.key.platform() == TrackKey.Platform.NETEASE) {
            if (listen.listened < 30_000 && !(completed && listen.listened * 2 >= listen.duration)) return;
        } else if (!completed && listen.lastReport == listen.listened) return;
        listen.lastReport = listen.listened;
        var report = new Report(listen.key, listen.listened, listen.position, listen.duration, completed);
        uploads.execute(() -> {
            try (var request = new RequestScope(() -> consent(listen.key) == listen.consent && active.getAsBoolean()
                    && listen.account.isActive() && accounts.apply(listen.account.platform()) == listen.account, 20_000)) {
                request.check();
                sender.send(listen.account, report, request);
            } catch (CancellationException ignored) {
            } catch (IOException | RuntimeException failure) {
                System.getLogger(PlayHistoryReporter.class.getName()).log(System.Logger.Level.WARNING,
                        "History upload failed for {0}: {1}", listen.key.platform(), failure.getClass().getSimpleName());
            }
        });
    }

    @Override public synchronized void close() {
        configure(false, false);
        closed = true;
        uploads.shutdownNow();
    }
}
