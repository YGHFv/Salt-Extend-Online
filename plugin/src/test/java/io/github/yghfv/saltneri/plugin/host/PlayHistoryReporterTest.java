package io.github.yghfv.saltneri.plugin.host;

import io.github.yghfv.saltneri.core.TrackKey;
import io.github.yghfv.saltneri.plugin.auth.AccountCredentials;
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import io.github.yghfv.saltneri.plugin.auth.ScopedCookies;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

public final class PlayHistoryReporterTest {
    private static final TrackKey SONG = TrackKey.netease("123");
    private static final TrackKey VIDEO = TrackKey.bilibili("BV17x411w7KC", 73);
    private static final TrackKey AUDIO = TrackKey.bilibiliAudio("au18112");
    private record Sent(AccountCredentials account, PlayHistoryReporter.Report report) { }
    private final LinkedBlockingQueue<Sent> sent = new LinkedBlockingQueue<>();
    private volatile AccountCredentials netease = account(AccountPlatform.NETEASE);
    private final AccountCredentials bili = account(AccountPlatform.BILIBILI);
    private long now;

    private PlayHistoryReporterTest() throws IOException { }

    private static AccountCredentials account(AccountPlatform platform) throws IOException {
        Clock clock = Clock.systemUTC();
        var cookies = new ScopedCookies(platform, clock);
        cookies.accept(platform.accountUri(), List.of(platform.loginCookie() + "=fixture; Path=/; Secure"));
        return new AccountCredentials(platform, "42", cookies.snapshot(), clock);
    }

    private AccountCredentials lookup(AccountPlatform platform) {
        return switch (platform) {
            case NETEASE -> netease;
            case BILIBILI -> bili;
            default -> throw new AssertionError("Unexpected platform");
        };
    }

    private void play(PlayHistoryReporter reporter, TrackKey key, long start, long end, long duration) {
        String scope = lookup(AccountPlatform.valueOf(key.platform().name())).accountScope();
        for (long position = start; position <= end; position += 250) {
            now += 250;
            reporter.sample(key, scope, true, position, duration, now);
        }
    }

    private void stop(PlayHistoryReporter reporter) {
        reporter.sample(null, null, false, 0, 0, now += 250);
    }

    private void expect(AccountCredentials account, TrackKey key, long listened, long position, long duration,
                        boolean completed) throws InterruptedException {
        var expected = new Sent(account, new PlayHistoryReporter.Report(key, listened, position, duration, completed));
        var actual = sent.poll(3, TimeUnit.SECONDS);
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", received " + actual);
    }

    private void playback() throws Exception {
        try (var reporter = new PlayHistoryReporter(this::lookup, () -> true,
                (account, report, request) -> sent.add(new Sent(account, report)))) {
            if (reporter.enabled()) throw new AssertionError("Enabled by default");
            play(reporter, SONG, 0, 40_000, 90_000);
            play(reporter, VIDEO, 0, 18_000, 90_000);
            reporter.configure(true, false);
            play(reporter, VIDEO, 0, 18_000, 90_000);
            play(reporter, SONG, 0, 29_750, 90_000);
            stop(reporter);
            play(reporter, SONG, 18_000, 20_000, 20_000);
            stop(reporter);
            play(reporter, SONG, 0, 10_000, 180_000);
            reporter.sample(SONG, netease.accountScope(), false, 10_000, 180_000, now += 250);
            now += 40_000;
            play(reporter, SONG, 10_000, 15_000, 180_000);
            reporter.sample(SONG, netease.accountScope(), true, 15_000, 180_000, now += 6000);
            play(reporter, SONG, 100_000, 115_000, 180_000);
            reporter.configure(true, true);
            play(reporter, VIDEO, 0, 15_000, 60_000);
            expect(netease, SONG, 30_000, 115_000, 180_000, false);
            expect(bili, VIDEO, 15_000, 15_000, 60_000, false);
            play(reporter, VIDEO, 15_250, 17_000, 60_000);
            reporter.sample(VIDEO, bili.accountScope(), false, 17_000, 60_000, now += 250);
            reporter.sample(VIDEO, bili.accountScope(), false, 17_000, 60_000, now += 250);
            expect(bili, VIDEO, 17_000, 17_000, 60_000, false);
            play(reporter, VIDEO, 55_000, 60_000, 60_000);
            reporter.sample(VIDEO, bili.accountScope(), false, 60_000, 60_000, now += 250);
            expect(bili, VIDEO, 22_000, 60_000, 60_000, true);
            play(reporter, VIDEO, 0, 3000, 60_000);
            play(reporter, SONG, 0, 20_000, 20_000);
            expect(bili, VIDEO, 3000, 3000, 60_000, false);
            play(reporter, SONG, 0, 20_000, 20_000);
            reporter.sample(SONG, netease.accountScope(), false, 20_000, 20_000, now += 250);
            expect(netease, SONG, 20_000, 20_000, 20_000, true);
            expect(netease, SONG, 20_000, 20_000, 20_000, true);
        }
    }

    private void revocation() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var reporter = new PlayHistoryReporter(this::lookup, () -> true, (account, report, request) -> {
            started.countDown();
            try {
                if (!release.await(3, TimeUnit.SECONDS)) throw new AssertionError("Send blocked");
            } catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
            request.check();
            sent.add(new Sent(account, report));
        })) {
            reporter.configure(true, true);
            play(reporter, VIDEO, 0, 15_000, 90_000);
            if (!started.await(3, TimeUnit.SECONDS)) throw new AssertionError("Missing heartbeat");
            play(reporter, VIDEO, 15_250, 30_000, 90_000);
            reporter.configure(true, false);
            reporter.configure(true, true);
            play(reporter, SONG, 0, 32_000, 90_000);
            stop(reporter);
            String stale = netease.accountScope();
            netease = account(AccountPlatform.NETEASE);
            for (int position = 0; position <= 35_000; position += 1000)
                reporter.sample(SONG, stale, true, position, 90_000, now += 1000);
            stop(reporter);
            play(reporter, SONG, 0, 25_000, 90_000);
            reporter.configure(false, true);
            reporter.configure(true, true);
            play(reporter, SONG, 25_000, 35_000, 90_000);
            stop(reporter);
            play(reporter, SONG, 0, 31_000, 90_000);
            netease.retire();
            stop(reporter);
            play(reporter, VIDEO, 0, 5000, 90_000);
            stop(reporter);
            release.countDown();
            expect(bili, VIDEO, 5000, 5000, 90_000, false);
        } finally { release.countDown(); }
    }

    private void audioHistory() throws Exception {
        try (var reporter = new PlayHistoryReporter(this::lookup, () -> true,
                (account, report, request) -> sent.add(new Sent(account, report)))) {
            reporter.configure(true, true);
            play(reporter, AUDIO, 0, 15_000, 60_000);
            expect(bili, AUDIO, 15_000, 15_000, 60_000, false);
            play(reporter, AUDIO, 15_250, 17_000, 60_000);
            reporter.sample(AUDIO, bili.accountScope(), false, 17_000, 60_000, now += 250);
            expect(bili, AUDIO, 17_000, 17_000, 60_000, false);
            play(reporter, AUDIO, 55_000, 60_000, 60_000);
            reporter.sample(AUDIO, bili.accountScope(), false, 60_000, 60_000, now += 250);
            expect(bili, AUDIO, 22_000, 60_000, 60_000, true);
            play(reporter, AUDIO, 0, 3000, 60_000);
            play(reporter, VIDEO, 0, 15_000, 60_000);
            expect(bili, AUDIO, 3000, 3000, 60_000, false);
            reporter.sample(VIDEO, bili.accountScope(), false, 15_000, 60_000, now += 250);
            expect(bili, VIDEO, 15_000, 15_000, 60_000, false);
            reporter.configure(true, false);
            play(reporter, AUDIO, 0, 30_000, 60_000);
            stop(reporter);
            if (sent.poll(200, TimeUnit.MILLISECONDS) != null) throw new AssertionError("Unexpected extra upload");
        }
    }

    public static void main(String[] args) throws Exception {
        var fixture = new PlayHistoryReporterTest();
        fixture.playback();
        fixture.revocation();
        fixture.audioHistory();
        System.out.println("PASS: play history timing, loops, consent and account changes (fake sender)");
    }
}
