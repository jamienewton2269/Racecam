package org.sailinguk.racecam.telemetry;

import org.sailinguk.racecam.security.MqttTlsConnection;
import org.json.JSONObject;
import org.json.JSONException;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Set;
import javax.net.ssl.SSLSocket;

/** Single-event MQTT 5 telemetry sender over mandatory mutual TLS.
 * Broker PUBACK is not an application receipt. No password or legacy fallback.
 */
public final class MqttPublisher implements Closeable {
    private final SSLSocket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private int packetId=0;
    private String receiptTopic;
    private MqttPublisher(SSLSocket socket) throws IOException {
        this.socket=socket;in=new DataInputStream(socket.getInputStream());
        out=new DataOutputStream(socket.getOutputStream());
    }
    public static MqttPublisher connect(String host,String clientId,PrivateKey key,
            X509Certificate[] chain,Set<X509Certificate> roots) throws Exception {
        return connectImpl(host,clientId,key,chain,roots,false);
    }
    /** Certificate-identical isolated acceptance transport on the dedicated lab port. */
    public static MqttPublisher connectForLab(String host,String clientId,PrivateKey key,
            X509Certificate[] chain,Set<X509Certificate> roots) throws Exception {
        return connectImpl(host,clientId,key,chain,roots,true);
    }
    private static MqttPublisher connectImpl(String host,String clientId,PrivateKey key,
            X509Certificate[] chain,Set<X509Certificate> roots,boolean lab) throws Exception {
        if(clientId==null || !clientId.matches("[A-Za-z0-9_-]{1,128}"))
            throw new IllegalArgumentException("Invalid MQTT client identity");
        SSLSocket socket=lab?MqttTlsConnection.connectForLab(host,key,chain,roots):MqttTlsConnection.connect(host,key,chain,roots);
        try {
            MqttPublisher p=new MqttPublisher(socket);
            MqttV5Wire.send(p.out,0x10,MqttV5Wire.connectBody(clientId));
            MqttV5Wire.connack(MqttV5Wire.receive(p.in,0x20));
            return p;
        } catch(Exception e){try{socket.close();}catch(IOException ignored){}throw e;}
    }
    private int nextPacket(){packetId=packetId%65535+1;return packetId;}
    private static final class AwaitReceipt {
        final ReceiptIdentity expected;boolean committed,pending;
        AwaitReceipt(ReceiptIdentity id){expected=id;}
    }
    private static ReceiptIdentity identity(EventOutbox.Event event) throws IOException{
        try{
            JSONObject fix=new JSONObject(new String(event.payload(),StandardCharsets.UTF_8));
            String[] parts=event.topic.split("/");
            Object sequence=fix.get("sequence");
            if(parts.length!=9 || !(sequence instanceof Integer || sequence instanceof Long) ||
                !parts[5].equals(fix.getString("race_id")) || !parts[7].equals(fix.getString("device_id")) ||
                !"position".equals(fix.getString("type")))
                throw new IOException("Invalid outbox observation");
            String session=fix.getString("session_id");long seq=((Number)sequence).longValue();
            if(!event.key.equals(session+":"+seq))throw new IOException("Outbox identity mismatch");
            return ReceiptIdentity.from(event.topic,session,seq,event.payload());
        }catch(JSONException e){throw new IOException("Invalid outbox JSON",e);}
    }
    private void subscribe(ReceiptIdentity receipt)throws IOException{
        if(receiptTopic!=null){
            if(!receiptTopic.equals(receipt.replyTopic))throw new SecurityException("Unexpected assignment switch");
            return;
        }
        int id=nextPacket();
        MqttV5Wire.send(out,0x82,MqttV5Wire.subscribeBody(id,receipt.replyTopic));
        MqttV5Wire.suback(MqttV5Wire.receive(in,0x90),id);
        receiptTopic=receipt.replyTopic;
    }
    private void incoming(MqttV5Wire.Packet packet,AwaitReceipt state)throws IOException{
        MqttV5Wire.Incoming msg=MqttV5Wire.incoming(packet);
        if(receiptTopic==null || !receiptTopic.equals(msg.topic))throw new SecurityException("Unexpected receipt route");
        try{
            JSONObject reply=new JSONObject(new String(msg.payload,StandardCharsets.UTF_8));
            // An unmatched response may be from a previous request; acknowledge it
            // but never treat it as proof for the current event.
            if(state!=null && state.expected.identity.equals(reply.opt("identity")) &&
                    state.expected.digest.equals(reply.opt("payload_sha256"))){
                Object version=reply.opt("version");
                if(!(version instanceof Integer) || ((Integer)version)!=1)throw new IOException("Invalid receipt version");
                if("committed".equals(reply.opt("status")) && "local-committed".equals(reply.opt("durability")))
                    state.committed=true;
                else if("pending".equals(reply.opt("status")) && "none".equals(reply.opt("durability")))
                    state.pending=true;
                else throw new IOException("Invalid receipt state");
            }
        }catch(JSONException e){throw new IOException("Invalid receipt JSON",e);}
        MqttV5Wire.send(out,0x40,MqttV5Wire.ackBody(msg.id));
    }
    private byte[] awaitPacket(int expected,AwaitReceipt state)throws IOException{
        for(int i=0;i<16;i++){
            MqttV5Wire.Packet packet=MqttV5Wire.readPacket(in);
            if(packet.header==expected)return packet.body;
            if((packet.header&0xf0)==0x30)incoming(packet,state);
            else throw new IOException("Unexpected MQTT response");
        }
        throw new IOException("Excess unsolicited receipt traffic");
    }
    private void publish(String topic,byte[] payload,AwaitReceipt state)throws IOException{
        int id=nextPacket();
        MqttV5Wire.send(out,0x32,MqttV5Wire.publishBody(id,topic,payload));
        MqttV5Wire.puback(awaitPacket(0x40,state),id);
    }
    /** Retain a row until the RaceDay receiver confirms the exact payload committed.
     * The scope of this receipt is local durable commit, not synchronous peer commit.
     */
    public synchronized boolean publishNext(EventOutbox outbox)throws IOException{
        java.util.List<EventOutbox.Event> events=outbox.pending(1);
        if(events.isEmpty())return false;
        EventOutbox.Event event=events.get(0);
        int previousTimeout=socket.getSoTimeout();
        try{
            ReceiptIdentity receipt=identity(event);
            subscribe(receipt);
            AwaitReceipt state=new AwaitReceipt(receipt);
            publish(event.topic,event.payload(),state);
            socket.setSoTimeout(3000);
            for(int attempt=0;attempt<3&&!state.committed;attempt++){
                state.pending=false;
                publish(receipt.requestTopic,receipt.request(),state);
                for(int i=0;i<16&&!state.committed&&!state.pending;i++){
                    MqttV5Wire.Packet packet=MqttV5Wire.readPacket(in);
                    if((packet.header&0xf0)!=0x30)throw new IOException("Unexpected receipt reply");
                    incoming(packet,state);
                }
                if(!state.committed && !state.pending)throw new IOException("Receipt not confirmed");
                if(!state.committed){
                    try{Thread.sleep(250);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("Receipt wait interrupted",e);}
                }
            }
            if(!state.committed)throw new IOException("Durable receiver receipt pending; queued for replay");
            if(!outbox.acknowledge(event))throw new IOException("Outbox acknowledgement conflict");
            return true;
        }catch(IOException|RuntimeException e){try{close();}catch(IOException ignored){}throw e;}
        finally{if(!socket.isClosed())socket.setSoTimeout(previousTimeout);}
    }
    public synchronized void ping()throws IOException{
        try{
            MqttV5Wire.send(out,0xc0,new byte[0]);
            if(awaitPacket(0xd0,null).length!=0)throw new IOException("Invalid PINGRESP");
        }catch(IOException e){try{close();}catch(IOException ignored){}throw e;}
    }
    @Override public void close()throws IOException{socket.close();}
}
