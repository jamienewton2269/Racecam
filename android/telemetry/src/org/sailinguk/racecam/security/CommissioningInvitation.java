package org.sailinguk.racecam.security;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Offline import boundary for RaceDay's signed V2/V3 QR envelopes.
 * The trusted issuer key and club scope are provisioned independently of the
 * QR. Successful parsing is configuration only, NOT enrollment or authority
 * to publish. Retain the envelope privately for the CSR exchange.
 */
public final class CommissioningInvitation {
    private CommissioningInvitation() {}
    public static final class VideoEndpoint {
        public final String host; public final int httpsPort,srtPort;
        VideoEndpoint(String h,int p,int s){host=h;httpsPort=p;srtPort=s;}
        public String grantUrl(){return "https://"+host+":"+httpsPort+"/v1/video/grant";}
    }
    public static final class Config {
        public final String club,event,race,yacht,device,issuer,invitationId,primaryMqtt,secondaryMqtt,enrollmentUrl;
        public final Instant expires; public final int gpsIntervalMs,version;
        public final VideoEndpoint primaryVideo,secondaryVideo; public final String videoPath;
        private final String envelope;
        Config(Map<String,Object> p,String raw,int v, Instant e,VideoEndpoint a,VideoEndpoint b,String path){
            club=text(p,"club_id");event=text(p,"event_id");race=text(p,"race_id");yacht=text(p,"yacht_id");device=text(p,"device_id");
            issuer=text(p,"issuer_key_id");invitationId=text(p,"invitation_id");
            Map<String,Object> mqtt=object(p.get("mqtt"));primaryMqtt=text(mqtt,"primary");secondaryMqtt=text(mqtt,"secondary");
            enrollmentUrl=text(object(p.get("enrolment")),"url");expires=e;version=v;gpsIntervalMs=1000;
            primaryVideo=a;secondaryVideo=b;videoPath=path;envelope=raw;
        }
        public boolean hasVideo(){return primaryVideo!=null;}
        /** Send only to the authenticated certificate enrollment endpoint; never log or export. */
        public String documentForEnrollment(){return envelope;}
    }

    public static Config verify(String raw,byte[] independentlyPinnedKey,String expectedClub,String expectedIssuer,
                                String expectedRace,String expectedYacht,Instant now){
        try {
            if(raw==null||raw.length()>16384||independentlyPinnedKey==null||independentlyPinnedKey.length!=32||
                !id(expectedClub)||!id(expectedIssuer)||now==null)throw bad();
            Map<String,Object> env=object(new Parser(raw).parse());
            fields(env,"payload","algorithm","signature");
            if(!"Ed25519".equals(text(env,"algorithm")))throw bad();
            String signed=text(env,"signature");
            if(!signed.matches("[A-Za-z0-9_-]{86}"))throw bad();
            byte[] signature=Base64.getUrlDecoder().decode(signed);
            if(signature.length!=64||!Base64.getUrlEncoder().withoutPadding().encodeToString(signature).equals(signed))throw bad();
            Map<String,Object> p=object(env.get("payload"));
            byte[] prefix={0x30,0x2a,0x30,0x05,0x06,0x03,0x2b,0x65,0x70,0x03,0x21,0x00};
            byte[] key=Arrays.copyOf(prefix,prefix.length+32);
            System.arraycopy(independentlyPinnedKey,0,key,prefix.length,32);
            Signature v=Signature.getInstance("Ed25519");
            v.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(key)));
            v.update(canonical(p).getBytes(StandardCharsets.UTF_8));
            if(!v.verify(signature))throw bad();
            fields(p,"schema_version","purpose","invitation_id","club_id","event_id","race_id","yacht_id","device_id","issuer_key_id","issued_utc","expires_utc","mqtt","enrolment","gps","video");
            int version=number(p,"schema_version");
            if((version!=2&&version!=3)||!"device-enrolment".equals(text(p,"purpose")))throw bad();
            for(String k:Arrays.asList("club_id","event_id","race_id","yacht_id","device_id","issuer_key_id","invitation_id"))
                if(!id(text(p,k)))throw bad();
            if(!expectedClub.equals(text(p,"club_id"))||!expectedIssuer.equals(text(p,"issuer_key_id"))||
                expectedRace!=null&&!expectedRace.equals(text(p,"race_id"))||
                expectedYacht!=null&&!expectedYacht.equals(text(p,"yacht_id")))throw bad();
            Instant issued=Instant.parse(text(p,"issued_utc")),expires=Instant.parse(text(p,"expires_utc"));
            if(issued.isAfter(now.plusSeconds(60))||!expires.isAfter(issued)||!expires.isAfter(now)||
                Duration.between(issued,expires).compareTo(Duration.ofMinutes(15))>0)throw bad();
            Map<String,Object> mqtt=object(p.get("mqtt"));fields(mqtt,"primary","secondary","authentication");
            if(!"mtls".equals(text(mqtt,"authentication")))throw bad();
            URI primary=endpoint(text(mqtt,"primary"),"mqtts"),secondary=endpoint(text(mqtt,"secondary"),"mqtts");
            if(primary.getHost().equalsIgnoreCase(secondary.getHost()))throw bad();
            Map<String,Object> enroll=object(p.get("enrolment"));fields(enroll,"url","token");
            endpoint(text(enroll,"url"),"https");
            if(!text(enroll,"token").matches("[A-Za-z0-9_-]{43}"))throw bad();
            Map<String,Object> gps=object(p.get("gps"));fields(gps,"interval_ms");
            if(number(gps,"interval_ms")!=1000)throw bad();
            Map<String,Object> video=object(p.get("video"));
            VideoEndpoint a=null,b=null;String path=null;
            if(version==2){fields(video,"enabled");if(!Boolean.FALSE.equals(video.get("enabled")))throw bad();}
            else{
                fields(video,"enabled","authentication","primary","secondary","path");
                if(!Boolean.TRUE.equals(video.get("enabled"))||!"mtls-grant-srt".equals(text(video,"authentication")))throw bad();
                path=text(video,"path");if(!path.equals(text(p,"device_id")))throw bad();
                a=videoEndpoint(object(video.get("primary")));b=videoEndpoint(object(video.get("secondary")));
                if(a.host.equalsIgnoreCase(b.host))throw bad();
            }
            return new Config(p,raw,version,expires,a,b,path);
        }catch(Exception denied){throw new SecurityException("RaceDay invitation invalid, expired or untrusted");}
    }
    private static boolean id(String s){return s!=null&&s.matches("[A-Za-z0-9_-]{1,128}");}
    private static boolean dns(String s){
        if(s==null||s.length()>253||!s.contains(".")||s.matches("[0-9.]+"))return false;
        for(String label:s.split("\\.",-1))if(!label.matches("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"))return false;
        return true;
    }
    private static URI endpoint(String s,String scheme){
        URI u=URI.create(s);
        if(!scheme.equals(u.getScheme())||!dns(u.getHost())||u.getUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||
            u.getPort()==0||u.getPort()>65535||("mqtts".equals(scheme)&&(u.getPort()!=8883||!u.getRawPath().isEmpty())))throw bad();
        return u;
    }
    private static VideoEndpoint videoEndpoint(Map<String,Object> v){
        fields(v,"host","https_port","srt_port");
        String h=text(v,"host");int p=number(v,"https_port"),s=number(v,"srt_port");
        if(!dns(h)||!h.toLowerCase(Locale.ROOT).equals(h)||p<1||p>65535||s<1||s>65535)throw bad();
        return new VideoEndpoint(h,p,s);
    }
    private static IllegalArgumentException bad(){return new IllegalArgumentException("Invalid invitation");}
    @SuppressWarnings("unchecked") private static Map<String,Object> object(Object o){
        if(!(o instanceof Map))throw bad();return (Map<String,Object>)o;
    }
    private static void fields(Map<String,Object> o,String... keys){
        if(!o.keySet().equals(new HashSet<>(Arrays.asList(keys))))throw bad();
    }
    private static String text(Map<String,Object> o,String k){Object v=o.get(k);if(!(v instanceof String))throw bad();return (String)v;}
    private static int number(Map<String,Object> o,String k){Object v=o.get(k);if(!(v instanceof Long)||((Long)v)>Integer.MAX_VALUE||((Long)v)<Integer.MIN_VALUE)throw bad();return ((Long)v).intValue();}
    private static String canonical(Object o){
        if(o instanceof String)return quote((String)o);
        if(o instanceof Long||o instanceof Boolean)return o.toString();
        Map<String,Object> values=object(o);StringBuilder out=new StringBuilder("{");boolean first=true;
        for(String key:new TreeSet<>(values.keySet())){
            if(!first)out.append(',');first=false;
            out.append(quote(key)).append(':').append(canonical(values.get(key)));
        }
        return out.append('}').toString();
    }
    private static String quote(String s){
        StringBuilder b=new StringBuilder("\"");
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            switch(c){
                case '"': b.append("\\\"");break;
                case '\\':b.append("\\\\");break;
                case '\b':b.append("\\b");break;
                case '\f':b.append("\\f");break;
                case '\n':b.append("\\n");break;
                case '\r':b.append("\\r");break;
                case '\t':b.append("\\t");break;
                default:if(c<32)b.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else b.append(c);
            }
        }
        return b.append('"').toString();
    }
    /** Strict bounded JSON subset: canonical objects, strings, booleans and integer
     * values. Reject duplicate keys before semantic/signature checks on Android.
     */
    private static final class Parser {
        final String s;int at;
        Parser(String input){s=input;}
        void ws(){while(at<s.length()&&(s.charAt(at)==' '||s.charAt(at)=='\n'||s.charAt(at)=='\r'||s.charAt(at)=='\t'))at++;}
        boolean take(char c){ws();if(at<s.length()&&s.charAt(at)==c){at++;return true;}return false;}
        Object parse(){Object v=value(0);ws();if(at!=s.length())throw bad();return v;}
        Object value(int depth){
            if(depth>8)throw bad();ws();if(at>=s.length())throw bad();
            char c=s.charAt(at);
            if(c=='{'){
                at++;Map<String,Object> out=new TreeMap<>();
                if(take('}'))return out;
                do{
                    String k=string();if(out.containsKey(k)||out.size()>=32||!take(':'))throw bad();
                    out.put(k,value(depth+1));
                }while(take(','));
                if(!take('}'))throw bad();return out;
            }
            if(c=='"')return string();
            if(s.startsWith("true",at)){at+=4;return Boolean.TRUE;}
            if(s.startsWith("false",at)){at+=5;return Boolean.FALSE;}
            int start=at;
            if(c=='-')at++;
            if(at>=s.length()||s.charAt(at)<'0'||s.charAt(at)>'9')throw bad();
            if(s.charAt(at)=='0')at++;else while(at<s.length()&&s.charAt(at)>='0'&&s.charAt(at)<='9')at++;
            if(at-start>19)throw bad();
            return Long.valueOf(s.substring(start,at));
        }
        String string(){
            ws();if(at>=s.length()||s.charAt(at++)!='"')throw bad();
            StringBuilder b=new StringBuilder();
            while(at<s.length()){
                char c=s.charAt(at++);
                if(c=='"')return b.toString();
                if(c<32)throw bad();
                if(c=='\\'){
                    if(at>=s.length())throw bad();
                    c=s.charAt(at++);
                    if(c=='u'){
                        if(at+4>s.length())throw bad();
                        String h=s.substring(at,at+4);if(!h.matches("[0-9a-fA-F]{4}"))throw bad();
                        c=(char)Integer.parseInt(h,16);at+=4;
                    }else{
                        switch(c){case '"':case '\\':case '/':break;case 'b':c='\b';break;case 'f':c='\f';break;case 'n':c='\n';break;case 'r':c='\r';break;case 't':c='\t';break;default:throw bad();}
                    }
                }
                if(Character.isSurrogate(c))throw bad(); // contract fields do not require surrogate characters
                b.append(c);if(b.length()>2048)throw bad();
            }
            throw bad();
        }
    }
}
