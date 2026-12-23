package org.sailinguk.racecam.telemetry;

import org.sailinguk.racecam.security.MqttTlsConnection;
import java.io.*;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Set;
import javax.net.ssl.SSLSocket;

/** Minimal MQTT 5.0 QoS1 publisher over mandatory mutual TLS.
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
            MqttV5Wire.send(p.out,0x10,MqttV5Wire.connectBody(clientId));
            MqttV5Wire.connack(MqttV5Wire.receive(p.in,0x20));
            return p;
        } catch(Exception e){try{socket.close();}catch(IOException ignored){}throw e;}
    }
    /** One in-flight event. Delete only on a matching positive MQTT 5 PUBACK, not on denial.
     * Broker acceptance is not an application-level durable acknowledgement. */
    public synchronized boolean publishNext(EventOutbox outbox)throws IOException{
        java.util.List<EventOutbox.Event> events=outbox.pending(1);
        if(events.isEmpty())return false;
        EventOutbox.Event event=events.get(0);
        try{
            packetId=packetId%65535+1;
            MqttV5Wire.send(out,0x32,MqttV5Wire.publishBody(packetId,event.topic,event.payload()));
            MqttV5Wire.puback(MqttV5Wire.receive(in,0x40),packetId);
            if(!outbox.acknowledge(event))throw new IOException("Outbox acknowledgement conflict");
            return true;
        }catch(IOException|RuntimeException e){try{close();}catch(IOException ignored){}throw e;}
    }
    /** Worker must call while idle, before the 30 second keepalive expires. */
    public synchronized void ping()throws IOException{
        try{MqttV5Wire.send(out,0xc0,new byte[0]);if(MqttV5Wire.receive(in,0xd0).length!=0)throw new IOException("Invalid PINGRESP");}
        catch(IOException e){try{close();}catch(IOException ignored){}throw e;}
    }
    @Override public void close()throws IOException{socket.close();}
}
