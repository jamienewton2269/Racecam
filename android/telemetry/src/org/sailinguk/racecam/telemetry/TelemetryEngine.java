package org.sailinguk.racecam.telemetry;

import android.content.Context;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Set;

/** Service-owned runtime. Construct only from an independently validated assignment. */
public final class TelemetryEngine implements AutoCloseable {
    private final EventOutbox outbox;
    private final GpsCapture gps;
    private final BrokerWorker broker;
    private Thread network;
    private boolean closed;
    public TelemetryEngine(Context context,String club,String race,String device,
            String primary,String secondary,PrivateKey key,X509Certificate[] chain,
            Set<X509Certificate> roots,GpsCapture.Observer observer){
        outbox=new EventOutbox(context,club,race,device);
        gps=new GpsCapture(context,new PositionProducer(outbox,club,race,device),observer);
        broker=new BrokerWorker(outbox,primary,secondary,device,key,chain,roots);
    }
    public synchronized void start(long intervalMs){
        if(closed || network!=null)throw new IllegalStateException("Engine unavailable");
        gps.start(intervalMs);
        network=new Thread(broker,"racecam-mqtt");
        network.start();
    }
    public BrokerWorker.State connectionState(){return broker.state();}
    public long pendingCount(){return outbox.count();}
    /** Nonblocking stop request. Do not close SQLite while callbacks may still be active. */
    @Override public synchronized void close(){
        if(closed)return;
        closed=true;
        try{gps.close();}finally{broker.close();if(network!=null)network.interrupt();}
    }
}
