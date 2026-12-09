package io.github.yghfv.saltneri.plugin.transport;

import java.io.*;
import java.net.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import io.github.yghfv.saltneri.plugin.net.RequestScope;

/** Slow but usable upstream and stalled disk fixtures, real player-facing HTTP; no accounts/audio. */
public final class AudioBufferingContractTest {
    private static final int CHUNK=512*1024;
    private static int checks;
    private static void check(boolean value,String detail){checks++;if(!value)throw new AssertionError(detail);}
    private static URI register(LoopbackRangeServer server,int chunks) {
        return server.register(new MediaLease(MediaLease.Platform.NETEASE,URI.create("https://m7.music.126.net/buffer"),
                Map.of(),"fixture",Instant.now().plusSeconds(60),(long)chunks*CHUNK));
    }
    private static TransportContractTest.Response read(URI uri,int chunk)throws IOException {
        return TransportContractTest.call(uri,"GET","Range: bytes="+(chunk*(long)CHUNK)+"-"+((chunk+1L)*CHUNK-1)+"\r\n","");
    }
    private static void slowAhead()throws Exception {
        var started=new CountDownLatch(1);var stopped=new AtomicBoolean();
        var calls=new AtomicInteger();
        try(var server=new LoopbackRangeServer(Clock.systemUTC(),uri->{
            calls.incrementAndGet();
            return new TransportContractTest.FakeConnection(uri,3L*CHUNK){
                public InputStream getInputStream() {
                    var input=super.getInputStream();
                    if(range().first()!=CHUNK)return input;
                    return new FilterInputStream(input){
                        boolean delayed;
                        public int read(byte[] bytes,int offset,int count)throws IOException {
                            if(!delayed) {
                                delayed=true;started.countDown();
                                try {Thread.sleep(3000);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                                if(stopped.get())throw new IOException("Cancelled slow range");
                            }
                            return super.read(bytes,offset,count);
                        }
                    };
                }
                public void disconnect(){if(range().first()==CHUNK)stopped.set(true);super.disconnect();}
            };
        })) {
            server.cacheLimit(8L*CHUNK);URI local=register(server,3);
            check(read(local,0).code()==206,"Initial audio failed");
            check(started.await(2,TimeUnit.SECONDS),"Audio read-ahead did not start");
            long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(server.cacheBytes()<3L*CHUNK && System.nanoTime()<until)Thread.sleep(10);
            check(server.cacheBytes()==3L*CHUNK,"Usable slow audio speculation was cancelled before completion");
            int before=calls.get();long time=System.nanoTime();var response=read(local,1);
            check(response.code()==206 && response.body().length==CHUNK,"Warm chunk wrong");
            check(calls.get()==before && System.nanoTime()-time<TimeUnit.SECONDS.toNanos(1),"Playback waited for slow upstream again");
        }
    }
    private static void slowDisk()throws Exception {
        var started=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var server=new LoopbackRangeServer(Clock.systemUTC(),uri->new TransportContractTest.FakeConnection(uri,3L*CHUNK){
            public InputStream getInputStream(){
                started.countDown();
                try {if(!release.await(4,TimeUnit.SECONDS))throw new AssertionError("Network fixture timed out");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                return super.getInputStream();
            }
        });var worker=Executors.newSingleThreadExecutor()) {
            server.cacheLimit(8L*CHUNK);URI local=register(server,3);
            var field=LoopbackRangeServer.class.getDeclaredField("cache");field.setAccessible(true);Object cache=field.get(server);
            var pending=worker.submit(()->read(local,0));
            check(started.await(2,TimeUnit.SECONDS),"Network fixture did not start");
            synchronized(cache) {
                release.countDown();
                check(pending.get(1,TimeUnit.SECONDS).code()==206,"Foreground waited for disk persistence");
                check(worker.submit(()->read(local,0)).get(1,TimeUnit.SECONDS).body().length==CHUNK,"Warm playback waited for disk monitor");
                server.revoke(local);
                check(worker.submit(()->read(local,0)).get(1,TimeUnit.SECONDS).code()==404,"Revocation retained memory bytes");
            }
        } finally {release.countDown();}
    }
    private static void decoderCopy() throws Exception {
        int length=24*CHUNK+123;
        var ranges=new CopyOnWriteArrayList<ByteRange>();
        var selected=new AtomicBoolean(true);
        var truncated=new AtomicBoolean();
        try(var server=new LoopbackRangeServer(Clock.systemUTC(),uri->new TransportContractTest.FakeConnection(uri,length) {
            @Override public InputStream getInputStream() {
                ranges.add(range());
                if(truncated.get())return InputStream.nullInputStream();
                return super.getInputStream();
            }
        })) {
            URI local=server.register(TransportContractTest.lease("staging",Instant.now().plusSeconds(120),length));
            try(var output=new ByteArrayOutputStream(length)) {
                server.copyAudio(local,length,0,output,selected::get);
                check(ranges.size()==4,"Cold staging did not combine contiguous CDN ranges");
                check(ranges.getFirst().length()==ByteRange.MAX_REQUEST_BYTES,"Unexpected cold staging block");
                byte[] bytes=output.toByteArray();
                check(bytes.length==length,"Truncated private file");
                for(int i=0;i<length;i++)if(bytes[i]!=(byte)i)throw new AssertionError("Staged byte "+i);
            }
            ranges.clear();server.cacheLimit(4L*length);
            try(var request=new RequestScope(()->true)) {server.prefetchAudioStart(local,request);}
            check(ranges.equals(List.of(new ByteRange(0,CHUNK-1),new ByteRange(24L*CHUNK,length-1))),"Native probe blocks not warmed");
            ranges.clear();
            server.copyAudio(local,length,CHUNK,OutputStream.nullOutputStream(),selected::get);
            check(ranges.size()==3 && ranges.getFirst().first()==CHUNK && ranges.getLast().last()==24L*CHUNK-1,
                    "Local header or cached tail re-downloaded during staging");
            ranges.clear();server.cacheLimit(0);
            server.copyAudio(local,length,length,OutputStream.nullOutputStream(),selected::get);
            check(ranges.isEmpty(),"Already copied file reached CDN");
            try {
                server.copyAudio(local,length,CHUNK,new OutputStream() {
                    public void write(int value){throw new AssertionError("Single-byte copy");}
                    public void write(byte[] bytes){selected.set(false);}
                },selected::get);
                throw new AssertionError("Switched track finished staging");
            } catch(CancellationException expected) { check(ranges.size()==1,"Superseded track downloaded further blocks"); }
            selected.set(true);truncated.set(true);
            var partial=new ByteArrayOutputStream();
            try {server.copyAudio(local,length,CHUNK,partial,selected::get);throw new AssertionError("Short range accepted");}
            catch(IOException expected){check(partial.size()==0,"Partial CDN range reached decoder file");}
            server.revoke(local);
            try {server.copyAudio(local,length,0,partial,selected::get);throw new AssertionError("Revoked copy allowed");}
            catch(IOException expected){check(partial.size()==0,"Revoked source copied data");}
        }
    }
    public static void main(String[] args)throws Exception {
        slowAhead();slowDisk();decoderCopy();
        System.out.println("PASS: "+checks+" slow audio read-ahead, warm memory, nonblocking disk persistence and revoke checks");
    }
}
