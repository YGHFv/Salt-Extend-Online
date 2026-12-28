package io.github.yghfv.saltneri.plugin.auth;

/* QQ Music renewal follows the device-enrollment and LoginServer fallback order in the
 * community NeriPlayer QQ Music module (GPL-3.0, cwuom). Network work is bounded and fenced
 * by AccountCredentials; a successful renewal rotates credentials in place. */

import io.github.yghfv.saltneri.plugin.net.RequestScope;
import io.github.yghfv.saltneri.plugin.qqmusic.QqMusicHttp;
import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import static io.github.yghfv.saltneri.plugin.qqmusic.QqMusicHttp.object;

public final class QqMusicSessionRenewer {
    private static final String PHONE_AGENT = QqMusicHttp.PHONE_AGENT;
    private final Clock clock;
    private final QqMusicHttp http;

    public QqMusicSessionRenewer(Clock clock, QqMusicHttp http) {
        this.clock = clock;
        this.http = http;
    }

    public boolean renew(AccountCredentials account, boolean proactive, RequestScope request) throws IOException {
        if (account == null || !account.tryBeginQqMusicRenewal(clock.instant(), proactive)) return false;
        boolean terminal = false;
        boolean succeeded = false;
        try {
            var old = QqMusicLoginResponse.material(account);
            var guid = UUID.randomUUID().toString().replace("-", "");
            var failures = new ArrayList<Failure>();
            var device = enroll(guid, request);
            var ways = ways(old, device, guid);
            for (var way : ways) {
                check(account, request);
                try {
                    var data = call(way, account, request);
                    check(account, request);
                    var entries = QqMusicLoginResponse.renewalEntries(old, data, clock);
                    account.renewQqMusic(entries);
                    succeeded = true;
                    return true;
                } catch (QqMusicHttp.Rejected rejected) {
                    failures.add(new Failure(rejected.code(), rejected.businessRejection()));
                } catch (AuthFailure rejected) {
                    if (rejected.reason() == AuthFailure.Reason.IDENTITY) throw rejected;
                    Long code = rejected.code();
                    failures.add(new Failure(code == null ? -1 : code, false));
                } catch (CancellationException cancelled) {
                    throw cancelled;
                } catch (IOException temporary) {
                    failures.add(new Failure(-1, false));
                }
            }
            check(account, request);
            if (!failures.isEmpty() && failures.stream()
                    .allMatch(failure -> failure.business() && failure.code() > 0
                            && QqMusicHttp.terminalSessionCode(failure.code()))) {
                terminal = true;
                account.qqMusicRenewalRejected(clock.instant());
                throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE, AuthFailure.Reason.CREDENTIAL);
            }
            var last = failures.isEmpty() ? null : failures.getLast();
            if (last != null && last.code() > 0) {
                throw AuthFailure.code(AuthFailure.Stage.QQ_EXCHANGE, AuthFailure.Reason.API, last.code());
            }
            throw AuthFailure.of(AuthFailure.Stage.QQ_EXCHANGE, AuthFailure.Reason.NETWORK);
        } finally {
            if (!succeeded && !terminal) account.qqMusicRenewalFailed(clock.instant());
        }
    }

    private List<Way> ways(QqMusicLoginResponse.Material old, Device device, String guid) {
        var ways = new ArrayList<Way>();
        var phone = QqMusicHttp.phoneComm(old.userId(), old.key(), Integer.parseInt(old.type()), guid);
        if (device != null) {
            var comm = new LinkedHashMap<String, Object>(phone);
            comm.put("uid", device.uid());
            comm.put("sid", device.sid());
            comm.put("tmeLoginType", old.type());
            if (!old.openid().isEmpty()) comm.put("psrf_qqopenid", old.openid());
            if (old.accessUntil() > 0) comm.put("psrf_access_token_expiresAt", Long.toString(old.accessUntil()));
            var params = new LinkedHashMap<String, Object>();
            put(params, "openid", old.openid());
            put(params, "access_token", old.access());
            put(params, "refresh_token", old.refresh());
            params.put("expired_in", old.accessUntil());
            params.put("musicid", Long.parseLong(old.userId()));
            params.put("musickey", old.key());
            put(params, "refresh_key", old.refreshKey());
            params.put("loginMode", 2);
            ways.add(new Way("music.login.LoginServer", "Login", params, comm, PHONE_AGENT, false));
        }

        var full = new LinkedHashMap<String, Object>();
        if (old.type().equals("1")) {
            put(full, "openid", old.openid());
            put(full, "refresh_token", old.refresh());
            full.put("str_musicid", old.userId());
            full.put("musickey", old.key());
            put(full, "unionid", old.unionid());
            put(full, "refresh_key", old.refreshKey());
            full.put("loginMode", 2);
        } else {
            put(full, "openid", old.openid());
            put(full, "access_token", old.access());
            put(full, "refresh_token", old.refresh());
            full.put("expired_in", old.accessUntil());
            full.put("musicid", Long.parseLong(old.userId()));
            full.put("musickey", old.key());
            put(full, "refresh_key", old.refreshKey());
            full.put("loginMode", 2);
        }
        ways.add(new Way("music.login.LoginServer", "Login", full, phone, old.userAgent(), true));

        if (old.type().equals("2")) {
            var params = new LinkedHashMap<String, Object>();
            params.put("expired_in", 7776000);
            params.put("musicid", Long.parseLong(old.userId()));
            params.put("musickey", old.key());
            var comm = new LinkedHashMap<String, Object>();
            comm.put("ct", 24);
            comm.put("cv", 0);
            comm.put("platform", "yqq");
            comm.put("tmeLoginType", 2);
            comm.put("uin", old.userId());
            comm.put("g_tk", QqMusicQrClient.hash(old.key(), 5381));
            ways.add(new Way("QQConnectLogin.LoginServer", "QQLogin", params, comm, QqMusicHttp.AGENT, true));
        }
        return ways;
    }

    private Map<String, Object> call(Way way, AccountCredentials account, RequestScope request) throws IOException {
        return http.callWithComm(way.module(), way.method(), way.param(), way.comm(), account,
                way.includeCookie(), way.agent(), request);
    }

    private Device enroll(String guid, RequestScope request) {
        try {
            var comm = QqMusicHttp.phoneComm("0", "", 2, guid);
            var data = http.callWithComm("music.getSession.session", "GetSession",
                    Map.of("uid", "", "vkey", 0, "caller", 0), comm, null, false, PHONE_AGENT, request);
            var session = data.get("session") instanceof Map<?, ?> value ? object(value) : data;
            String uid = QqMusicHttp.sessionId(session, "uid");
            String sid = QqMusicHttp.sessionId(session, "sid");
            return uid.isEmpty() || sid.isEmpty() ? null : new Device(uid, sid);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    private void check(AccountCredentials account, RequestScope request) {
        request.check();
        if (!account.isActive()) throw new CancellationException("QQ account retired");
    }

    private static void put(Map<String, Object> values, String name, String value) {
        if (value != null && !value.isEmpty()) values.put(name, value);
    }

    private record Device(String uid, String sid) { }
    private record Failure(long code, boolean business) { }
    private record Way(String module, String method, Map<String, Object> param,
                       Map<String, Object> comm, String agent, boolean includeCookie) { }
}
