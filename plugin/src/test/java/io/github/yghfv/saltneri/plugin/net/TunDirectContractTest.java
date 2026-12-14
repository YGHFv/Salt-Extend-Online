package io.github.yghfv.saltneri.plugin.net;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class TunDirectContractTest {
    private static final String HOST = "api.bilibili.com";
    private static final String RESPONSE = """
        {"Status":0,"TC":false,"Question":{"name":"api.bilibili.com.","type":1},"Answer":[
        {"name":"api.bilibili.com.","type":5,"TTL":17,"data":"edge.example."},
        {"name":"edge.example.","type":1,"TTL":90,"data":"8.8.8.8"}]}
        """;
    private static final InetAddress WIFI = Inet4Address.ofLiteral("192.168.1.2");
    private static final InetAddress LAN = Inet4Address.ofLiteral("10.0.0.2");
    private static final InetAddress REMOTE = Inet4Address.ofLiteral("8.8.8.8");
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    @FunctionalInterface interface Attempt { void run() throws IOException; }
    private static void rejects(Attempt attempt) {
        try { attempt.run(); throw new AssertionError("Expected rejection"); }
        catch (IOException expected) { }
    }
    private static TunDirect.Answer parse(String text) throws IOException {
        return TunDirect.parse(HOST, text.getBytes(StandardCharsets.UTF_8));
    }
    private static void answers() throws IOException {
        var answer = parse(RESPONSE);
        check(answer.addresses().equals(List.of(REMOTE)) && answer.ttl() == 17);
        check(parse(RESPONSE.replace("\"Question\":{", "\"Question\":[{").replace("},\"Answer\"", "}],\"Answer\"")).equals(answer));
        check(parse(RESPONSE.replace("17", "3600")).ttl() == 60);
        for (String invalid : List.of("198.18.0.1", "10.10.1.1", "127.0.0.1", "::1", "edge.example", "100.64.0.1"))
            rejects(() -> parse(RESPONSE.replace("8.8.8.8", invalid)));
        rejects(() -> parse(RESPONSE.replace(HOST, "other.example")));
        rejects(() -> parse(RESPONSE.replace("\"name\":\"edge", "\"name\":\"unrelated")));
        rejects(() -> parse(RESPONSE.replace("false", "true")));
        rejects(() -> parse(RESPONSE.replace("Status\":0", "Status\":3")));
        rejects(() -> parse(RESPONSE + " ".repeat(32768)));
    }
    private static void routes() throws IOException {
        var attempts = new AtomicInteger();
        TunDirect.Lookup lookup = (source, host, server, address) -> {
            attempts.incrementAndGet();
            check(host.equals(HOST));
            if (server.equals("dns.alidns.com")) throw new IOException("Offline");
            check(server.equals("doh.pub") && address.equals("1.12.12.12"));
            return parse(RESPONSE);
        };
        TunDirect.clear();
        var wifi = new InetAddress[]{WIFI};
        rejects(() -> new TunDirect().resolve(HOST, new InetAddress[0], lookup));
        var cancelled = new TunDirect();
        cancelled.cancel();
        rejects(() -> cancelled.resolve(HOST, wifi, lookup));
        check(attempts.get() == 0);
        var route = new TunDirect();
        check(route.resolve(HOST, wifi, lookup)[0].equals(REMOTE));
        check(route.localAddress().equals(WIFI) && attempts.get() == 2);
        var cached = new TunDirect();
        check(cached.resolve(HOST, wifi, lookup)[0].equals(REMOTE));
        check(cached.localAddress().equals(WIFI) && attempts.get() == 2);
        var switched = new TunDirect();
        switched.resolve(HOST, new InetAddress[]{LAN}, lookup);
        check(switched.localAddress().equals(LAN) && attempts.get() == 4);
        SourceProxySettings.reset();
        rejects(() -> new TunDirect().resolve(HOST, wifi, (source, host, server, address) -> {throw new IOException();}));
        var multi = new TunDirect();
        multi.resolve(HOST, new InetAddress[]{LAN, WIFI}, (source, host, server, address) -> {
            if (source.equals(LAN)) throw new IOException();
            return parse(RESPONSE.replace("17", "0"));
        });
        check(multi.localAddress().equals(WIFI));
        new TunDirect().resolve(HOST, wifi, lookup);
        check(attempts.get() == 6);
        TunDirect.clear();
    }

    private static void binding() throws IOException {
        var bound = new AtomicInteger();
        var resolver = new PinnedHttpsConnection.Resolver() {
            public InetAddress[] resolve(String host) { return new InetAddress[]{REMOTE}; }
            public InetAddress localAddress() { return WIFI; }
            public void cancel() { bound.incrementAndGet(); }
        };
        var connection = new PinnedHttpsConnection(URI.create("https://" + HOST + "/"), resolver,
                new PinnedHttpsConnection.Sockets() {
            public Socket create() {
                return new Socket(Proxy.NO_PROXY) {
                    @Override public void bind(SocketAddress local) {
                        check(local.equals(new InetSocketAddress(WIFI, 0)));
                        bound.incrementAndGet();
                    }
                    @Override public void connect(SocketAddress target, int timeout) {
                        check(bound.get() == 1 && target.equals(new InetSocketAddress(REMOTE, 443)));
                    }
                    @Override public OutputStream getOutputStream() { return OutputStream.nullOutputStream(); }
                    @Override public InputStream getInputStream() {
                        return new ByteArrayInputStream("HTTP/1.1 204 OK\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    }
                };
            }
            public Socket secure(Socket socket, String host) { check(host.equals(HOST)); return socket; }
        });
        check(connection.getResponseCode() == 204 && !connection.usingProxy());
        connection.disconnect();
        check(bound.get() == 2);
    }
    public static void main(String[] args) throws IOException {
        answers();
        routes();
        binding();
        System.out.println("PASS: TUN direct DNS validation, fallback, per-interface cache, cancellation and binding");
    }
}
