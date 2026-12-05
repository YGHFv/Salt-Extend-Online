package io.github.yghfv.saltneri.plugin.ui;

import androidx.compose.runtime.*;
import com.moriafly.salt.ui.material.GlassSource;
import kotlin.Unit;
import kotlin.jvm.functions.Function2;

/** The wallpaper source normally supplied by Salt's main window, for offscreen scenes. */
final class Host120Composition {
    private static final GlassSource glass=new GlassSource();
    @SuppressWarnings("unchecked")
    static ProvidedValue<?>[] values() {
        try {
            var local=(ProvidableCompositionLocal<Object>)Class.forName("androidx.compose.ui.\u0aa4").getMethod("\u037f").invoke(null);
            var dialog=(ProvidableCompositionLocal<Object>)Class.forName("com.xuncorp.voxzen.ui.component.\u052c").getMethod("\u037f").invoke(null);
            return new ProvidedValue<?>[]{local.provides(glass),dialog.provides(new dev.chrisbanes.haze.HazeState())};
        } catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    static void render(Composer composer,Function2<Composer,Integer,Unit> content) {
        CompositionLocalKt.CompositionLocalProvider(values(),content,composer,0);
    }
}
