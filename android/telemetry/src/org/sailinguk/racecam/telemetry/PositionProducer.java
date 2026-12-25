package org.sailinguk.racecam.telemetry;

import android.location.Location;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.json.JSONObject;

/** One capture session per producer lifetime. Persisted events retain their original identity. */
public final class PositionProducer {
    private final EventOutbox outbox;
    private final String race,device,topic,session=UUID.randomUUID().toString();
    private long sequence=0;
    private final MarineFix.Source external;
    public PositionProducer(EventOutbox outbox,String club,String race,String device){
        this(outbox,club,race,device,null);
    }
    /** Explicit selection: null is device GPS, otherwise exactly one external marine source. */
    public PositionProducer(EventOutbox outbox,String club,String race,String device,MarineFix.Source external){
        if(outbox==null)throw new IllegalArgumentException("Missing outbox");
        this.external=external;
        for(String id:new String[]{club,race,device})
            if(id==null || !id.matches("[A-Za-z0-9_-]{1,128}"))
                throw new IllegalArgumentException("Invalid assignment identity");
        this.outbox=outbox;this.race=race;this.device=device;
        topic="sailinguk/v1/clubs/"+club+"/races/"+race+"/devices/"+device+"/events";
    }
    private static boolean range(double v,double lo,double hi){return Double.isFinite(v)&&v>=lo&&v<=hi;}
    public synchronized long capture(Location location) throws Exception {
        if(external!=null)throw new SecurityException("Device GPS not selected");
        if(location==null)throw new IllegalArgumentException("Missing GPS fix");
        Location fix=new Location(location);
        long now=System.currentTimeMillis(),time=fix.getTime();
        if(!"gps".equals(fix.getProvider()) || fix.isFromMockProvider() || !fix.hasAccuracy()
            || !range(fix.getLatitude(),-90,90) || !range(fix.getLongitude(),-180,180)
            || !range(fix.getAccuracy(),0,100000) || time<=0 || time<now-86400000L || time>now+30000L)
            throw new IllegalArgumentException("Invalid or stale GPS fix");
        Double speed=fix.hasSpeed()&&range(fix.getSpeed(),0,Float.MAX_VALUE)?(double)fix.getSpeed():null;
        Double course=fix.hasBearing()&&range(fix.getBearing(),0,359.999999)?(double)fix.getBearing():null;
        return persist(time,fix.getLatitude(),fix.getLongitude(),fix.getAccuracy(),speed,course);
    }
    public synchronized long captureMarine(MarineFix fix)throws Exception{
        if(external==null||fix==null||fix.source!=external)throw new SecurityException("Marine source not selected");
        if(!fix.fresh(System.currentTimeMillis()))throw new IllegalArgumentException("Stale marine fix");
        return persist(fix.timeMs,fix.latitude,fix.longitude,fix.accuracyM,fix.speedMps,fix.courseDeg);
    }
    private long persist(long time,double latitude,double longitude,double accuracy,Double speed,Double course)throws Exception{
        if(sequence==Long.MAX_VALUE)throw new IllegalStateException("Capture session exhausted");
        long seq=sequence++;
        JSONObject event=new JSONObject();
        event.put("schema_version",1);event.put("type","position");
        event.put("race_id",race);event.put("device_id",device);event.put("session_id",session);
        event.put("sequence",seq);event.put("fix_ms",time);
        event.put("latitude",latitude);event.put("longitude",longitude);
        event.put("accuracy_m",accuracy);
        if(speed!=null)event.put("sog_mps",speed);
        if(course!=null)event.put("cog_deg",course);
        return outbox.enqueue(session+":"+seq,topic,event.toString().getBytes(StandardCharsets.UTF_8));
    }
}
