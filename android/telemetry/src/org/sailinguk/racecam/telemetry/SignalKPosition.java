package org.sailinguk.racecam.telemetry;
import java.time.Instant;
import org.json.*;

/** Source-pinned Signal K JSON deltas. The configured provider-specific
 * horizontal accuracy path MUST report metres. Signal K HDOP is dimensionless;
 * a missing uncertainty is not silently replaced or converted.
 * No AIS or different vessel/source data is combined.
 */
public final class SignalKPosition implements MarineFix.Decoder {
    private final String context,source,accuracyPath;
    private long epoch=0,last=0;
    private Double lat,lon,accuracy,speed,course;
    public SignalKPosition(String context,String source,String accuracyPath){
        if(context==null||!context.matches("vessels\\.[A-Za-z0-9_.:-]{1,180}")||
           source==null||!source.matches("[A-Za-z0-9_.:-]{1,128}")||
           accuracyPath==null||!accuracyPath.matches("navigation\\.gnss\\.[A-Za-z0-9_.]*[Aa]ccuracy"))
            throw new IllegalArgumentException("Explicit own vessel, GNSS source and real metre accuracy path required");
        this.context=context;this.source=source;this.accuracyPath=accuracyPath;
    }
    public MarineFix.Source source(){return MarineFix.Source.SIGNAL_K;}
    @Override public synchronized void resetPending(){clear(0);}
    private void clear(long time){epoch=time;lat=lon=accuracy=speed=course=null;}
    private static double value(Object o){if(!(o instanceof Number))throw new IllegalArgumentException("Numeric value required");double v=((Number)o).doubleValue();if(!Double.isFinite(v))throw new IllegalArgumentException("Invalid number");return v;}
    @Override public synchronized MarineFix accept(String line,long now){
        if(line==null||line.length()>8192)return null;
        try {
            JSONObject root=new JSONObject(line);
            if(!context.equals(root.optString("context",null)))return null;
            JSONArray updates=root.getJSONArray("updates");if(updates.length()>32)return null;
            MarineFix result=null;
            for(int i=0;i<updates.length();i++){
                JSONObject u=updates.getJSONObject(i);
                if(!source.equals(u.optString("$source",null)))continue;
                long t=Instant.parse(u.getString("timestamp")).toEpochMilli();
                if(t<=last||t<now-30000L||t>now+3000L||t<epoch)continue;
                JSONArray values=u.getJSONArray("values");if(values.length()>128)continue;
                boolean relevant=false;
                for(int k=0;k<values.length();k++){
                    String path=values.getJSONObject(k).optString("path","");
                    if(path.equals("navigation.position")||path.equals(accuracyPath)||
                        path.equals("navigation.speedOverGround")||path.equals("navigation.courseOverGroundTrue"))relevant=true;
                }
                if(!relevant)continue;
                if(t>epoch)clear(t);
                for(int k=0;k<values.length();k++){
                    JSONObject item=values.getJSONObject(k);
                    String path=item.getString("path");Object data=item.get("value");
                    if(path.equals("navigation.position")){
                        if(data==JSONObject.NULL){clear(t);break;}
                        if(!(data instanceof JSONObject))throw new IllegalArgumentException("Invalid position");
                        JSONObject point=(JSONObject)data;lat=value(point.get("latitude"));lon=value(point.get("longitude"));
                    }else if(path.equals(accuracyPath))accuracy=value(data);
                    else if(path.equals("navigation.speedOverGround"))speed=value(data);
                    else if(path.equals("navigation.courseOverGroundTrue")){
                        double radians=value(data);if(radians<0||radians>=2*Math.PI)throw new IllegalArgumentException("Invalid true course");course=Math.toDegrees(radians);
                    }
                }
                if(lat!=null&&lon!=null&&accuracy!=null){
                    MarineFix f=new MarineFix(source(),epoch,lat,lon,accuracy,speed,course);
                    if(!f.fresh(now)){clear(epoch);continue;}
                    last=epoch;clear(epoch);result=f;
                }
            }
            return result;
        }catch(Exception e){clear(epoch);return null;}
    }
}
