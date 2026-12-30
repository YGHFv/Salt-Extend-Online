package io.github.yghfv.saltneri.plugin.host;

import androidx.room.RoomDatabase;
import androidx.sqlite.SQLiteDriver;
import com.xuncorp.voxzen.data.AppDatabase;
import com.xuncorp.voxzen.data.AppDatabase_Impl;
import com.xuncorp.voxzen.data.entity.Playlist;
import com.xuncorp.voxzen.data.entity.Track;
import com.xuncorp.voxzen.tag.TagParser;
import com.xuncorp.spc.v.Vri;
import io.github.yghfv.saltneri.plugin.auth.AccountPlatform;
import io.github.yghfv.saltneri.plugin.library.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import kotlin.coroutines.*;
import kotlin.jvm.functions.Function2;
import kotlinx.coroutines.*;

/** Isolated native Room schema/repositories, never the user's AppDatabase singleton. */
public final class NativeSavedRepositoryTest {
    private static int checks;
    private static void check(boolean value,String message) {checks++;if(!value) throw new AssertionError(message);}
    private static Object suspend(Method method,Object receiver,Object... args) throws Exception {
        return BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE,(scope,continuation)->{
            Object[] params=Arrays.copyOf(args,args.length+1);params[args.length]=continuation;
            try{return method.invoke(receiver,params);}catch(ReflectiveOperationException error){throw new IllegalStateException(error);}
        });
    }
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("salt-native-playlist-db-").toRealPath();ClassLoader host=NativeSavedRepositoryTest.class.getClassLoader();
        SQLiteDriver driver=(SQLiteDriver)Class.forName("androidx.sqlite.driver.bundled.\u0528").getConstructor().newInstance();
        AppDatabase database=new RoomDatabase.Builder<AppDatabase>(kotlin.jvm.internal.Reflection.getOrCreateKotlinClass(AppDatabase.class),root.resolve("fixture.db").toString(),AppDatabase_Impl::new)
                .setDriver(driver).setQueryCoroutineContext(Dispatchers.getIO()).build();
        var row=new Catalog.Item(Catalog.Kind.TRACK,"BV17x411w7KC","测试歌曲 🎧","视频作者",123456,true);
        var trackDirectory=root.resolve("saved-online-tracks");
        try(var initial=new SavedTrackStore(trackDirectory)) {
            var target=new OnlinePlaybackController.Target(AccountPlatform.BILIBILI,row.target());
            var played=initial.save(target,new Catalog.Item(Catalog.Kind.TRACK,row.target(),row.title(),"",0,true));
            played.cover().replace(PlaybackCoverContractTest.png());
            check(initial.save(target,row)==played && played.duration()==row.count(),"Play before save lost the catalog duration");
        }
        try(var store=new SavedTrackStore(trackDirectory)) {
            Class<?> tracks=Class.forName("androidx.compose.ui.\u10b1"),playlists=Class.forName("androidx.compose.ui.\u037d");
            Object trackRepo=tracks.getConstructor(AppDatabase.class).newInstance(database);
            var constructor=playlists.getDeclaredConstructor(AppDatabase.class);constructor.setAccessible(true);Object playlistRepo=constructor.newInstance(database);
            // Local fixtures have no synchronization binding or remote metadata preparation.
            for(String name:List.of("\u052a","\u052b")) {
                var field=playlists.getDeclaredField(name);field.setAccessible(true);
                field.set(playlistRepo,(Function2<Object,Continuation<?>,Object>)(value,continuation)->name.equals("\u052a")?null:value);
            }
            var gateway=new SaltPlaylistGateway(host,type->{
                if(type==tracks) return trackRepo;if(type==playlists)return playlistRepo;throw new AssertionError("Unexpected repository");
            });
            check(gateway.choices().isEmpty(),"Fixture not empty");
            Playlist playlist=new Playlist("fixture-playlist","Fixture playlist",0,false,"",0,0,0,false,"local","",new byte[0],new byte[0]);
            Object dao=AppDatabase.class.getMethod("\u0560").invoke(database);
            Method insert=Class.forName("androidx.compose.ui.\u09af").getMethod("\u037f",Playlist[].class,Continuation.class);
            suspend(insert,dao,(Object)new Playlist[]{playlist});
            var choices=gateway.choices();check(choices.size()==1,"Native playlist list not found");
            var entry=store.entries().getFirst();
            check(entry.duration()==row.count() && entry.artist().equals(row.subtitle()),"Restart lost enriched metadata");
            gateway.add(entry,choices.getFirst(),()->true);
            checkTags(entry);
            check(entry.cover().hasPicture(),"Updating incomplete tags erased the picture");
            entry.cover().replace(null);
            checkTags(entry);
            check(!entry.cover().hasPicture(),"Comments mistaken for a picture");
            Method find=tracks.getMethod("\u037f",String.class,Continuation.class);
            var saved=(Track)suspend(find,trackRepo,entry.trackId());
            check(saved!=null && entry.path().equals(saved.getPath()),"Track not saved");
            // Simulate Salt rescanning an old artwork-only file, including its real fallback fields.
            byte[] png=PlaybackCoverContractTest.png();
            try(var legacy=PlaybackCoverFile.create(png)) {
                Files.copy(Path.of(legacy.path()),Path.of(entry.path()),StandardCopyOption.REPLACE_EXISTING);
            }
            var location=Vri.\u037f.\u037f(entry.path());
            var fallback=TagParser.INSTANCE.readAudioTag(location);
            check(fallback.getTitle().equals(entry.id()) && fallback.getAlbum().equals("saved-online-tracks")
                    && fallback.getArtist().isEmpty() && fallback.getDuration()==0,"Legacy scan did not reproduce the fallback");
            try(var connection=driver.open(root.resolve("fixture.db").toString());
                var statement=connection.prepare("UPDATE Track SET title=?, artist=?, album=?, duration=? WHERE id=?")) {
                statement.bindText(1,fallback.getTitle());statement.bindText(2,fallback.getArtist());
                statement.bindText(3,fallback.getAlbum());statement.bindLong(4,fallback.getDuration());
                statement.bindText(5,entry.trackId());statement.step();
            }
            var queued=store.saveAll(AccountPlatform.NETEASE,List.of(new Catalog.Item(Catalog.Kind.TRACK,"123","Queue","Artist",1000,true)),()->true).getFirst();
            gateway.restoreMetadata(store,()->true);
            var repaired=(Track)suspend(find,trackRepo,entry.trackId());
            check(repaired.getTitle().equals(row.title()) && repaired.getArtist().equals(row.subtitle())
                    && repaired.getAlbum().equals("Bilibili") && repaired.getDuration()==row.count(),"Native row not repaired");
            check(!Files.exists(Path.of(queued.path())),"Startup materialized a queue-only track");
            checkTags(entry);
            check(entry.cover().hasPicture() && Arrays.equals(png,TagParser.INSTANCE.readImageToByteArray(location)),"Legacy cover lost");
            entry.cover().replace(png);
            checkTags(entry);
            long revision=entry.cover().pictureRevision();
            try(var connection=driver.open(root.resolve("fixture.db").toString());var statement=connection.prepare("UPDATE Track SET title = 'User title', album = 'saved-online-tracks' WHERE id = ?")) {
                statement.bindText(1,entry.trackId());statement.step();
            }
            gateway.restoreMetadata(store,()->true);
            check(revision==entry.cover().pictureRevision(),"Repeated repair rewrote a tagged file");
            gateway.add(entry,choices.getFirst(),()->true);
            Object flow=playlists.getMethod("\u0528",String.class).invoke(playlistRepo,playlist.getId());
            Object contents=BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE,(scope,continuation)->kotlinx.coroutines.flow.FlowKt.first((kotlinx.coroutines.flow.Flow<?>)flow,continuation));
            check(contents!=null,"Saved playlist content missing");
            var ordered=(List<?>)contents.getClass().getMethod("getTracks").invoke(contents);
            check(ordered.size()==1,"Duplicate playlist membership");
            Object restored=ordered.getFirst().getClass().getMethod("getTrack").invoke(ordered.getFirst());
            check(restored.getClass().getMethod("getTitle").invoke(restored).equals("User title"),"User metadata overwritten");
            var items=(List<?>)Class.forName("androidx.compose.ui.\u045c").getMethod("\u037f",Collection.class).invoke(null,List.of(restored));
            var profile=Salt1193Probe.inspect(host,"1.19.3","Steam");String[] fields=profile.mediaFactory().read(items.getFirst());
            check(fields[0].equals(entry.trackId()) && fields[5].equals(entry.path()),"Native playlist reader lost playback mapping");
            try {gateway.add(entry,choices.getFirst(),()->false);throw new AssertionError("Revoked save accepted");}catch(java.util.concurrent.CancellationException expected){checks++;}
            try(var empty=PlaybackCoverFile.reserve()) {
                empty.ensureFile();
                Files.copy(Path.of(empty.path()),Path.of(entry.path()),StandardCopyOption.REPLACE_EXISTING);
            }
            try(var connection=driver.open(root.resolve("fixture.db").toString());
                var statement=connection.prepare("UPDATE Track SET title=?, artist='Edited', album='Edited album', duration=99 WHERE id=?")) {
                statement.bindText(1,entry.id());statement.bindText(2,entry.trackId());statement.step();
            }
            gateway.add(entry,choices.getFirst(),()->true);
            checkTags(entry);
            var addedAgain=(Track)suspend(find,trackRepo,entry.trackId());
            check(addedAgain.getTitle().equals(row.title()) && addedAgain.getArtist().equals("Edited")
                    && addedAgain.getAlbum().equals("Edited album") && addedAgain.getDuration()==99,"Re-add lost edited fields");
            try(var connection=driver.open(root.resolve("fixture.db").toString());
                var statement=connection.prepare("UPDATE Track SET title=?, path=? WHERE id=?")) {
                statement.bindText(1,entry.id());statement.bindText(2,queued.path());statement.bindText(3,entry.trackId());statement.step();
            }
            gateway.restoreMetadata(store,()->true);
            check(((Track)suspend(find,trackRepo,entry.trackId())).getTitle().equals(entry.id()),"Repaired a mismatched path");
        } finally {database.close();}
        System.out.println("PASS: "+checks+" isolated native playlist repository checks; no user database or playback");
    }
    private static void checkTags(SavedTrackStore.Entry entry) {
        var tags=TagParser.INSTANCE.readAudioTag(Vri.\u037f.\u037f(entry.path()));
        check(tags.getTitle().equals(entry.title()) && tags.getArtist().equals(entry.artist())
                && tags.getAlbum().equals("Bilibili") && tags.getDuration()==entry.duration(),"Saved tags lost on rescan: "+tags);
    }
}
