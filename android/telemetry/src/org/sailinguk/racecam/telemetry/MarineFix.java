package org.sailinguk.racecam.telemetry;

/** A qualified external GNSS observation. Accuracy must be a real source-reported
 * horizontal metric in metres, not HDOP, a guessed value or a default.
 */
public final class MarineFix {
    public enum Source { NMEA_0183, SIGNAL_K }
    public final Source source;
    public final long timeMs;
    public final double latitude,longitude,accuracyM;
    public final Double speedMps,courseDeg;
    public MarineFix(Source source,long timeMs,double latitude,double longitude,double accuracyM,Double speedMps,Double courseDeg){
        if(source==null||timeMs<=0||!range(latitude,-90,90)||!range(longitude,-180,180)||
           !range(accuracyM,0.000001,100000)||(speedMps!=null&&!range(speedMps,0,1000))||
           (courseDeg!=null&&!range(courseDeg,0,359.999999999)))
            throw new IllegalArgumentException("Unqualified marine fix");
        this.source=source;this.timeMs=timeMs;this.latitude=latitude;this.longitude=longitude;
        this.accuracyM=accuracyM;this.speedMps=speedMps;this.courseDeg=courseDeg;
    }
    static boolean range(double v,double a,double b){return Double.isFinite(v)&&v>=a&&v<=b;}
    public boolean fresh(long now){return timeMs<=now+3000L&&timeMs>=now-30000L;}
    public interface Decoder {
        Source source();
        void resetPending();
        /** Return null for unrelated or incomplete input; never fabricate a fix. */
        MarineFix accept(String line,long nowMs);
    }
}
