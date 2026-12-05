package io.github.yghfv.saltneri.plugin.ui;

import androidx.compose.runtime.Composer;
import androidx.compose.ui.window.PopupPositionProvider;
import io.github.yghfv.saltneri.plugin.library.OnlinePlaybackController.QueueAction;
import java.lang.reflect.Method;
import java.util.function.Consumer;
import kotlin.Unit;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;

/** Salt's own blurred track menu, submenu labels and icons; no host assets are bundled. */
final class SaltContextMenuBindings {
    private final Method popup, item, submenu, text;
    private final Function2<Composer, Integer, Unit> addToPlaylist, newPlaylist;
    private final Function2<Composer, Integer, Unit> insertion;
    private final java.util.List<Function2<Composer, Integer, Unit>> positions;

    @SuppressWarnings("unchecked")
    SaltContextMenuBindings(ClassLoader host) throws ReflectiveOperationException {
        popup = SaltPopupBindings.class.getMethod("popup",
                PopupPositionProvider.class, Function0.class, Function1.class, Composer.class, int.class, int.class);
        Class<?> scope = SaltPopupBindings.class;
        item = scope.getMethod("item", Object.class, Function0.class, boolean.class, Function2.class);
        submenu = scope.getMethod("submenu", Object.class, Function1.class, boolean.class, Function2.class);
        text=popup.getDeclaringClass().getMethod("text",String.class,androidx.compose.ui.Modifier.class,Function2.class,boolean.class,Composer.class,int.class,int.class);
        insertion=label("添加到队列");
        positions=java.util.List.of(label("当前播放后"),label("上次插播后"),label("队列末尾"));
        addToPlaylist=label("添加到歌单");newPlaylist=label("新建歌单");
    }

    void menu(PopupPositionProvider position, Function0<Unit> dismiss, Consumer<QueueAction> select,
              io.github.yghfv.saltneri.plugin.library.SavedPlaylistController.Snapshot playlists,
              Consumer<String> save,Runnable create,
              io.github.yghfv.saltneri.plugin.library.PlatformPlaylistController.Snapshot favorites,
              Consumer<String> favorite,Composer composer) {
        Function1<Object, Unit> children = scope -> {
            QueueAction[] actions = {QueueAction.AFTER_CURRENT, QueueAction.AFTER_LAST_ADDED, QueueAction.AT_QUEUE_END};
            for (int index = 0; index < actions.length; index++) {
                QueueAction action = actions[index];
                Function0<Unit> click = () -> { dismiss.invoke(); select.accept(action); return Unit.INSTANCE; };
                invoke(item, scope, click, true, positions.get(index));
            }
            return Unit.INSTANCE;
        };
        Function1<Object,Unit> playlistChildren=scope->{
            if(playlists.loading() || playlists.choices().isEmpty()) {
                String label=playlists.loading()?"\u6b63\u5728\u8bfb\u53d6\u6b4c\u5355":playlists.status().isEmpty()?"\u6682\u65e0\u6b4c\u5355":playlists.status();
                invoke(item,scope,(Function0<Unit>)()->Unit.INSTANCE,false,label(label));
            }
            for(var playlist:playlists.choices()) invoke(item,scope,(Function0<Unit>)()->{
                dismiss.invoke();save.accept(playlist.id());return Unit.INSTANCE;
            },!playlists.loading(),label(playlist.title()));
            invoke(item,scope,(Function0<Unit>)()->{dismiss.invoke();create.run();return Unit.INSTANCE;},true,newPlaylist);
            return Unit.INSTANCE;
        };
        Function1<Object, Unit> content = scope -> {
            invoke(submenu, scope, children, true, insertion);
            invoke(submenu,scope,playlistChildren,true,addToPlaylist);
            if(favorites!=null)invoke(submenu,scope,(Function1<Object,Unit>)childScope->{
                if(favorites.entries().isEmpty())invoke(item,childScope,(Function0<Unit>)()->Unit.INSTANCE,false,
                        label(favorites.loading()?"正在读取平台歌单":favorites.status().isEmpty()?"暂无可添加的歌单":favorites.status()));
                for(var entry:favorites.entries())invoke(item,childScope,(Function0<Unit>)()->{
                    dismiss.invoke();favorite.accept(entry.choice().id());return Unit.INSTANCE;
                },entry.checked() && !entry.contains(),label(entry.choice().title()+(entry.contains()?" · 已收藏":entry.checked()?"":" · 正在读取")));
                return Unit.INSTANCE;
            },true,label("收藏"));
            return Unit.INSTANCE;
        };
        invoke(popup, null, position, dismiss, content, composer, 0, 0);
    }
    void playlistMenu(PopupPositionProvider position,Function0<Unit> dismiss,Runnable play,Runnable subscribe,
                      io.github.yghfv.saltneri.plugin.library.PlatformPlaylistController.Snapshot state,Composer composer) {
        Function1<Object,Unit> content=scope->{
            invoke(item,scope,(Function0<Unit>)()->{dismiss.invoke();play.run();return Unit.INSTANCE;},true,label("播放全部"));
            if(state!=null)invoke(item,scope,(Function0<Unit>)()->{dismiss.invoke();subscribe.run();return Unit.INSTANCE;},
                    state.subscriptionKnown() && !state.subscribed(),label(state.subscribed()?"已订阅歌单":"订阅歌单"));
            return Unit.INSTANCE;
        };
        invoke(popup,null,position,dismiss,content,composer,0,0);
    }
    private Function2<Composer,Integer,Unit> label(String label) {
        return (composer,flags)->{invoke(text,null,label,null,null,false,composer,0,14);return Unit.INSTANCE;};
    }

    private static void invoke(Method method, Object receiver, Object... args) {
        try {
            if (method.getDeclaringClass()==SaltPopupBindings.class && receiver!=null) {
                Object[] supplied=new Object[args.length+1]; supplied[0]=receiver;System.arraycopy(args,0,supplied,1,args.length);
                method.invoke(null,supplied);
            } else method.invoke(receiver, args);
        }
        catch (ReflectiveOperationException failure) { throw new IllegalStateException("Native track menu unavailable", failure); }
    }
}
