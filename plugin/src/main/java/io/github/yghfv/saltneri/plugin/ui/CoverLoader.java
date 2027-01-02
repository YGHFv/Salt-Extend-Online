package io.github.yghfv.saltneri.plugin.ui;

import io.github.yghfv.saltneri.plugin.library.CoverSource;
import io.github.yghfv.saltneri.plugin.net.PinnedHttpsConnection;
import io.github.yghfv.saltneri.plugin.net.RequestScope;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Separate list/playback image budgets: isolated HTTPS, no cookies or shared disk cache. */
public final class CoverLoader implements AutoCloseable {
    @FunctionalInterface public interface Opener { HttpURLConnection open(URI uri) throws IOException; }
    @FunctionalInterface public interface Source { URI resolve(RequestScope request) throws IOException; }
    public static final int LIST_EDGE = 480;
    static final int PARALLEL_LOADS = 6;
    static final int THUMBNAIL_ENTRIES = 256;
    private static final int MAX_BYTES = 1048576, MAX_ENTRIES = 20;
    private final Opener opener;
    private final ThreadPoolExecutor worker;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private record Thumbnail(byte[] png,long until) { }
    private final LinkedHashMap<URI,Thumbnail> thumbnails=new LinkedHashMap<>(32,0.75f,true);
    private final Map<URI,CompletableFuture<byte[]>> loading=new HashMap<>();
    private long thumbnailBytes, revision;
    private volatile boolean closed;
    private static final class Entry {
        final BooleanSupplier valid;
        volatile byte[] png;
        volatile RequestScope request;
        Future<?> future;
        volatile boolean retired;
        Entry(BooleanSupplier valid) { this.valid = valid; }
        boolean active() { try { return !retired && valid.getAsBoolean(); } catch (RuntimeException error) { return false; } }
        void cancel() { retired = true; png = null; if (request != null) request.close(); if (future != null) future.cancel(true); }
    }
    public CoverLoader() { this(PinnedHttpsConnection::new); }
    public CoverLoader(Opener opener) {
        this.opener = opener;
        worker = new ThreadPoolExecutor(PARALLEL_LOADS, PARALLEL_LOADS, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(20), r -> {
            Thread thread = new Thread(r, "salt-neri-cover"); thread.setDaemon(true); return thread;
        });
    }
    public byte[] request(String token, URI source, BooleanSupplier valid) {
        return requestSource(token, source, scope -> source, null, valid);
    }
    public synchronized byte[] requestSource(String token, Source source, BooleanSupplier valid) {
        return requestSource(token, source, null, valid);
    }
    public synchronized byte[] requestSource(String token, Source source, Source fallback, BooleanSupplier valid) {
        return requestSource(token,null,source,fallback,valid);
    }
    /** Cache hits bypass worker queues, including when another page currently occupies every worker. */
    public synchronized byte[] requestSource(String token,URI known,Source source,Source fallback,BooleanSupplier valid) {
        if (closed || source == null) return null;
        Entry entry = entries.get(token);
        if (entry != null && !entry.active()) {
            entries.remove(token);
            entry.cancel();
            worker.purge();
            entry = null;
        }
        if (!valid.getAsBoolean()) return null;
        URI original=CoverSource.original(known);
        byte[] cached=original==null?null:cached(original);
        if(cached!=null) return cached;
        if (entry != null) return entry.png;
        // Polling a visible row must not revalidate every other row under the loader lock.
        if (entries.values().removeIf(row -> {
            if (row.active()) return false;
            row.cancel();
            return true;
        })) worker.purge();
        if (entries.size() >= MAX_ENTRIES) {
            var retired=entries.entrySet().iterator();
            while(retired.hasNext()) {
                Entry row=retired.next().getValue();
                if(row.future!=null && row.future.isDone()) {row.cancel();retired.remove();break;}
            }
            if(entries.size()>=MAX_ENTRIES)return null;
        }
        Entry next = new Entry(valid); entries.put(token, next);
        try { next.future = worker.submit(() -> {
            try (RequestScope scope = new RequestScope(() -> !closed && next.active())) {
                next.request = scope; scope.check(); URI uri = source.resolve(scope); scope.check();
                if (uri == null) return;
                byte[] png;
                try { png = load(uri, scope); }
                catch (IOException unavailable) {
                    scope.check(); URI alternate = fallback == null ? null : fallback.resolve(scope); scope.check();
                    if (alternate == null || alternate.equals(uri)) throw unavailable;
                    png = load(alternate, scope);
                }
                scope.check();
                synchronized (CoverLoader.this) { if (!closed && entries.get(token) == next && next.active()) next.png = png; }
            } catch (IOException | RuntimeException ignored) { /* A failed image is a placeholder, never an audio failure/retry. */ }
            finally { next.request = null; }
        }); } catch (RejectedExecutionException ignored) { next.cancel(); entries.remove(token); }
        return null;
    }
    public byte[] load(URI source, RequestScope scope) throws IOException {
        URI original=CoverSource.original(source); if(original==null) throw invalid(); scope.check();
        long captured;CompletableFuture<byte[]> pending;
        synchronized(this) {
            if(closed) throw invalid(); captured=revision;
        }
        for(;;) {
            scope.check();
            synchronized(this) {
                if(closed || captured!=revision) throw new CancellationException("Cover cache cleared");
                byte[] hit=cached(original);if(hit!=null)return hit;
                pending=loading.get(original);
                if(pending==null) {pending=new CompletableFuture<>();loading.put(original,pending);break;}
            }
            try {
                byte[] png=pending.get(50,TimeUnit.MILLISECONDS);scope.check();
                synchronized(this) {if(closed || captured!=revision)throw new CancellationException("Cover cache cleared");}
                return png;
            }
            catch(TimeoutException ignored) { }
            catch(InterruptedException error){Thread.currentThread().interrupt();scope.check();throw invalid();}
            catch(ExecutionException error){scope.check();throw invalid();}
            // The old page may own the shared download. A still-valid row takes over after cancellation.
            catch(CancellationException error){scope.check();}
        }
        try {
            URI thumbnail=CoverSource.thumbnail(original,LIST_EDGE);
            byte[] png;
            try {png=load(thumbnail,scope,LIST_EDGE,8*MAX_BYTES);}
            catch(IOException unsupported) {
                scope.check();
                URI alternate=thumbnail.equals(original)?CoverSource.playbackFallback(original):original;
                if(alternate==null)throw unsupported;
                png=load(alternate,scope,LIST_EDGE,8*MAX_BYTES);
            }
            scope.check();
            synchronized(this) {
                if(closed || captured!=revision)throw new CancellationException("Cover cache cleared");
                var previous=thumbnails.put(original,new Thumbnail(png,System.nanoTime()+TimeUnit.MINUTES.toNanos(30)));
                thumbnailBytes+=png.length-(previous==null?0:previous.png().length);
                while(thumbnails.size()>THUMBNAIL_ENTRIES || thumbnailBytes>48L*MAX_BYTES) {
                    var eldest=thumbnails.pollFirstEntry(); thumbnailBytes-=eldest.getValue().png().length;
                }
            }
            pending.complete(png);return png;
        } catch(IOException | RuntimeException | Error failure){
            synchronized(this){loading.remove(original,pending);}
            pending.completeExceptionally(failure);throw failure;
        }
        finally {synchronized(this){loading.remove(original,pending);}}
    }
    private byte[] cached(URI original) {
        var hit=thumbnails.get(original);
        if(hit==null)return null;
        if(System.nanoTime()<hit.until())return hit.png();
        thumbnails.remove(original);thumbnailBytes-=hit.png().length;return null;
    }
    public byte[] loadPlayback(URI source, RequestScope scope) throws IOException {
        URI original = CoverSource.original(source);
        if (original == null) throw invalid();
        URI image=CoverSource.playback(original);
        try {return load(image, scope, 1024, 8 * MAX_BYTES);}
        catch(IOException unavailable) {
            scope.check();URI fallback=image.equals(original)?CoverSource.playbackFallback(original):original;
            if(fallback==null)throw unavailable;
            return load(fallback,scope,1024,8*MAX_BYTES);
        }
    }
    public byte[] loadPlayback(URI source,RequestScope scope,CoverMode mode) throws IOException {
        byte[] png=loadPlayback(source,scope);
        if(mode==CoverMode.FIT) return png;
        BufferedImage image=ImageIO.read(new ByteArrayInputStream(png));
        int edge=Math.min(image.getWidth(),image.getHeight());
        var crop=image.getSubimage(mode.left(image.getWidth(),image.getHeight()),(image.getHeight()-edge)/2,edge,edge);
        var bytes=new ByteArrayOutputStream(); ImageIO.write(crop,"png",bytes); scope.check(); return bytes.toByteArray();
    }
    private byte[] load(URI source, RequestScope scope, int edge, int maxBytes) throws IOException {
        if (CoverSource.original(source) == null) throw invalid();
        scope.check(); HttpURLConnection connection = opener.open(source); scope.attach(connection);
        byte[] encoded;
        try {
            connection.setInstanceFollowRedirects(false); connection.setUseCaches(false); connection.setConnectTimeout(5000); connection.setReadTimeout(5000);
            connection.setRequestMethod("GET"); connection.setRequestProperty("Accept", "image/jpeg,image/jpg,image/png,image/webp");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 SaltExtendOnline/0.7.8");
            connection.setRequestProperty("Referer", CoverSource.parse(io.github.yghfv.saltneri.plugin.auth.AccountPlatform.QQMUSIC,source.toString())!=null
                    ? "https://y.qq.com/" : CoverSource.parse(io.github.yghfv.saltneri.plugin.auth.AccountPlatform.KUGOU,source.toString())!=null
                        ? "https://www.kugou.com/" : source.getHost().endsWith(".music.126.net") ? "https://music.163.com/" : "https://www.bilibili.com/");
            if (connection.getResponseCode() != 200 || connection.getContentLengthLong() > maxBytes) throw invalid();
            String type = connection.getHeaderField("Content-Type"), encoding = connection.getHeaderField("Content-Encoding");
            // NetEase's image CDN labels real JPEGs image/jpg; the bounded decoder still validates the bytes.
            if (type == null || !Set.of("image/jpeg", "image/jpg", "image/png", "image/webp").contains(type.split(";",2)[0].trim().toLowerCase(Locale.ROOT))
                    || encoding != null && !encoding.equalsIgnoreCase("identity")) throw invalid();
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (;;) { scope.check(); int count = input.read(buffer, 0, Math.min(buffer.length, maxBytes - bytes.size() + 1));
                    if (count < 0) break; if (bytes.size() + count > maxBytes) throw invalid(); bytes.write(buffer, 0, count); }
                encoded = bytes.toByteArray();
            }
        } finally { scope.release(connection); }
        scope.check();
        if (edge == LIST_EDGE) return listThumbnail(encoded, scope);
        if (encoded.length >= 12 && encoded[0] == 'R' && encoded[1] == 'I' && encoded[2] == 'F' && encoded[3] == 'F'
                && encoded[8] == 'W' && encoded[9] == 'E' && encoded[10] == 'B' && encoded[11] == 'P') return webp(encoded, edge, scope);
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(encoded))) {
            var readers = ImageIO.getImageReaders(input); if (!readers.hasNext()) throw invalid();
            var reader = readers.next();
            try {
                if (!Set.of("png", "jpeg").contains(reader.getFormatName().toLowerCase(Locale.ROOT))) throw invalid();
                reader.setInput(input, true, true); int width = reader.getWidth(0), height = reader.getHeight(0);
                dimensions(width, height);
                double scale = Math.min(1.0, (double)edge / Math.max(width, height));
                int outWidth = Math.max(1, (int)Math.round(width * scale)), outHeight = Math.max(1, (int)Math.round(height * scale));
                var param = reader.getDefaultReadParam(); int sample = Math.max(1, Math.max(width, height) / (edge * 2)); param.setSourceSubsampling(sample, sample, 0, 0);
                BufferedImage image = reader.read(0, param); scope.check();
                BufferedImage thumbnail = new BufferedImage(outWidth, outHeight, BufferedImage.TYPE_INT_ARGB);
                var graphics = thumbnail.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    graphics.drawImage(image, 0, 0, outWidth, outHeight, null);
                } finally { graphics.dispose(); image.flush(); }
                try (ByteArrayOutputStream png = new ByteArrayOutputStream()) {
                    if (!ImageIO.write(thumbnail, "png", png)) throw invalid(); scope.check(); return png.toByteArray();
                } finally { thumbnail.flush(); }
            } finally { reader.dispose(); }
        }
    }
    /** Validate on the worker, retaining compact JPEG/PNG bytes when the CDN already sized the image. */
    private static byte[] listThumbnail(byte[] encoded, RequestScope scope) throws IOException {
        try (var data = org.jetbrains.skia.Data.Companion.makeFromBytes(encoded, 0, encoded.length);
             var codec = org.jetbrains.skia.Codec.Companion.makeFromData(data);
             var bitmap = new org.jetbrains.skia.Bitmap()) {
            var format = codec.getEncodedImageFormat();
            if (format != org.jetbrains.skia.EncodedImageFormat.JPEG
                    && format != org.jetbrains.skia.EncodedImageFormat.PNG
                    && format != org.jetbrains.skia.EncodedImageFormat.WEBP) throw invalid();
            int width = codec.getWidth(), height = codec.getHeight();
            dimensions(width, height);
            scope.check();
            if (!bitmap.allocN32Pixels(width, height, false)) throw invalid();
            codec.readPixels(bitmap);
            scope.check();
            if (width <= LIST_EDGE && height <= LIST_EDGE) {
                if (format != org.jetbrains.skia.EncodedImageFormat.WEBP) return encoded;
                return png(bitmap, scope);
            }
            double scale = (double) LIST_EDGE / Math.max(width, height);
            try (var reduced = new org.jetbrains.skia.Bitmap()) {
                if (!reduced.allocN32Pixels(Math.max(1, (int)Math.round(width * scale)),
                        Math.max(1, (int)Math.round(height * scale)), false)) throw invalid();
                try (var source = bitmap.peekPixels(); var target = reduced.peekPixels()) {
                    if (!source.scalePixels(target, org.jetbrains.skia.SamplingMode.Companion.getCATMULL_ROM())) throw invalid();
                }
                scope.check();
                return png(reduced, scope);
            }
        } catch (RuntimeException | LinkageError failure) {
            scope.check();
            throw invalid();
        }
    }
    private static byte[] png(org.jetbrains.skia.Bitmap bitmap, RequestScope scope) throws IOException {
        try (var image = org.jetbrains.skia.Image.Companion.makeFromBitmap(bitmap.setImmutable());
             var data = image.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG, 100, 0)) {
            if (data == null) throw invalid();
            scope.check();
            return data.getBytes();
        }
    }
    private static void dimensions(int width, int height) throws IOException {
        if (width < 1 || height < 1 || width > 4096 || height > 4096 || (long)width * height > 16000000) throw invalid();
    }
    private static byte[] webp(byte[] encoded, int edge, RequestScope scope) throws IOException {
        // ImageIO has no bundled WebP reader; reuse Salt's Skia only after checking codec dimensions.
        try (var data = org.jetbrains.skia.Data.Companion.makeFromBytes(encoded, 0, encoded.length);
             var codec = org.jetbrains.skia.Codec.Companion.makeFromData(data)) {
            int width = codec.getWidth(), height = codec.getHeight(); dimensions(width, height); scope.check();
            double scale = Math.min(1.0, (double)edge / Math.max(width, height));
            int outWidth = Math.max(1, (int)Math.round(width * scale)), outHeight = Math.max(1, (int)Math.round(height * scale));
            try (var bitmap = codec.readPixels(); var image = org.jetbrains.skia.Image.Companion.makeFromBitmap(bitmap);
                 var surface = org.jetbrains.skia.Surface.Companion.makeRasterN32Premul(outWidth, outHeight)) {
                surface.getCanvas().drawImageRect(image, org.jetbrains.skia.Rect.Companion.makeWH(outWidth, outHeight));
                scope.check();
                try (var result = surface.makeImageSnapshot(); var png = result.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG, 100, 0)) {
                    if (png == null) throw invalid(); return png.getBytes();
                }
            }
        } catch (RuntimeException | LinkageError failure) { throw invalid(); }
    }
    private static IOException invalid() { return new IOException("Cover unavailable"); }
    public synchronized void releaseRequests() { entries.values().forEach(Entry::cancel); entries.clear(); worker.purge(); }
    public synchronized void clear() { revision++; thumbnails.clear(); thumbnailBytes=0; loading.values().forEach(f->f.cancel(false)); loading.clear(); releaseRequests(); }
    @Override public synchronized void close() { closed = true; clear(); worker.shutdownNow(); }
}
