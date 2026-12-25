package org.sailinguk.racecam.video;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLHandshakeException;

public final class VideoFailoverWorkerTest {
    static final VideoFailoverWorker.Receiver A=new VideoFailoverWorker.Receiver("primary.example.test",443,8890,"camera-a");
    static final VideoFailoverWorker.Receiver B=new VideoFailoverWorker.Receiver("secondary.example.test",443,8890,"camera-a");
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    interface Action {void run(AtomicBoolean stop)throws Exception;}
    static VideoFailoverWorker.Session session(Action action,List<String> events,String name){
      return new VideoFailoverWorker.Session(){
        public void run(AtomicBoolean stop)throws Exception{events.add("run:"+name);action.run(stop);}
        public void close(){events.add("close:"+name);}
      };
    }
    public static void main(String[] args){
      List<String> events=new ArrayList<>();List<Long> delays=new ArrayList<>();
      AtomicBoolean stop=new AtomicBoolean();
      VideoFailoverWorker worker=new VideoFailoverWorker(A,B,r->{
        events.add("open:"+r.host);
        return session(s->{if(r==A)throw new IOException("offline");s.set(true);},events,r.host);
      },stop,delays::add);
      worker.run();check(worker.state()==VideoFailoverWorker.State.STOPPED);
      check(events.equals(Arrays.asList("open:"+A.host,"run:"+A.host,"close:"+A.host,"open:"+B.host,"run:"+B.host,"close:"+B.host)));
      check(delays.equals(Collections.singletonList(250L)));
      check(stop.get());
      // No retry on verified security denial even with standby reachable.
      for(Exception denial:Arrays.asList(new SecurityException("revoked"),new SSLHandshakeException("wrong CA"),new java.security.cert.CertificateExpiredException())){
        events.clear();stop.set(false);
        worker=new VideoFailoverWorker(A,B,r->{events.add(r.host);throw denial;},stop,delays::add);
        worker.run();check(worker.state()==VideoFailoverWorker.State.SECURITY_ERROR&&events.equals(Collections.singletonList(A.host)));
      }
      // An encoder failure is not a receiver outage.
      events.clear();stop.set(false);
      worker=new VideoFailoverWorker(A,B,r->session(s->{throw new IllegalStateException("encoder");},events,r.host),stop,delays::add);
      worker.run();check(worker.state()==VideoFailoverWorker.State.LOCAL_ERROR&&events.equals(Arrays.asList("run:"+A.host,"close:"+A.host)));
      // Both unreachable: alternate with bounded backoff; stop prevents further opens.
      events.clear();delays.clear();stop.set(false);
      worker=new VideoFailoverWorker(A,B,r->{events.add(r.host);throw new IOException("offline");},stop,n->{delays.add(n);if(delays.size()==8)stop.set(true);});
      worker.run();check(worker.state()==VideoFailoverWorker.State.STOPPED);check(events.size()==8);
      for(int i=0;i<events.size();i++)check(events.get(i).equals(i%2==0?A.host:B.host));
      check(delays.equals(Arrays.asList(250L,500L,1000L,2000L,4000L,8000L,8000L,8000L)));
      // A grant-denying standby is terminal; no oscillation back to the primary.
      stop.set(false);events.clear();
      worker=new VideoFailoverWorker(A,B,r->{events.add(r.host);if(r==A)throw new IOException();throw new SecurityException();},stop,n->{});
      worker.run();check(worker.state()==VideoFailoverWorker.State.SECURITY_ERROR&&events.equals(Arrays.asList(A.host,B.host)));
      try{new VideoFailoverWorker(A,A,r->null,new AtomicBoolean());throw new AssertionError();}catch(IllegalArgumentException expected){}
      stop.set(true);events.clear();worker=new VideoFailoverWorker(A,B,r->{events.add(r.host);return null;},stop,n->{});
      worker.run();check(events.isEmpty()&&worker.state()==VideoFailoverWorker.State.STOPPED);
      System.out.println("PASS video failover: distinct receivers, close-before-open, sticky standby, terminal security/local error, bounded backoff and cancellation");
    }
}
