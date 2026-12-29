package io.github.yghfv.saltneri.plugin.ui;

import androidx.compose.runtime.Composer;
import androidx.compose.ui.Modifier;
import androidx.compose.ui.window.PopupPositionProvider;
import com.moriafly.salt.ui.popup.PopupMenuScope;
import java.lang.reflect.*;
import kotlin.Unit;
import kotlin.jvm.functions.*;

/** Adapt the named Salt UI 2 menu API to the plugin's existing menu actions. */
public final class SaltPopupBindings {
    private SaltPopupBindings() {}
    public static void popup(PopupPositionProvider position, Function0<Unit> dismiss,
                             Function1<Object,Unit> items, Composer composer, int changed, int defaults) {
        try {
            Class<?> type=Class.forName("com.moriafly.salt.ui.popup.PopupActionMenuKt");
            Method method=type.getMethod("PopupActionMenu-XcdEroU",boolean.class,Function0.class,Modifier.class,
                    Class.forName("com.moriafly.salt.ui.popup.PopupMenuAnchor"),long.class,
                    androidx.compose.ui.window.PopupProperties.class,PopupPositionProvider.class,
                    Class.forName("com.moriafly.salt.ui.popup.PopupMenuStyle"),Function2.class,Function1.class,
                    Composer.class,int.class,int.class);
            method.invoke(null,true,dismiss,null,null,0L,null,position,null,null,items,composer,0,444);
        } catch(ReflectiveOperationException failure) {throw new IllegalStateException("Native popup unavailable",failure);}
    }
    public static void item(Object scope,Function0<Unit> click,boolean enabled,Function2<Composer,Integer,Unit> label) {
        ((PopupMenuScope)scope).item(label,click,Modifier.Companion,null,null,null,enabled,true);
    }
    public static void submenu(Object scope,Function1<PopupMenuScope,Unit> children,boolean enabled,Function2<Composer,Integer,Unit> label) {
        ((PopupMenuScope)scope).submenu(label,Modifier.Companion,null,null,enabled,children);
    }
    public static void text(String label,Modifier modifier,Function2<?,?,?> icon,boolean selected,Composer composer,int changed,int defaults) {
        try {
            Class.forName("com.moriafly.salt.ui.ItemKt").getMethod("ItemText",String.class,Modifier.class,Composer.class,int.class,int.class)
                    .invoke(null,label,modifier,composer,0,modifier==null?2:0);
        } catch(ReflectiveOperationException failure) {throw new IllegalStateException("Native popup label unavailable",failure);}
    }
}
