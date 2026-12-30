package io.github.yghfv.saltneri.plugin.host;

import androidx.room.RoomDatabase;
import androidx.room.util.DBUtil;
import com.xuncorp.voxzen.data.entity.Track;
import java.io.IOException;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import kotlinx.coroutines.flow.Flow;
import kotlinx.coroutines.flow.FlowKt;

/** Native repositories, used on a worker only; never scans/parses a remote track as local audio. */
public final class SaltPlaylistGateway {
    public record Choice(String id,String title,Object nativePlaylist) { }
    private final Class<?> playlistRepo,trackRepo,track;
    private final Method list,find,insert,add,database,trackDao;
    private final java.util.function.Function<Class<?>,Object> repositories;
    public SaltPlaylistGateway(ClassLoader host) throws ReflectiveOperationException {
        this(host,null);
    }
    SaltPlaylistGateway(ClassLoader host,java.util.function.Function<Class<?>,Object> repositories) throws ReflectiveOperationException {
        this.repositories=repositories;
        playlistRepo=Class.forName("androidx.compose.ui.\u037d",false,host);
        trackRepo=Class.forName("androidx.compose.ui.\u10b1",false,host);
        track=Class.forName("com.xuncorp.voxzen.data.entity.Track",false,host);
        Class<?> playlist=Class.forName("com.xuncorp.voxzen.data.entity.Playlist",false,host);
        list=playlistRepo.getMethod("\u037f");
        find=trackRepo.getMethod("\u037f",String.class,Continuation.class);
        database=trackRepo.getMethod("\u037f");
        trackDao=Class.forName("com.xuncorp.voxzen.data.AppDatabase",false,host).getMethod("\u0529");
        // TrackRepo's Track[] overload is DELETE. Use the DAO's @Insert(onConflict=IGNORE).
        insert=Class.forName("androidx.compose.ui.\u0285",false,host).getMethod("\u037f",List.class,Continuation.class);
        add=playlistRepo.getMethod("\u037f",List.class,playlist,Continuation.class);
    }
    private Object repository(Class<?> type) throws ReflectiveOperationException {
        if(repositories!=null) return repositories.apply(type);
        Object companion=type.getField("\u037f").get(null);
        return companion.getClass().getMethod("\u037f").invoke(companion);
    }
    @SuppressWarnings("unchecked")
    public List<Choice> choices() throws Exception {
        return choices(0);
    }
    @SuppressWarnings("unchecked")
    public List<Choice> choices(long timeoutMillis) throws Exception {
        Flow<List<Object>> flow=(Flow<List<Object>>)list.invoke(repository(playlistRepo));
        List<Object> values=BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE,(scope,continuation)->
                timeoutMillis>0?kotlinx.coroutines.TimeoutKt.withTimeout(timeoutMillis,(s,c)->FlowKt.first(flow,c),continuation)
                        :FlowKt.first(flow,continuation));
        List<Choice> result=new ArrayList<>();
        for(Object value:values) result.add(new Choice((String)value.getClass().getMethod("getId").invoke(value),
                (String)value.getClass().getMethod("getTitle").invoke(value),value));
        return List.copyOf(result);
    }
    public Object nativeTrack(SavedTrackStore.Entry entry) throws Exception {
        // Explicit library insertion needs a real local file size; bulk playback does not.
        entry.cover().ensureFile();
        Constructor<?> constructor=Arrays.stream(track.getConstructors()).filter(c->c.getParameterCount()==23).findFirst().orElseThrow();
        long now=System.currentTimeMillis();
        Class<?> gain=constructor.getParameterTypes()[21]; Object companion=gain.getField("Companion").get(null);
        Object empty=companion.getClass().getMethod("getEmpty").invoke(companion);
        return constructor.newInstance(entry.trackId(),entry.title(),entry.artist(),entry.target().platform().label(),"","",0,0,false,0,0,entry.path(),true,
                java.nio.file.Files.size(java.nio.file.Path.of(entry.path())),now,now,0,entry.duration(),0,0,0f,empty,"");
    }
    /** Upgrade only library rows with a matching saved identity. Queue-only paths stay lazy. */
    public void restoreMetadata(SavedTrackStore store, BooleanSupplier valid) throws Exception {
        if (!valid.getAsBoolean()) return;
        var db = (RoomDatabase) database.invoke(repository(trackRepo));
        record LibraryRow(SavedTrackStore.Entry entry, boolean fallback) { }
        List<LibraryRow> library = BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) ->
                DBUtil.performSuspending(db, true, false, connection -> {
                    var entries = new ArrayList<LibraryRow>();
                    try (var rows = connection.prepare("SELECT id, path, title, album FROM Track WHERE id GLOB 'saltneri:saved:*'")) {
                        while (rows.step()) {
                            var entry = store.find(rows.getText(0), rows.getText(1));
                            if (entry != null) entries.add(new LibraryRow(entry, fallback(entry, rows.getText(2), rows.getText(3))));
                        }
                    }
                    return entries;
                }, continuation));
        // File I/O must run outside Room's transaction and connection pool.
        var repairs = new ArrayList<SavedTrackStore.Entry>();
        for (var row : library) {
            if (!valid.getAsBoolean()) return;
            if (row.fallback()) repairs.add(row.entry());
            try { row.entry().cover().ensureFile(); }
            catch (IOException ignored) { /* A locked cover can be retried on playback. */ }
        }
        repairRows(db, repairs, valid);
    }
    private static boolean fallback(SavedTrackStore.Entry entry, String title, String album) {
        return entry.id().equals(title) || "saved-online-tracks".equals(album);
    }
    private static void repairRows(RoomDatabase db, List<SavedTrackStore.Entry> entries, BooleanSupplier valid) throws Exception {
        if (entries.isEmpty() || !valid.getAsBoolean()) return;
        // Check the fallback values again at write time so a concurrent user edit wins.
        String sql = """
                UPDATE Track SET
                    title = CASE WHEN title IN ('', ?1) THEN ?2 ELSE title END,
                    artist = CASE WHEN artist = '' THEN ?3 ELSE artist END,
                    album = CASE WHEN album IN ('', 'saved-online-tracks') THEN ?4 ELSE album END,
                    duration = CASE WHEN duration = 0 THEN ?5 ELSE duration END
                WHERE id = ?6 AND path = ?7 AND (title = ?1 OR album = 'saved-online-tracks')
                """;
        BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, continuation) ->
                DBUtil.performSuspending(db, false, true, connection -> {
                    try (var update = connection.prepare(sql)) {
                        for (var entry : entries) {
                            if (!valid.getAsBoolean()) throw new java.util.concurrent.CancellationException();
                            update.bindText(1, entry.id());
                            update.bindText(2, entry.title());
                            update.bindText(3, entry.artist());
                            update.bindText(4, entry.target().platform().label());
                            update.bindLong(5, entry.duration());
                            update.bindText(6, entry.trackId());
                            update.bindText(7, entry.path());
                            update.step();
                            update.reset();
                        }
                    }
                    return kotlin.Unit.INSTANCE;
                }, continuation));
    }
    public void add(SavedTrackStore.Entry entry,Choice choice,BooleanSupplier valid) throws Exception {
        if(!valid.getAsBoolean()) throw new java.util.concurrent.CancellationException();
        // Refresh identity before writing, so a removed playlist cannot be recreated by a stale menu.
        Choice current=choices().stream().filter(p->p.id().equals(choice.id())).findFirst().orElseThrow(()->new IllegalStateException("Playlist removed"));
        Object repository=repository(trackRepo);
        Track existing=(Track)suspend(find,repository,entry.trackId());
        if(existing==null) {
            if(!valid.getAsBoolean()) throw new java.util.concurrent.CancellationException();
            suspend(insert,trackDao.invoke(database.invoke(repository)),List.of(nativeTrack(entry)));
            existing=(Track)suspend(find,repository,entry.trackId());
        } else if (entry.path().equals(existing.getPath())) {
            entry.cover().ensureFile();
            if (fallback(entry, existing.getTitle(), existing.getAlbum())) {
                repairRows((RoomDatabase) database.invoke(repository), List.of(entry), valid);
                existing=(Track)suspend(find,repository,entry.trackId());
            }
        }
        if(existing==null) throw new IllegalStateException("Native track insertion did not persist the saved ID");
        if(!entry.path().equals(existing.getPath())) throw new IllegalStateException("Saved track path conflict");
        if(!valid.getAsBoolean()) throw new java.util.concurrent.CancellationException();
        suspend(add,repository(playlistRepo),List.of(existing),current.nativePlaylist());
    }
    private static Object suspend(Method method,Object receiver,Object... args) throws Exception {
        return BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE,(scope,continuation)->{
            Object[] params=Arrays.copyOf(args,args.length+1); params[args.length]=continuation;
            try { return method.invoke(receiver,params); }
            catch(ReflectiveOperationException failure) { throw new IllegalStateException("Native playlist operation failed",failure); }
        });
    }
}
