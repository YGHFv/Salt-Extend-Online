package io.github.yghfv.saltneri.plugin.library;

import com.sun.management.ThreadMXBean;
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import java.lang.management.ManagementFactory;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static io.github.yghfv.saltneri.plugin.library.Catalog.*;

/** Fixture-only catalog timings. Pass --actions to measure local sorts, searches and queue handoffs. */
public final class CatalogAppendProbe {
    private static final ThreadMXBean BEAN = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final AccountPlatform PLATFORM = AccountPlatform.NETEASE;
    private static volatile Object sink;

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--actions")) {
            measureActions();
            return;
        }
        for (boolean sorted : List.of(false, true)) {
            for (int warmup = 0; warmup < 3; warmup++) measure(3000, sorted, false);
            for (int size : new int[]{300, 3000, 10000}) {
                for (int sample = 0; sample < 5; sample++) measure(size, sorted, true);
            }
        }
    }

    private static LibraryController fixture(int size, boolean multilingual) {
        var songs = new ArrayList<Item>(size);
        for (int id = 1; id <= size; id++) {
            String title = multilingual ? "歌曲 Song " + id : "Song " + id;
            String artist = multilingual ? "歌手 Artist " + (id % 500) : "Artist";
            songs.add(new Item(Kind.TRACK, Integer.toString(id), title, artist, 125000, true));
        }
        Collections.shuffle(songs, new Random(42));
        return new LibraryController(p -> null, () -> true, t -> {}, () -> {},
                Clock.systemUTC(), a -> (query, key, scope, request) -> {
            if (query.view() == View.MINE) {
                var folder = new Item(Kind.FOLDER, "1", "Fixture", "Artist", size, true);
                return new Page("Lists", List.of(folder), false, Instant.MAX, 1, 1);
            }
            int from = (query.page() - 1) * 20, to = Math.min(size, from + 20);
            return new Page("Fixture", songs.subList(from, to), to < size, Instant.MAX, (size + 19) / 20, size);
        });
    }

    private static Map<String, Object> openFolder(LibraryController controller) throws InterruptedException {
        controller.pageLimit(0);
        controller.browse(PLATFORM, View.MINE);
        var folders = (List<?>) ready(controller).get("items");
        controller.choose((String) ((Map<?, ?>) folders.getFirst()).get("token"));
        return ready(controller);
    }

    private static void measureActions() throws Exception {
        try (var controller = fixture(10000, true)) {
            openFolder(controller);
            controller.requestPlaylist();
            ready(controller);
            if (controller.takePlaylist().items().size() != 10000) throw new AssertionError("Incomplete fixture");
            Runnable clear = () -> controller.filter("");
            Runnable all = () -> controller.filter("歌手");
            Runnable resetOrder = () -> controller.sort(Sort.DEFAULT);
            Runnable sort = () -> controller.sort(Sort.TITLE);
            Runnable play = () -> {
                controller.requestPlaylist();
                sink = controller.takePlaylist();
            };
            time("title", resetOrder, () -> { sort.run(); sink = controller.snapshot(); });
            resetOrder.run();
            time("search-default", clear, () -> { all.run(); sink = controller.snapshot(); });
            clear.run();
            sort.run();
            time("search-all-title", clear, () -> { all.run(); sink = controller.snapshot(); });
            time("search-narrow-title", all, () -> { controller.filter("artist 123"); sink = controller.snapshot(); });
            time("sort-narrow", resetOrder, () -> { sort.run(); sink = controller.snapshot(); });
            time("search-cross", clear, () -> { controller.filter("23 歌手"); sink = controller.snapshot(); });
            time("search-none", clear, () -> { controller.filter("unmatched"); sink = controller.snapshot(); });
            clear.run();
            time("play-after-sort", () -> { resetOrder.run(); sort.run(); }, play);
            time("play-all-title", () -> {}, play);
            resetOrder.run();
            time("play-all-default", () -> {}, play);
        }
    }

    private static void time(String name, Runnable prepare, Runnable action) {
        long[] nanos = new long[60], bytes = new long[60];
        for (int i = -20; i < nanos.length; i++) {
            prepare.run();
            long before = BEAN.getCurrentThreadAllocatedBytes(), start = System.nanoTime();
            action.run();
            long elapsed = System.nanoTime() - start;
            if (i >= 0) {
                nanos[i] = elapsed;
                bytes[i] = BEAN.getCurrentThreadAllocatedBytes() - before;
            }
        }
        Arrays.sort(nanos);
        Arrays.sort(bytes);
        System.out.printf(Locale.ROOT, "%s p50_us=%.2f p95_us=%.2f bytes=%d%n",
                name, (nanos[29] + nanos[30]) / 2e3, nanos[56] / 1e3, (bytes[29] + bytes[30]) / 2);
    }

    private static void measure(int size, boolean sorted, boolean report) throws Exception {
        try (var controller = fixture(size, false)) {
            var state = openFolder(controller);
            if (sorted) {
                controller.filter("artist");
                ready(controller);
                controller.sort(Sort.TITLE);
                state = ready(controller);
            }
            long[] nanos = new long[(size - 1) / CatalogPaging.CHUNK];
            long allocated = 0;
            for (int i = 0; i < nanos.length; i++) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                long bytes = BEAN.getCurrentThreadAllocatedBytes(), start = System.nanoTime();
                controller.loadMore(PLATFORM, (String) state.get("loadToken"));
                nanos[i] = System.nanoTime() - start;
                allocated += BEAN.getCurrentThreadAllocatedBytes() - bytes;
                while (true) {
                    bytes = BEAN.getCurrentThreadAllocatedBytes();
                    start = System.nanoTime();
                    state = controller.snapshot();
                    long elapsed = System.nanoTime() - start;
                    if (Boolean.FALSE.equals(state.get("loadingMore"))) {
                        nanos[i] += elapsed;
                        allocated += BEAN.getCurrentThreadAllocatedBytes() - bytes;
                        break;
                    }
                    waitForLoader(deadline);
                }
                int expected = Math.min(size, (i + 2) * CatalogPaging.CHUNK);
                if (((List<?>) state.get("items")).size() != expected) throw new AssertionError("Append failed");
            }
            if (report) {
                Arrays.sort(nanos);
                System.out.printf(Locale.ROOT, "%s rows=%d appends=%d total_ms=%.3f p50_us=%.2f p95_us=%.2f bytes=%d%n",
                        sorted ? "filtered+title" : "paged", size, nanos.length, Arrays.stream(nanos).sum() / 1e6,
                        nanos[nanos.length / 2] / 1e3, nanos[(int) (nanos.length * .95)] / 1e3, allocated);
            }
        }
    }

    private static Map<String, Object> ready(LibraryController controller) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (true) {
            var state = controller.snapshot();
            if (!state.get("error").equals("")) throw new AssertionError(state.get("error"));
            if (state.get("loaded").equals(true) && state.get("loadingAll").equals(false)) return state;
            waitForLoader(deadline);
        }
    }

    private static void waitForLoader(long deadline) throws InterruptedException {
        if (System.nanoTime() > deadline) throw new AssertionError("Fixture did not finish loading");
        Thread.sleep(1);
    }
}
