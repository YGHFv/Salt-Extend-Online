package io.github.yghfv.saltneri.plugin.host;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A metadata-only FLAC for Salt's existing artwork reader. Audio always comes from the stream map. */
public final class PlaybackCoverFile implements AutoCloseable {
    public static final int MAX_PNG_BYTES = 5 * 1024 * 1024;
    // Two saved strings of at most 4096 UTF-16 units, plus platform and Vorbis framing.
    private static final int MAX_COMMENT_BYTES = 32768;
    private static final long LEGACY_FORMAT = (44100L << 44) | (1L << 41) | (15L << 36);
    interface Tags {
        String title();
        String artist();
        String album();
        long duration();
    }
    private volatile Tags tags;
    private static final ConcurrentHashMap<String,PlaybackCoverFile> reserved = new ConcurrentHashMap<>();
    private final Path directory, file;
    private volatile boolean closed;
    private volatile boolean picturePresent;
    private volatile long pictureRevision;
    private static final java.util.concurrent.ThreadPoolExecutor CLEANUP=cleanup();
    private static java.util.concurrent.ThreadPoolExecutor cleanup() {
        var pool=new java.util.concurrent.ThreadPoolExecutor(0,2,10,java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>(),r->{
                    var thread=new Thread(r,"salt-artwork-retirement");thread.setDaemon(true);return thread;
                });
        pool.setCorePoolSize(2);pool.allowCoreThreadTimeOut(true);return pool;
    }
    private final java.util.concurrent.atomic.AtomicBoolean closing=new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.CompletableFuture<Void> released=new java.util.concurrent.CompletableFuture<>();
    private boolean materialized;
    private boolean persistent;
    private PlaybackCoverFile(Path directory, Path file) { this.directory = directory; this.file = file; }
    public String path() { return file.toString(); }
    void tags(Tags value) { tags = value; }
    /** Reserve stable queue identity without downloading artwork or creating one file/directory per row. */
    public static PlaybackCoverFile reserve() throws IOException {
        Path parent = Path.of(System.getProperty("java.io.tmpdir")).toRealPath();
        Path directory = parent.resolve("saltneri-cover-" + UUID.randomUUID());
        PlaybackCoverFile cover = new PlaybackCoverFile(directory, directory.resolve(UUID.randomUUID() + ".flac"));
        if(reserved.putIfAbsent(cover.path(),cover)!=null) throw new IOException("Artwork reservation collision");
        return cover;
    }
    public static PlaybackCoverFile create(byte[] png) throws IOException {
        picture(png);
        PlaybackCoverFile cover=reserve();
        try { cover.replace(png); return cover; }
        catch(IOException | RuntimeException failure) { cover.close(); throw failure; }
    }
    static PlaybackCoverFile persistent(Path root, String id) throws IOException {
        if (!id.matches("[a-f0-9]{64}")) throw new IOException("Invalid saved artwork ID");
        Files.createDirectories(root);
        if (!root.toRealPath().equals(root)) throw new IOException("Saved artwork directory changed");
        Path file=root.resolve(id+".flac");
        if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file))
                throw new IOException("Invalid saved artwork path");
        }
        return reservePersistent(root,id);
    }
    /** Store has validated the root; defer per-file filesystem checks until artwork/stream access. */
    static PlaybackCoverFile reservePersistent(Path root,String id) throws IOException {
        if(!id.matches("[a-f0-9]{64}")) throw new IOException("Invalid saved artwork ID");
        PlaybackCoverFile cover=new PlaybackCoverFile(root,root.resolve(id+".flac"));
        cover.persistent=true; cover.materialized=true;
        PlaybackCoverFile existing = reserved.putIfAbsent(cover.path(), cover);
        return existing == null ? cover : existing;
    }
    /** Materialize only an opened track, without erasing artwork retained from an earlier session. */
    public synchronized void ensureFile() throws IOException {
        if(closed) throw new IOException("Artwork retired");
        if(materialized && (!directory.toRealPath().equals(directory) || Files.exists(file,LinkOption.NOFOLLOW_LINKS)
                && (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file)))) throw new IOException("Artwork retired");
        if(!Files.exists(file,LinkOption.NOFOLLOW_LINKS)) replace(null);
        else if(tags!=null) upgradeFile(tags);
    }
    /** Recognize our legacy files and incomplete tags from a play before a playlist save. */
    private void upgradeFile(Tags expected) throws IOException {
        long size = Files.size(file);
        if (size < 42 || size > MAX_PNG_BYTES + MAX_COMMENT_BYTES + 128) return;
        byte[] picture = null;
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 512))) {
            if (in.readInt() != 0x664c6143) return;
            int header = in.readInt();
            if ((header & 0x7fffffff) != 34) return;
            in.skipNBytes(10);
            long format = in.readLong();
            in.skipNBytes(16);
            long remaining = size - 42;
            if (format != LEGACY_FORMAT) {
                if (header < 0 || remaining < 4) return;
                header = in.readInt();
                int length = header & 0xffffff;
                if (((header >>> 24) & 127) != 4 || length > MAX_COMMENT_BYTES) return;
                if (!incompleteTags(expected, format, in.readNBytes(length))) return;
                remaining -= 4 + length;
            }
            // The top bit marks the last metadata block. Reject unexpected blocks and trailing audio.
            if (header < 0) {
                if (remaining != 0) return;
            } else {
                if (remaining <= 4 || remaining > MAX_PNG_BYTES + 45) return;
                int block = in.readInt();
                if (block >>> 24 != 0x86 || (block & 0xffffff) != remaining - 4) return;
                picture = new byte[block & 0xffffff];
                in.readFully(picture);
            }
        }
        publish(picture, () -> true);
    }
    private static boolean incompleteTags(Tags expected, long format, byte[] old) throws IOException {
        boolean missingDuration = format == streamInfo(0) && expected.duration() > 0;
        if (!missingDuration && format != streamInfo(expected.duration())) return false;
        // Only fill gaps in the exact comment block we generated, leaving edited tags alone.
        if (!expected.artist().isBlank() && java.util.Arrays.equals(old, comments(expected, ""))) return true;
        return missingDuration && java.util.Arrays.equals(old, comments(expected, expected.artist()));
    }
    public synchronized boolean hasPicture() {
        picturePresent=false;
        try {
            if(closed || !directory.toRealPath().equals(directory) || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
                    || !file.toRealPath().equals(file) || Files.size(file)<=46 || Files.size(file)>MAX_PNG_BYTES+128+MAX_COMMENT_BYTES) return false;
            try(var in=new DataInputStream(Files.newInputStream(file))) {
                if(in.readInt()!=0x664c6143 || in.readInt()!=34)return false;
                in.skipNBytes(34);
                int block=in.readInt();
                if (block >>> 24 == 4) {
                    in.skipNBytes(block & 0xffffff);
                    block=in.readInt();
                }
                picturePresent=((block>>>24)&127)==6 && (block&0xffffff)>0;
                return picturePresent;
            }
        } catch(IOException | RuntimeException ignored) {return false;}
    }
    boolean knownPicture() {return !closed && picturePresent;}
    long pictureRevision() {return pictureRevision;}
    private static byte[] picture(byte[] png) throws IOException {
        if (png == null || png.length < 24 || png.length > MAX_PNG_BYTES
                || !java.util.Arrays.equals(java.util.Arrays.copyOf(png, 8), new byte[]{(byte)137,80,78,71,13,10,26,10})) {
            throw new IOException("Invalid normalized playback cover");
        }
        int width = java.nio.ByteBuffer.wrap(png, 16, 4).getInt(), height = java.nio.ByteBuffer.wrap(png, 20, 4).getInt();
        if (width < 1 || width > 1024 || height < 1 || height > 1024) throw new IOException("Invalid playback cover dimensions");
        try (var bytes = new ByteArrayOutputStream(); var out = new DataOutputStream(bytes)) {
            out.writeInt(3); out.writeInt(9); out.writeBytes("image/png"); out.writeInt(0);
            out.writeInt(width); out.writeInt(height); out.writeInt(32); out.writeInt(0); out.writeInt(png.length); out.write(png);
            return bytes.toByteArray();
        }
    }
    private static void comment(DataOutputStream out, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        out.writeInt(Integer.reverseBytes(bytes.length)); // Vorbis lengths are little-endian byte counts.
        out.write(bytes);
    }
    private static byte[] comments(Tags tags, String artist) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var data = new DataOutputStream(bytes);
        comment(data, "Salt-Extend");
        data.writeInt(Integer.reverseBytes(3));
        comment(data, "TITLE=" + tags.title());
        comment(data, "ARTIST=" + artist);
        comment(data, "ALBUM=" + tags.album());
        if (bytes.size() > MAX_COMMENT_BYTES) throw new IOException("Saved tags too large");
        return bytes.toByteArray();
    }
    private static long streamInfo(long durationMs) {
        // Salt derives duration from STREAMINFO. At 48 kHz every millisecond is exact.
        return (48000L << 44) | (1L << 41) | (15L << 36) | (durationMs * 48);
    }
    private static void write(Path file,byte[] picture,Tags tags) throws IOException {
        try (var out = new DataOutputStream(Files.newOutputStream(file, StandardOpenOption.CREATE_NEW))) {
            out.writeBytes("fLaC"); out.writeInt(picture==null && tags==null?0x80000022:34);
            out.writeShort(4096); out.writeShort(4096); out.write(new byte[6]);
            out.writeLong(tags==null ? LEGACY_FORMAT : streamInfo(tags.duration())); out.write(new byte[16]);
            if(tags!=null) {
                byte[] comments = comments(tags,tags.artist());
                out.writeInt((picture==null?0x84000000:0x04000000) | comments.length);
                out.write(comments);
            }
            if(picture!=null) { out.writeInt(0x86000000 | picture.length); out.write(picture); }
        }
    }
    /** Evict image bytes, not the native queue's path. Replace atomically so readers see a complete file. */
    public synchronized void replace(byte[] png) throws IOException {
        replace(png,()->true);
    }
    synchronized void replace(byte[] png,java.util.function.BooleanSupplier valid) throws IOException {
        if(closed) throw new IOException("Artwork retired");
        publish(png==null?null:picture(png),valid);
    }
    private void publish(byte[] picture,java.util.function.BooleanSupplier valid) throws IOException {
        if(!materialized) {
            if(!directory.getParent().toRealPath().equals(directory.getParent())) throw new IOException("Artwork parent changed");
            Files.createDirectory(directory);
            materialized=true;
        }
        if(!directory.toRealPath().equals(directory) || Files.exists(file,LinkOption.NOFOLLOW_LINKS)
                && (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file))) throw new IOException("Artwork retired");
        Path next=directory.resolve(UUID.randomUUID()+".tmp");
        try {
            write(next,picture,tags);
            if(closed || !valid.getAsBoolean())throw new IOException("Artwork retired");
            Files.move(next,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            picturePresent=picture!=null;pictureRevision++;
        } finally { Files.deleteIfExists(next); }
    }
    public void clear() {
        if(persistent || closed) return;
        long captured=pictureRevision;
        CLEANUP.execute(()->{synchronized(this) {
            // A delayed eviction must not erase artwork published by a later replay.
            if(materialized && !closed && captured==pictureRevision)
                try {replace(null);}catch(IOException ignored) { }
        }});
    }
    static boolean isPath(String value) {
        PlaybackCoverFile reservation=reserved.get(value);
        if(reservation!=null) synchronized(reservation) {
            if(!reservation.closed && !reservation.materialized) return true;
            if(!reservation.closed && reservation.persistent) try {
                return reservation.directory.toRealPath().equals(reservation.directory)
                        && (!Files.exists(reservation.file,LinkOption.NOFOLLOW_LINKS)
                        || Files.isRegularFile(reservation.file,LinkOption.NOFOLLOW_LINKS) && reservation.file.toRealPath().equals(reservation.file));
            } catch(IOException ignored) { return false; }
        }
        try {
            Path path = Path.of(value);
            return path.isAbsolute() && path.equals(path.normalize()) && path.getFileName().toString().matches("[0-9a-f-]{36}\\.flac")
                    && path.getParent().getFileName().toString().matches("saltneri-cover-[0-9a-f-]{36}")
                    && path.getParent().getParent().equals(Path.of(System.getProperty("java.io.tmpdir")).toRealPath())
                    && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && path.toRealPath().equals(path);
        } catch (IOException | RuntimeException failure) { return false; }
    }
    @Override public void close() {
        if(!closing.compareAndSet(false,true))return;
        closed=true;
        reserved.remove(path(),this);
        if(persistent) {released.complete(null);return;}
        CLEANUP.execute(()->{try {
        synchronized(this) {
        if(!materialized) return;
        try {
            // Only these exact owned paths are removed; never recurse or follow a replaced directory.
            if (!directory.toRealPath().equals(directory)) return;
            Files.deleteIfExists(file); Files.deleteIfExists(directory);
        } catch (IOException ignored) { /* Host readers may hold a Windows handle; no broad cleanup. */ }
        }
        } finally {released.complete(null);}});
    }
    java.util.concurrent.CompletableFuture<Void> released() {return released;}
}
