package org.sailinguk.racecam.telemetry;

import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Set;
import java.util.HashSet;
import android.os.SystemClock;

/** Run on a dedicated worker thread, never the UI or GPS callback thread. */
public final class BrokerWorker implements Runnable, AutoCloseable {
    public enum State { STOPPED, CONNECTING, PRIMARY, SECONDARY, OFFLINE, SECURITY_ERROR }
    private final EventOutbox outbox;
    private final boolean lab;
    private final String[] hosts;
    private final String clientId;
    private final PrivateKey key;
    private final X509Certificate[] chain;
    private final Set<X509Certificate> roots;
    private volatile State state=State.STOPPED;
    private volatile boolean stopped;
    private volatile MqttPublisher active;
    private boolean started;
    public BrokerWorker(EventOutbox outbox,String primary,String secondary,String clientId,
            PrivateKey key,X509Certificate[] chain,Set<X509Certificate> roots){
        this(outbox,primary,secondary,clientId,key,chain,roots,false);
    }
    /** No arbitrary port or insecure protocol override; fixed isolated lab port only. */
    public static BrokerWorker forIsolatedAcceptance(EventOutbox outbox,String primary,String secondary,String clientId,
            PrivateKey key,X509Certificate[] chain,Set<X509Certificate> roots){
        return new BrokerWorker(outbox,primary,secondary,clientId,key,chain,roots,true);
    }
    private BrokerWorker(EventOutbox outbox,String primary,String secondary,String clientId,
            PrivateKey key,X509Certificate[] chain,Set<X509Certificate> roots,boolean lab){
        if(outbox==null || primary==null || secondary==null || primary.equalsIgnoreCase(secondary)
            || key==null || chain==null || roots==null || roots.isEmpty())
            throw new IllegalArgumentException("Incomplete broker configuration");
        this.lab=lab;this.outbox=outbox;hosts=new String[]{primary,secondary};this.clientId=clientId;
        this.key=key;this.chain=chain.clone();this.roots=new HashSet<>(roots);
    }
    public State state(){return state;}
    private void waitFor(long ms)throws InterruptedException{
        long end=SystemClock.elapsedRealtime()+ms;
        while(!stopped && SystemClock.elapsedRealtime()<end)
            Thread.sleep(Math.min(250,Math.max(1,end-SystemClock.elapsedRealtime())));
    }
    private void disconnect(){
        MqttPublisher p=active;active=null;
        if(p!=null)try{p.close();}catch(java.io.IOException ignored){}
    }
    @Override public void run(){
        synchronized(this){if(started)throw new IllegalStateException("Worker already used");started=true;}
        int index=0, failures=0;
        try{
            while(!stopped){
                try{
                    state=State.CONNECTING;
                    active=lab?MqttPublisher.connectForLab(hosts[index],clientId,key,chain,roots):MqttPublisher.connect(hosts[index],clientId,key,chain,roots);
                    if(stopped)break;
                    state=index==0?State.PRIMARY:State.SECONDARY;
                    long connected=SystemClock.elapsedRealtime(),lastPing=connected;
                    while(!stopped){
                        boolean sent=active.publishNext(outbox);
                        long now=SystemClock.elapsedRealtime();
                        if(now-connected>=30000)failures=0;
                        if(sent){lastPing=now;continue;}
                        if(index==1 && now-connected>=120000){
                            disconnect();index=0;break;
                        }
                        if(now-lastPing>=10000){active.ping();lastPing=now;}
                        waitFor(250);
                    }
                }catch(SecurityException|javax.net.ssl.SSLHandshakeException|javax.net.ssl.SSLPeerUnverifiedException e){
                    disconnect();state=State.SECURITY_ERROR;return;
                }catch(java.io.IOException e){
                    disconnect();if(stopped)break;
                    state=State.OFFLINE;index=1-index;
                    failures=Math.min(7,failures+1);
                    long delay=Math.min(30000L,500L*(1L<<failures));
                    waitFor(delay+java.util.concurrent.ThreadLocalRandom.current().nextLong(250));
                }catch(InterruptedException e){throw e;}
                catch(Exception e){disconnect();state=State.SECURITY_ERROR;return;}
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        finally{disconnect();if(state!=State.SECURITY_ERROR || stopped)state=State.STOPPED;}
    }
    @Override public void close(){stopped=true;MqttPublisher p=active;if(p!=null)try{p.close();}catch(java.io.IOException ignored){}}
}
