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
    public PositionProducer(EventOutbox outbox,String club,String race,String device){
        if(outbox==null)throw new IllegalArgumentException("Missing outbox");
        for(String id:new String[]{club,race,device})
            if(id==null || !id.matches("[A-Za-z0-9_-]{1,128}"))
                throw new IllegalArgumentException("Invalid assignment identity");
        this.outbox=outbox;this.race=race;this.device=device;
        topic="sailinguk/v1/clubs/"+club+"/races/"+race+"/devices/"+device+"/events";
    }
    private static boolean range(double v,double lo,double hi){return Double.isFinite(v)&&v>=lo&&v<=hi;}
    public synchronized long capture(Location location) throws Exception {
        if(location==null)throw new IllegalArgumentException("Missing GPS fix");
        Location fix=new Location(location);
        long now=System.currentTimeMillis(),time=fix.getTime();
        if(!"gps".equals(fix.getProvider()) || fix.isFromMockProvider() || !fix.hasAccuracy()
            || !range(fix.getLatitude(),-90,90) || !range(fix.getLongitude(),-180,180)
            || !range(fix.getAccuracy(),0,100000) || time<=0 || time<now-86400000L || time>now+30000L)
            throw new IllegalArgumentException("Invalid or stale GPS fix");
        if(sequence==Long.MAX_VALUE)throw new IllegalStateException("Capture session exhausted");
        long seq=sequence++;
        JSONObject event=new JSONObject();
        event.put("schema_version",1);event.put("type","position");
        event.put("race_id",race);event.put("device_id",device);event.put("session_id",session);
        event.put("sequence",seq);event.put("fix_ms",time);
        event.put("latitude",fix.getLatitude());event.put("longitude",fix.getLongitude());
        event.put("accuracy_m",fix.getAccuracy());
        if(fix.hasSpeed()&&range(fix.getSpeed(),0,Float.MAX_VALUE))event.put("sog_mps",fix.getSpeed());
        if(fix.hasBearing()&&range(fix.getBearing(),0,359.999999))event.put("cog_deg",fix.getBearing());
        return outbox.enqueue(session+":"+seq,topic,event.toString().getBytes(StandardCharsets.UTF_8));
    }
}
