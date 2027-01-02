package io.github.yghfv.saltneri.plugin.ui;

import com.sun.management.ThreadMXBean;
import io.github.yghfv.saltneri.plugin.library.LibraryController;
import io.github.yghfv.saltneri.plugin.library.OnlinePlaybackController;
import io.github.yghfv.saltneri.plugin.net.RequestScope;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import javax.imageio.ImageIO;
import org.jetbrains.skia.EncodedImageFormat;
import org.jetbrains.skia.Image;

/** Synthetic CDN responses. Includes decoding into the actual Compose bitmap, without worker scheduling. */
public final class CoverDecodeProbe {
    private static final ThreadMXBean BEAN = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final URI SOURCE = URI.create("https://p1.music.126.net/cover.jpg");

    private static byte[] fixture(int width, int height, String format) throws Exception {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var random = new Random(42);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int noise = random.nextInt(32);
                int red = x * 220 / width + noise;
                int green = y * 220 / height + noise;
                int blue = ((x / 48 + y / 32) % 2) * 128 + noise;
                image.setRGB(x, y, red << 16 | green << 8 | blue);
            }
        }
        var output = new ByteArrayOutputStream();
        ImageIO.write(image, format.equals("webp") ? "png" : format, output);
        image.flush();
        if (!format.equals("webp")) return output.toByteArray();
        try (var original = Image.Companion.makeFromEncoded(output.toByteArray());
             var data = original.encodeToData(EncodedImageFormat.WEBP, 85, 0)) {
            return data.getBytes();
        }
    }

    private static void measure(SaltNativeUi ui, String format, int width, int height) throws Exception {
        byte[] input = fixture(width, height, format);
        try (var loader = new CoverLoader(uri -> {
            var response = new CoverLoaderContractTest.Response(uri, input);
            response.type = "image/" + format;
            response.length = input.length;
            return response;
        }); var scope = new RequestScope(() -> true)) {
            long[] cold = new long[40], warm = new long[40], allocated = new long[40];
            int retained = 0;
            for (int i = -10; i < cold.length; i++) {
                loader.clear();
                long before = BEAN.getCurrentThreadAllocatedBytes();
                long start = System.nanoTime();
                byte[] bytes = loader.load(SOURCE, scope);
                retained = bytes.length;
                try (var thumbnail = ui.thumbnail(bytes)) {
                    if (thumbnail.owner().getWidth() != 480 || thumbnail.owner().getHeight() != 480 * height / width)
                        throw new AssertionError("Unexpected thumbnail size");
                }
                long elapsed = System.nanoTime() - start;
                long allocation = BEAN.getCurrentThreadAllocatedBytes() - before;
                start = System.nanoTime();
                try (var thumbnail = ui.thumbnail(loader.load(SOURCE, scope))) {
                    if (thumbnail.owner().isClosed()) throw new AssertionError("Closed thumbnail");
                }
                if (i >= 0) {
                    warm[i] = System.nanoTime() - start;
                    cold[i] = elapsed;
                    allocated[i] = allocation;
                }
            }
            Arrays.sort(cold);
            Arrays.sort(warm);
            Arrays.sort(allocated);
            System.out.printf(Locale.ROOT, "%s %dx%d cold_ms=%.3f p95_ms=%.3f warm_ms=%.3f heap_bytes=%d cache_bytes=%d cache_capacity=%d%n",
                    format, width, height, cold[20] / 1e6, cold[37] / 1e6, warm[20] / 1e6, allocated[20], retained,
                    Math.min(CoverLoader.THUMBNAIL_ENTRIES, (48 * 1048576) / retained));
        }
    }

    public static void main(String[] args) throws Exception {
        try (var player = new OnlinePlaybackController(p -> null, () -> true, () -> true, (a, v) -> {});
             var library = new LibraryController(p -> null, () -> true, t -> {}, () -> {});
             var ui = new SaltNativeUi(CoverDecodeProbe.class.getClassLoader(), new NativePageRenderTest.Hooks(),
                     new NativeDesk(library, player, p -> null, (p, a) -> {}, () -> true), () -> true)) {
            for (String format : List.of("jpeg", "png", "webp")) measure(ui, format, 480, 480);
            measure(ui, "jpeg", 1600, 1000);
        }
    }
}
