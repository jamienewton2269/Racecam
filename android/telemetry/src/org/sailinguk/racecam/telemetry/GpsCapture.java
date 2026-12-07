package org.sailinguk.racecam.telemetry;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;

/** GPS acquisition component owned by the foreground service.
 * No network operations or Activity dependency.
 */
public final class GpsCapture implements AutoCloseable {
    public interface Observer {
        void onStored(long rowId);
        void onError(String reason);
    }
    private final Context context;
    private final LocationManager manager;
    private final PositionProducer producer;
    private final Observer observer;
    private HandlerThread thread;
    private LocationListener listener;
    private volatile boolean running;
    public GpsCapture(Context context,PositionProducer producer,Observer observer){
        if(context==null || producer==null || observer==null)
            throw new IllegalArgumentException("Missing capture configuration");
        this.context=context.getApplicationContext();
        manager=(LocationManager)this.context.getSystemService(Context.LOCATION_SERVICE);
        this.producer=producer;this.observer=observer;
    }
    public synchronized void start(long intervalMs){
        if(thread!=null)throw new IllegalStateException("Capture already started");
        if(intervalMs<1000 || intervalMs>60000)throw new IllegalArgumentException("Invalid GPS interval");
        if(context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)
            throw new SecurityException("Precise location permission required");
        if(manager==null || !manager.isProviderEnabled(LocationManager.GPS_PROVIDER))
            throw new IllegalStateException("GPS unavailable");
        thread=new HandlerThread("racecam-gps");thread.start();
        listener=new LocationListener(){
            @Override public void onLocationChanged(Location location){
                if(!running)return;
                try{observer.onStored(producer.capture(location));}
                catch(Exception e){observer.onError("GPS event not stored: "+e.getClass().getSimpleName());}
            }
            @Override public void onProviderDisabled(String provider){if(running)observer.onError("GPS disabled");}
            @Override public void onProviderEnabled(String provider){}
            @Override public void onStatusChanged(String provider,int status,Bundle extras){}
        };
        running=true;
        try{manager.requestLocationUpdates(LocationManager.GPS_PROVIDER,intervalMs,0f,listener,thread.getLooper());}
        catch(RuntimeException e){close();throw e;}
    }
    @Override public synchronized void close(){
        running=false;
        try{if(listener!=null)manager.removeUpdates(listener);}
        finally{listener=null;if(thread!=null){thread.quitSafely();thread=null;}}
    }
}
