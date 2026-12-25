package org.sailinguk.racecam.telemetry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

final class ReceiptIdentity {
    final String identity,digest,requestTopic,replyTopic;
    private ReceiptIdentity(String id,String digest,String base){
        identity=id;this.digest=digest;requestTopic=base+"/receipt-request";replyTopic=base+"/receipt";
    }
    static String sha(byte[] bytes)throws IOException{
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder s=new StringBuilder(64);
            for(byte b:hash)s.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));
            return s.toString();
        } catch(NoSuchAlgorithmException e){throw new IOException("SHA-256 unavailable",e);}
    }
    static ReceiptIdentity from(String topic,String session,long seq,byte[] payload)throws IOException{
        if(topic==null || !topic.matches("sailinguk/v1/clubs/[A-Za-z0-9_-]{1,128}/races/[A-Za-z0-9_-]{1,128}/devices/[A-Za-z0-9_-]{1,128}/events") ||
            session==null || !session.matches("[A-Za-z0-9._:-]{1,128}") || seq<0 || payload==null || payload.length>4096)
            throw new IOException("Invalid receipt observation identity");
        String[] p=topic.split("/");
        String tuple="[\""+p[3]+"\",\""+p[5]+"\",\""+p[7]+"\",\""+session+"\","+seq+"]";
        return new ReceiptIdentity(sha(tuple.getBytes(StandardCharsets.UTF_8)),sha(payload),topic.substring(0,topic.length()-"/events".length()));
    }
    byte[] request(){
        return ("{\"identity\":\""+identity+"\",\"payload_sha256\":\""+digest+"\"}").getBytes(StandardCharsets.UTF_8);
    }
}
