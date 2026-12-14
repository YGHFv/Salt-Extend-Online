package io.github.yghfv.saltneri.plugin.net;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class TunDirect implements PinnedHttpsConnection.Resolver {
    private record Provider(String host, String address) { }
    private record Key(InetAddress local, String host) { }
    record Answer(List<InetAddress> addresses, long ttl) { }
    private record Cached(Answer answer, long expires) { }
    private static final List<Provider> PROVIDERS = List.of(new Provider("dns.alidns.com", "223.5.5.5"),
            new Provider("doh.pub", "1.12.12.12"));
    private static final LinkedHashMap<Key, Cached> CACHE = new LinkedHashMap<>();
    private static final int MAX_BYTES = 32768;
    private volatile PinnedHttpsConnection pending;
    private volatile boolean cancelled;
    private InetAddress local;

    static synchronized void clear() { CACHE.clear(); }
    private static synchronized Answer cached(Key key) {
        var entry = CACHE.get(key);
        return entry != null && System.nanoTime() - entry.expires < 0 ? entry.answer : null;
    }
    private static synchronized void remember(Key key, Answer answer) {
        if (answer.ttl <= 0) return;
        CACHE.put(key, new Cached(answer, System.nanoTime() + TimeUnit.SECONDS.toNanos(answer.ttl)));
        if (CACHE.size() > 128) CACHE.pollFirstEntry();
    }

    private static InetAddress[] interfaces() throws IOException {
        try {
            return (InetAddress[])Class.forName("io.github.yghfv.saltneri.plugin.net.WindowsPhysicalNetwork")
                    .getDeclaredMethod("addresses").invoke(null);
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IOException("无法读取 Windows 物理网卡", failure);
        }
    }

    @Override public InetAddress localAddress() { return local; }
    @Override public void cancel() {
        cancelled = true;
        var request = pending;
        if (request != null) request.disconnect();
    }

    @Override public InetAddress[] resolve(String host) throws IOException {
        return resolve(host, interfaces(), this::lookup);
    }

    @FunctionalInterface interface Lookup {
        Answer query(InetAddress source, String host, String server, String address) throws IOException;
    }

    InetAddress[] resolve(String host, InetAddress[] sources, Lookup lookup) throws IOException {
        host = host.toLowerCase(Locale.ROOT);
        if (sources.length == 0) throw new IOException("TUN 兼容直连需要已联网的 IPv4 有线或无线网卡");
        if (host.length() > 253 || !host.matches("[a-z0-9.-]+")) throw new IOException("Invalid DNS name");
        IOException last = null;
        for (InetAddress source : sources) {
            Key key = new Key(source, host);
            Answer answer = cached(key);
            if (answer != null) {
                local = source;
                return answer.addresses.toArray(InetAddress[]::new);
            }
        }
        for (var provider : PROVIDERS) {
            for (int index = 0; index < Math.min(3, sources.length); index++) {
                if (cancelled) throw new IOException("DNS query cancelled");
                InetAddress source = sources[index];
                try {
                    Answer answer = lookup.query(source, host, provider.host, provider.address);
                    if (cancelled) throw new IOException("DNS query cancelled");
                    local = source;
                    remember(new Key(source, host), answer);
                    return answer.addresses.toArray(InetAddress[]::new);
                } catch (IOException failure) { last = failure; }
            }
        }
        throw new IOException("TUN 兼容直连无法通过物理网卡解析域名", last);
    }

    private Answer lookup(InetAddress source, String host, String server, String address) throws IOException {
        var endpoint = URI.create("https://" + server + "/resolve?name=" + host + "&type=A");
        var request = new PinnedHttpsConnection(endpoint, new PinnedHttpsConnection.Resolver() {
            @Override public InetAddress[] resolve(String name) {
                return new InetAddress[]{Inet4Address.ofLiteral(address)};
            }
            @Override public InetAddress localAddress() { return source; }
        }, PinnedHttpsConnection.tlsSockets());
        pending = request;
        try {
            if (cancelled) throw new IOException("DNS query cancelled");
            request.setConnectTimeout(2000);
            request.setReadTimeout(2500);
            request.setRequestProperty("Accept", "application/dns-json");
            if (request.getResponseCode() != 200) throw new IOException("DNS service unavailable");
            return parse(host, request.getInputStream().readNBytes(MAX_BYTES + 1));
        } finally {
            request.disconnect();
            pending = null;
        }
    }

    static Answer parse(String host, byte[] bytes) throws IOException {
        if (bytes.length > MAX_BYTES) throw new IOException("Oversized DNS response");
        var response = BoundedJson.object(BoundedJson.parse(bytes));
        Object question = response.get("Question");
        if (question instanceof List<?> items && items.size() == 1) question = items.getFirst();
        var asked = BoundedJson.object(question);
        if (BoundedJson.integer(response.get("Status")) != 0 || !Boolean.FALSE.equals(response.get("TC"))
                || BoundedJson.integer(asked.get("type")) != 1 || !matches(asked.get("name"), host))
            throw new IOException("Unexpected DNS response");
        var addresses = new ArrayList<InetAddress>();
        long ttl = 60;
        String owner = host;
        for (Object item : BoundedJson.array(response.get("Answer"))) {
            var record = BoundedJson.object(item);
            if (!matches(record.get("name"), owner)) throw new IOException("Unrelated DNS record");
            long type = BoundedJson.integer(record.get("type"));
            String data = BoundedJson.string(record.get("data"));
            ttl = Math.min(ttl, BoundedJson.integer(record.get("TTL")));
            if (type == 5 && addresses.isEmpty()) {
                owner = data.endsWith(".") ? data.substring(0, data.length() - 1) : data;
            } else if (type == 1) {
                InetAddress address;
                try { address = Inet4Address.ofLiteral(data); }
                catch (IllegalArgumentException failure) { throw new IOException("Invalid DNS address"); }
                if (!PinnedHttpsConnection.isPublic(address)) throw new IOException("Private upstream address rejected");
                addresses.add(address);
            } else throw new IOException("Unexpected DNS record");
        }
        if (addresses.isEmpty()) throw new IOException("No public IPv4 address");
        return new Answer(List.copyOf(addresses), ttl);
    }

    private static boolean matches(Object name, String host) throws IOException {
        String value = BoundedJson.string(name);
        return value.equalsIgnoreCase(host) || value.equalsIgnoreCase(host + ".");
    }
}
