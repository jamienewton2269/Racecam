package org.sailinguk.racecam.telemetry;
import java.time.*;

/** Explicit single-talker NMEA 0183 RMC + GST. GST lat/lon one-sigma
 * uncertainty yields horizontal RMS; no HDOP-to-metres guess or default.
 * Both sentences must have the exact same UTC fix time and fresh arrival.
 */
public final class Nmea0183Position implements MarineFix.Decoder {
    private final String talker;
    private long last=0,rmcArrival,gstArrival;
    private LocalTime rmcTime,gstTime;
    private long fixTime;
    private double lat,lon,accuracy;
    private Double speed,course;
    public Nmea0183Position(String talker){
        if(talker==null||!talker.matches("[A-Z]{2}"))throw new IllegalArgumentException("Explicit NMEA talker required");
        this.talker=talker;
    }
    public MarineFix.Source source(){return MarineFix.Source.NMEA_0183;}
    private static LocalTime time(String s){
        if(!s.matches("[0-9]{6}(?:\\.[0-9]{1,6})?"))throw new IllegalArgumentException("Invalid UTC time");
        int nanos=0;
        if(s.length()>6)nanos=Integer.parseInt((s.substring(7)+"000000000").substring(0,9));
        return LocalTime.of(Integer.parseInt(s.substring(0,2)),Integer.parseInt(s.substring(2,4)),Integer.parseInt(s.substring(4,6)),nanos);
    }
    private static long timestamp(String date,LocalTime t){
        if(!date.matches("[0-9]{6}"))throw new IllegalArgumentException("Invalid RMC date");
        return LocalDate.of(2000+Integer.parseInt(date.substring(4,6)),Integer.parseInt(date.substring(2,4)),
            Integer.parseInt(date.substring(0,2))).atTime(t).toInstant(ZoneOffset.UTC).toEpochMilli();
    }
    private static double decimal(String s){
        if(!s.matches("[0-9]+(?:\\.[0-9]+)?"))throw new IllegalArgumentException("Invalid decimal");
        double value=Double.parseDouble(s);if(!Double.isFinite(value))throw new IllegalArgumentException("Invalid number");return value;
    }
    private static double coordinate(String value,String hemisphere,boolean latitude){
        int digits=latitude?2:3;
        if(!value.matches("[0-9]{"+(digits+2)+"}(?:\\.[0-9]+)?"))throw new IllegalArgumentException("Invalid coordinate format");
        double degrees=decimal(value.substring(0,digits)),minutes=decimal(value.substring(digits));
        if(minutes>=60)throw new IllegalArgumentException("Invalid minutes");
        double result=degrees+minutes/60;
        String pos=latitude?"N":"E",neg=latitude?"S":"W";
        if(neg.equals(hemisphere))result=-result;
        else if(!pos.equals(hemisphere))throw new IllegalArgumentException("Invalid hemisphere");
        if(!MarineFix.range(result,latitude?-90:-180,latitude?90:180))throw new IllegalArgumentException("Coordinate out of range");
        return result;
    }
    @Override public synchronized void resetPending(){reset();}
    private void reset(){rmcTime=null;gstTime=null;}
    @Override public synchronized MarineFix accept(String line,long now){
        if(line==null||line.length()>128||!line.startsWith("$"+talker))return null;
        int star=line.lastIndexOf('*');
        if(star<7||star!=line.length()-3||!line.substring(star+1).matches("[0-9A-Fa-f]{2}"))return null;
        int checksum=0;for(int i=1;i<star;i++){char c=line.charAt(i);if(c<32||c>126)return null;checksum^=c;}
        if(checksum!=Integer.parseInt(line.substring(star+1),16))return null;
        String[] f=line.substring(1,star).split(",",-1);
        try{
            if((talker+"RMC").equals(f[0])){
                if(f.length<10||!"A".equals(f[2])||(f.length>12&&!f[12].isEmpty()&&!f[12].matches("[ADFRP]"))){reset();return null;}
                LocalTime t=time(f[1]);long ts=timestamp(f[9],t);
                if(ts<=last||ts<now-30000L||ts>now+3000L){reset();return null;}
                lat=coordinate(f[3],f[4],true);lon=coordinate(f[5],f[6],false);
                speed=f[7].isEmpty()?null:decimal(f[7])*0.5144444444444445;
                course=f[8].isEmpty()?null:decimal(f[8]);
                fixTime=ts;rmcTime=t;rmcArrival=now;
            }else if((talker+"GST").equals(f[0])){
                if(f.length!=9)throw new IllegalArgumentException("Invalid GST");
                LocalTime t=time(f[1]);double a=decimal(f[6]),b=decimal(f[7]);
                if(a<=0||b<=0)throw new IllegalArgumentException("Missing uncertainty");
                accuracy=Math.hypot(a,b);gstTime=t;gstArrival=now;
            }else return null;
            if(rmcTime==null||gstTime==null||!rmcTime.equals(gstTime)||
               now-rmcArrival>3000L||now-gstArrival>3000L||now<rmcArrival||now<gstArrival)return null;
            MarineFix fix=new MarineFix(source(),fixTime,lat,lon,accuracy,speed,course);
            if(!fix.fresh(now)){reset();return null;}
            last=fixTime;reset();return fix;
        }catch(IllegalArgumentException|DateTimeException e){reset();return null;}
    }
}
