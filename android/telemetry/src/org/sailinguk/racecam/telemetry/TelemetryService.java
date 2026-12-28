package org.sailinguk.racecam.telemetry;

import android.app.Service;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.os.IBinder;
import android.os.Binder;
import android.content.pm.ServiceInfo;

/** Private service. Commissioning integration must supply a validated engine.
 * No credentials or assignment parameters are accepted through Intent extras.
 */
public final class TelemetryService extends Service {
    private static final String CHANNEL="racecam.telemetry";
    private static final int NOTIFICATION=4101;
    private TelemetryEngine engine;
    private final LocalBinder binder=new LocalBinder();
    public final class LocalBinder extends Binder {
        public BrokerWorker.State connectionState(){
            return engine==null?BrokerWorker.State.STOPPED:engine.connectionState();
        }
        public long pendingCount(){return engine==null?0:engine.pendingCount();}
    }
    @Override public void onCreate(){
        super.onCreate();
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"RaceCam telemetry",NotificationManager.IMPORTANCE_LOW));
    }
    private Notification notification(String message){
        return new Notification.Builder(this,CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("RaceCam telemetry").setContentText(message)
            .setOngoing(true).setOnlyAlertOnce(true).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        // Until the secure assignment loader is wired, never start uncommissioned capture.
        if(engine==null){
            startForeground(NOTIFICATION,notification("Commissioning required"),ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            stopForeground(STOP_FOREGROUND_REMOVE);stopSelf(startId);
            return START_NOT_STICKY;
        }
        startForeground(NOTIFICATION,notification("Race telemetry active"),ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent){return binder;}
    @Override public void onDestroy(){
        try{if(engine!=null)engine.close();}
        finally{engine=null;stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
    }
}
