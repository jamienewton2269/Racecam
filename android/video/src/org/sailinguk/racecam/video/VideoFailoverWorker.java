package org.sailinguk.racecam.video;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLException;

/** One active camera session, explicit independently provisioned receiver pair.
 * The SessionFactory must authenticate a fresh grant on every open. A session
 * owns its encoder/muxer/publisher and closes before any alternate is opened.
 * A connected standby is sticky: never interrupt video just to fail back.
 */
public final class VideoFailoverWorker implements Runnable {
    public enum State { IDLE, CONNECTING_PRIMARY, CONNECTING_SECONDARY,
        CONNECTED_PRIMARY, CONNECTED_SECONDARY, BACKOFF, STOPPED, SECURITY_ERROR, LOCAL_ERROR }
    public static final class Receiver {
        public final String host, path;
        public final int httpsPort, srtPort;
        public Receiver(String host,int httpsPort,int srtPort,String path) {
            if(host==null||host.length()>253||!host.matches("(?i)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?")||
               httpsPort<1||httpsPort>65535||srtPort<1||srtPort>65535||
               path==null||!path.matches("[A-Za-z0-9_-]{1,128}"))
                throw new IllegalArgumentException("Explicit DNS, TLS/SRT ports and camera path required");
            this.host=host.toLowerCase(Locale.ROOT);this.path=path;this.httpsPort=httpsPort;this.srtPort=srtPort;
        }
    }
    public interface Session extends AutoCloseable {
        void run(AtomicBoolean stop)throws Exception;
        @Override void close();
    }
    public interface SessionFactory { Session open(Receiver receiver)throws Exception; }
    interface Pause { void waitMillis(long millis)throws InterruptedException; }
    private final Receiver[] receivers;
    private final SessionFactory factory;
    private final AtomicBoolean stop;
    private final Pause pause;
    private final AtomicBoolean started=new AtomicBoolean(false);
    private volatile State state=State.IDLE;
    private volatile Thread runner;
    public VideoFailoverWorker(Receiver primary,Receiver secondary,SessionFactory factory,AtomicBoolean stop){
        this(primary,secondary,factory,stop,Thread::sleep);
    }
    VideoFailoverWorker(Receiver primary,Receiver secondary,SessionFactory factory,AtomicBoolean stop,Pause pause){
        if(primary==null||secondary==null||factory==null||stop==null||pause==null||
           primary.host.equals(secondary.host)||!primary.path.equals(secondary.path))
            throw new IllegalArgumentException("Two distinct DNS identities for the same assigned camera required");
        receivers=new Receiver[]{primary,secondary};this.factory=factory;this.stop=stop;this.pause=pause;
    }
    public State state(){return state;}
    public void requestStop(){stop.set(true);Thread t=runner;if(t!=null&&t!=Thread.currentThread())t.interrupt();}
    @Override public void run(){
        if(!started.compareAndSet(false,true))throw new IllegalStateException("One foreground session per worker");
        runner=Thread.currentThread();
        int peer=0,failures=0;
        try{
            while(!stop.get()){
                long opened=0;
                state=peer==0?State.CONNECTING_PRIMARY:State.CONNECTING_SECONDARY;
                try(Session session=factory.open(receivers[peer])){
                    if(session==null)throw new IllegalStateException("No session returned");
                    if(stop.get())break;
                    opened=System.nanoTime();
                    state=peer==0?State.CONNECTED_PRIMARY:State.CONNECTED_SECONDARY;
                    session.run(stop);
                    if(!stop.get()){state=State.LOCAL_ERROR;return;}
                }catch(InterruptedException e){Thread.currentThread().interrupt();break;}
                catch(SecurityException|GeneralSecurityException|SSLException e){
                    // Revocation, invalid grant/assignment, wrong trust or identity:
                    // no alternate can be used to bypass a security decision.
                    if(!stop.get()){state=State.SECURITY_ERROR;return;}
                    break;
                }catch(IOException e){
                    if(stop.get())break;
                    if(opened!=0&&System.nanoTime()-opened>=15_000_000_000L)failures=0;
                    peer=1-peer;failures=Math.min(6,failures+1);
                    state=State.BACKOFF;
                    // Brief yield before alternate; bounded exponential backoff when both fail.
                    try{pause.waitMillis(Math.min(8000L,250L<<(failures-1)));}
                    catch(InterruptedException interrupted){Thread.currentThread().interrupt();break;}
                }catch(Exception|LinkageError e){
                    if(!stop.get()){state=State.LOCAL_ERROR;return;}
                    break;
                }
            }
            state=State.STOPPED;
        }finally{runner=null;stop.set(true);}
    }
}
