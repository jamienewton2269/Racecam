package org.sailinguk.racecam.video;
import java.nio.file.*;
import java.util.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual JNI encrypted SRT sockets, two independent isolated FFmpeg listeners.
 * Primary listener must exit after 30 decoded frames; no injected IOException.
 */
public final class NativeVideoFailoverTest {
    public static void main(String[] args)throws Exception{
        byte[] fixture=Files.readAllBytes(Paths.get(args[0]));
        byte[] token=new byte[43];Arrays.fill(token,(byte)'T');
        byte[] a=args[1].getBytes(StandardCharsets.US_ASCII),b=args[2].getBytes(StandardCharsets.US_ASCII);
        VideoFailoverWorker.Receiver primary=new VideoFailoverWorker.Receiver("primary.example.test",443,18992,"camera");
        VideoFailoverWorker.Receiver backup=new VideoFailoverWorker.Receiver("backup.example.test",443,18993,"camera");
        AtomicBoolean stop=new AtomicBoolean();
        List<String> opened=new ArrayList<>();
        List<String> closed=new ArrayList<>();
        VideoFailoverWorker worker=new VideoFailoverWorker(primary,backup,r->{
            NativeSrtPublisher sender=NativeSrtPublisher.openForAcceptance(r.srtPort,r.path,token,r==primary?a:b,120);
            opened.add(r.host);
            return new VideoFailoverWorker.Session(){
                public void run(AtomicBoolean s)throws Exception{
                    do{
                        for(int i=0;i<fixture.length;){
                            int n=Math.min(1316,fixture.length-i);
                            sender.send(Arrays.copyOfRange(fixture,i,i+n));i+=n;Thread.sleep(10);
                        }
                        if(r==backup){Thread.sleep(2500);s.set(true);return;}
                        // The real primary receiver closes after its independent decode.
                    }while(!s.get());
                }
                public void close(){sender.close();closed.add(r.host);}
            };
        },stop);
        worker.run();
        if(worker.state()!=VideoFailoverWorker.State.STOPPED||
           !opened.equals(Arrays.asList(primary.host,backup.host))||!closed.equals(opened))
            throw new AssertionError("Unexpected native failover outcome "+worker.state()+" opened="+opened.size());
        System.out.println("PASS real primary SRT disconnect -> fresh encrypted standby socket");
    }
}
