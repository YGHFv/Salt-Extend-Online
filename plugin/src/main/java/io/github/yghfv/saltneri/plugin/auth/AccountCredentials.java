package io.github.yghfv.saltneri.plugin.auth;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** A verified account revision. Old revisions are invalid after replacement, logout or disable. */
public final class AccountCredentials {
    public record Profile(String name, URI avatar) {
        public static Profile from(AccountPlatform platform, Object name, Object avatar) {
            String label = name instanceof String text && text.length() <= 128 && text.chars().noneMatch(Character::isISOControl) ? text : "";
            URI image = avatar instanceof String text ? io.github.yghfv.saltneri.plugin.library.CoverSource.parse(platform, text) : null;
            return new Profile(label, image);
        }
        @Override public String toString() { return "AccountProfile[redacted]"; }
    }
    private final AccountPlatform platform;
    private final String userId;
    private final String scope;
    private final ScopedCookies cookies;
    private final Profile profile;
    private final String userAgent;
    private final Clock clock;
    private final String revision = UUID.randomUUID().toString();
    private final AtomicBoolean active = new AtomicBoolean(true);
    private volatile Instant sessionChangedAt;
    private volatile Instant qqMusicRetryAfter = Instant.EPOCH;
    private volatile boolean qqMusicRenewalInFlight;
    private volatile int qqMusicRotation;
    /** A successful Bilibili /nav identity check on this exact in-memory revision. */
    public record BiliNavigation(Instant checkedAt,String mixin) {}
    private volatile BiliNavigation biliNavigation;
    public void verifiedBiliNavigation(Instant time,String mixin) {
        if(platform==AccountPlatform.BILIBILI && isActive())biliNavigation=new BiliNavigation(time,mixin);
    }
    public BiliNavigation recentBiliNavigation(Instant now,int seconds) {
        BiliNavigation nav=biliNavigation;
        return nav!=null && !now.isBefore(nav.checkedAt()) && now.isBefore(nav.checkedAt().plusSeconds(seconds)) && isActive()?nav:null;
    }
    public AccountCredentials(AccountPlatform platform, String userId, List<ScopedCookies.Entry> entries, Clock clock) throws IOException {
        this(platform, userId, entries, clock, new Profile("", null));
    }
    public AccountCredentials(AccountPlatform platform, String userId, List<ScopedCookies.Entry> entries, Clock clock, Profile profile) throws IOException {
        this(platform, userId, entries, clock, profile, AuthHttp.DEFAULT_USER_AGENT);
    }
    public AccountCredentials(AccountPlatform platform, String userId, List<ScopedCookies.Entry> entries, Clock clock, Profile profile, String userAgent) throws IOException {
        this(platform, userId, entries, clock, profile, userAgent, null);
    }
    AccountCredentials(AccountPlatform platform, String userId, List<ScopedCookies.Entry> entries, Clock clock,
                       Profile profile, String userAgent, Instant sessionChangedAt) throws IOException {
        if (userId == null || !userId.matches("[1-9][0-9]{0,18}")) throw new IOException("Invalid verified account identity");
        try { Long.parseLong(userId); } catch (NumberFormatException error) { throw new IOException("Invalid verified account identity"); }
        if (!AuthHttp.validUserAgent(userAgent)) throw new IOException("Invalid account browser context");
        this.clock = clock;
        this.userAgent = userAgent;
        this.platform = platform; this.userId = userId; scope = platform.name().toLowerCase(java.util.Locale.ROOT) + ":account:" + userId + ":" + UUID.randomUUID();
        this.profile = Profile.from(platform, profile.name(), profile.avatar() == null ? null : profile.avatar().toString());
        cookies = new ScopedCookies(platform, clock); cookies.restore(entries);
        if (cookies.value(accountUri(), platform.loginCookie()).isEmpty()) throw new IOException("Confirmed login has no usable account credential");
        this.sessionChangedAt = initialSessionTime(platform, cookies, clock, sessionChangedAt);
    }
    private URI accountUri() { return platform.accountUri(); }
    private static Instant initialSessionTime(AccountPlatform platform, ScopedCookies cookies, Clock clock, Instant supplied) {
        Instant now = clock.instant();
        if (supplied != null) return supplied.isAfter(now) ? now : supplied;
        if (platform == AccountPlatform.QQMUSIC) try {
            String created = cookies.value(platform.accountUri(), "psrf_musickey_createtime");
            if (created.matches("[1-9][0-9]{0,15}")) {
                long seconds = Long.parseLong(created);
                if (seconds > 1_000_000_000_000L) seconds /= 1000;
                if (seconds > 0 && seconds <= 10_000_000_000L) {
                    Instant time = Instant.ofEpochSecond(seconds);
                    if (!time.isAfter(now)) return time;
                }
            }
        } catch (IOException | java.time.DateTimeException ignored) { }
        return now;
    }
    public AccountPlatform platform() { return platform; }
    public String userId() { return userId; }
    public Profile profile() { return profile; }
    public String userAgent() { return userAgent; }
    public String revision() { return revision; }
    public String accountScope() { return scope; }
    public Instant sessionChangedAt() { return sessionChangedAt; }
    public int qqMusicRotation() { return qqMusicRotation; }
    public boolean isActive() {
        if (!active.get()) return false;
        try { if (cookies.value(accountUri(), platform.loginCookie()).isEmpty()) { retire(); return false; } }
        catch (IOException impossible) { retire(); return false; } return active.get();
    }
    public String header(URI target) throws IOException {
        if (!isActive()) throw new IOException("Account session revoked or expired"); return cookies.header(target);
    }
    public List<ScopedCookies.Entry> cookieSnapshot() throws IOException { if (!isActive()) throw new IOException("Account session revoked or expired"); return cookies.snapshot(); }
    public synchronized boolean qqMusicRenewalDue(Instant now) {
        if (platform != AccountPlatform.QQMUSIC || !isActive() || qqMusicRenewalInFlight || now.isBefore(qqMusicRetryAfter)) return false;
        try {
            Instant due = qqMusicRenewalAt(); return due != null && !now.isBefore(due);
        } catch (IOException impossible) { return false; }
    }
    /**
     * Reserve one QQ renewal attempt without holding a lock during network I/O.
     * Explicitly rejected playback calls also honor the three-minute post-login/renewal guard.
     */
    public synchronized boolean tryBeginQqMusicRenewal(Instant now, boolean proactive) {
        if (platform != AccountPlatform.QQMUSIC || !isActive() || qqMusicRenewalInFlight || now.isBefore(qqMusicRetryAfter)) return false;
        if (proactive) {
            try {
                Instant due = qqMusicRenewalAt(); if (due == null || now.isBefore(due)) return false;
            } catch (IOException impossible) { return false; }
        } else if (now.isBefore(sessionChangedAt.plusSeconds(180))) return false;
        qqMusicRenewalInFlight = true; return true;
    }
    private Instant qqMusicRenewalAt() throws IOException {
        var entry = cookies.entry(accountUri(), "qqmusic_key");
        if (entry.isEmpty()) return null;
        Instant until = entry.get().expiry(), changed = sessionChangedAt;
        if (!changed.isBefore(until)) return until;
        long half = Duration.between(changed, until).toMillis() / 2;
        long margin = Math.min(Math.max(0, half), Duration.ofHours(24).toMillis());
        return until.minusMillis(margin);
    }
    /**
     * Atomically rotate verified QQ credentials in place. The revision and account scope remain
     * unchanged so active playback leases and prepared selections keep the same logical owner.
     * Callers must persist {@link #cookieSnapshot()} to encrypted storage when remember is enabled.
     */
    public synchronized void renewQqMusic(List<ScopedCookies.Entry> entries) throws IOException {
        if (platform != AccountPlatform.QQMUSIC || !isActive()) throw new IOException("QQ session renewal rejected");
        if (entries == null || entries.size() > 64) throw new IOException("Invalid renewed QQ credential");
        cookies.replaceQqMusicSession(entries);
        if (!isActive()) throw new IOException("Renewed QQ credential has no usable session");
        qqMusicRotation++;
        sessionChangedAt = clock.instant();
        qqMusicRetryAfter = Instant.EPOCH;
        qqMusicRenewalInFlight = false;
    }
    public synchronized void qqMusicRenewalFailed(Instant now) {
        qqMusicRenewalInFlight = false;
        if (platform == AccountPlatform.QQMUSIC) qqMusicRetryAfter = now.plusSeconds(300);
    }
    public synchronized void qqMusicRenewalRejected(Instant now) {
        qqMusicRenewalInFlight = false;
        if (platform == AccountPlatform.QQMUSIC) qqMusicRetryAfter = now.plusSeconds(300);
        retire();
    }
    public synchronized void retire() { active.set(false); cookies.clear(); }
    @Override public String toString() { return "AccountCredentials[" + platform + ", secrets redacted]"; }
}
