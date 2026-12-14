package org.sailinguk.racecam.telemetry;

import org.sailinguk.racecam.security.MqttTlsConnection;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Set;
import javax.net.ssl.SSLSocket;

/** Minimal MQTT 3.1.1 QoS1 publisher over mandatory mutual TLS.
 * Single worker owns the connection. No subscriptions or credential fallback.
 */
public final class MqttPublisher implements Closeable {
    private final SSLSocket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private int packetId=0;
    private MqttPublisher(SSLSocket socket) throws IOException {
        this.socket=socket;in=new DataInputStream(socket.getInputStream());
        out=new DataOutputStream(socket.getOutputStream());
    }
    public static MqttPublisher connect(String host,String clientId,PrivateKey key,
            X509Certificate[] chain,Set<X509Certificate> roots) throws Exception {
        if(clientId==null || !clientId.matches("[A-Za-z0-9_-]{1,128}"))
            throw new IllegalArgumentException("Invalid MQTT client identity");
        SSLSocket socket=MqttTlsConnection.connect(host,key,chain,roots);
        try {
            MqttPublisher p=new MqttPublisher(socket);
            ByteArrayOutputStream buf=new ByteArrayOutputStream();
            DataOutputStream d=new DataOutputStream(buf);
            utf(d,"MQTT");d.writeByte(4);d.writeByte(2);d.writeShort(30);utf(d,clientId);
            p.send(0x10,buf.toByteArray());
            byte[] ack=p.receive(0x20,2);
            if(ack[0]!=0 || ack[1]!=0)throw new IOException("MQTT connection refused");
            return p;
        } catch(Exception e){try{socket.close();}catch(IOException ignored){}throw e;}
    }
    private static void utf(DataOutputStream d,String s)throws IOException{
        byte[] bytes=s.getBytes(StandardCharsets.UTF_8);
        if(bytes.length>65535)throw new IOException("MQTT string too long");
        d.writeShort(bytes.length);d.write(bytes);
    }
    private void send(int header,byte[] body)throws IOException{
        out.writeByte(header);int n=body.length;
        do{int v=n%128;n/=128;out.writeByte(v|(n>0?128:0));}while(n>0);
        out.write(body);out.flush();
    }
    private byte[] receive(int header,int length)throws IOException{
        if(in.readUnsignedByte()!=header || in.readUnsignedByte()!=length)
            throw new IOException("Unexpected MQTT response");
        byte[] body=new byte[length];in.readFully(body);return body;
    }
    /** One in-flight event; any ambiguous outcome closes connection and preserves row. */
    public synchronized boolean publishNext(EventOutbox outbox)throws IOException{
        java.util.List<EventOutbox.Event> events=outbox.pending(1);
        if(events.isEmpty())return false;
        EventOutbox.Event event=events.get(0);
        try{
            packetId=packetId%65535+1;
            ByteArrayOutputStream buf=new ByteArrayOutputStream();
            DataOutputStream d=new DataOutputStream(buf);
            utf(d,event.topic);d.writeShort(packetId);d.write(event.payload());
            send(0x32,buf.toByteArray());
            byte[] ack=receive(0x40,2);
            if(((ack[0]&255)*256+(ack[1]&255))!=packetId)
                throw new IOException("Mismatched PUBACK");
            if(!outbox.acknowledge(event))throw new IOException("Outbox acknowledgement conflict");
            return true;
        }catch(IOException|RuntimeException e){try{close();}catch(IOException ignored){}throw e;}
    }
    /** Worker must call while idle, before the 30 second keepalive expires. */
    public synchronized void ping()throws IOException{
        try{send(0xc0,new byte[0]);receive(0xd0,0);}
        catch(IOException e){try{close();}catch(IOException ignored){}throw e;}
    }
    @Override public void close()throws IOException{socket.close();}
}
