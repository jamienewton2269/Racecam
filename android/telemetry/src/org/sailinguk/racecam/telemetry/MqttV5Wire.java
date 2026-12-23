package org.sailinguk.racecam.telemetry;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Bounded MQTT 5.0 wire codec for a single in-flight QoS1 telemetry publisher. */
final class MqttV5Wire {
    static final int MAX_BODY=8192;
    private MqttV5Wire(){}
    static void utf(DataOutputStream d,String s)throws IOException{
        byte[] b=s.getBytes(StandardCharsets.UTF_8);
        if(b.length>65535)throw new IOException("MQTT string too long");
        d.writeShort(b.length);d.write(b);
    }
    static void writeVar(DataOutputStream d,int n)throws IOException{
        if(n<0||n>MAX_BODY)throw new IOException("MQTT size limit");
        do{int v=n%128;n/=128;d.writeByte(v|(n>0?128:0));}while(n>0);
    }
    static int readVar(DataInputStream d)throws IOException{
        int result=0,multiplier=1;
        for(int i=0;i<4;i++){
            int b=d.readUnsignedByte();result+=(b&127)*multiplier;
            if((b&128)==0){
                if(i>0 && b==0)throw new IOException("Noncanonical MQTT length");
                if(result>MAX_BODY)throw new IOException("MQTT size limit");
                return result;
            }
            multiplier*=128;
        }
        throw new IOException("Invalid MQTT length");
    }
    static byte[] connectBody(String id)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream d=new DataOutputStream(bytes);
        utf(d,"MQTT");d.writeByte(5);d.writeByte(2);d.writeShort(30);d.writeByte(0);
        utf(d,id);return bytes.toByteArray();
    }
    static byte[] publishBody(int id,String topic,byte[] payload)throws IOException{
        if(id<1||id>65535||payload==null||payload.length>4096)throw new IOException("Invalid publication");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream d=new DataOutputStream(bytes);
        utf(d,topic);d.writeShort(id);d.writeByte(0);d.write(payload);
        if(bytes.size()>MAX_BODY)throw new IOException("MQTT size limit");
        return bytes.toByteArray();
    }
    static void send(DataOutputStream out,int header,byte[] body)throws IOException{
        if(body.length>MAX_BODY)throw new IOException("MQTT size limit");
        out.writeByte(header);writeVar(out,body.length);out.write(body);out.flush();
    }
    static final class Packet {
        final int header;final byte[] body;
        Packet(int header,byte[] body){this.header=header;this.body=body;}
    }
    static Packet readPacket(DataInputStream in)throws IOException{
        int header=in.readUnsignedByte();
        int n=readVar(in);byte[] body=new byte[n];in.readFully(body);
        return new Packet(header,body);
    }
    static byte[] receive(DataInputStream in,int expected)throws IOException{
        Packet p=readPacket(in);
        if(p.header!=expected)throw new IOException("Unexpected MQTT response");
        return p.body;
    }
    static byte[] subscribeBody(int id,String topic)throws IOException{
        if(id<1||id>65535)throw new IOException("Invalid SUBSCRIBE identifier");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream d=new DataOutputStream(bytes);
        d.writeShort(id);d.writeByte(0);utf(d,topic);d.writeByte(0x21); // QoS1, no retained response on subscription
        return bytes.toByteArray();
    }
    private static void skipProperties(DataInputStream in)throws IOException{
        int n=readVar(in);if(n>in.available())throw new IOException("Malformed MQTT properties");
        byte[] ignored=new byte[n];in.readFully(ignored);
    }
    static void suback(byte[] body,int requested)throws IOException{
        DataInputStream d=new DataInputStream(new ByteArrayInputStream(body));
        if(d.readUnsignedShort()!=requested)throw new IOException("Mismatched SUBACK");
        skipProperties(d);
        if(d.available()!=1)throw new IOException("Unexpected SUBACK length");
        if(d.readUnsignedByte()!=1)throw new SecurityException("Receipt subscription denied");
    }
    static final class Incoming {
        final String topic;final int id;final byte[] payload;
        Incoming(String t,int i,byte[] p){topic=t;id=i;payload=p;}
    }
    static Incoming incoming(Packet p)throws IOException{
        if(p.header!=0x32&&p.header!=0x3a)throw new IOException("Expected non-retained QoS1 receipt");
        DataInputStream d=new DataInputStream(new ByteArrayInputStream(p.body));
        int n=d.readUnsignedShort();
        if(n<1||n>1024||n>d.available())throw new IOException("Receipt topic size");
        byte[] t=new byte[n];d.readFully(t);int id=d.readUnsignedShort();
        if(id==0)throw new IOException("Invalid receipt packet identifier");
        skipProperties(d);
        if(d.available()<1||d.available()>1024)throw new IOException("Receipt payload size");
        byte[] payload=new byte[d.available()];d.readFully(payload);
        return new Incoming(new String(t,StandardCharsets.UTF_8),id,payload);
    }
    static byte[] ackBody(int id)throws IOException{
        if(id<1||id>65535)throw new IOException("Invalid receipt packet identifier");
        return new byte[]{(byte)(id>>>8),(byte)id};
    }
    private static void properties(DataInputStream in)throws IOException{
        int n=readVar(in);
        if(n!=in.available())throw new IOException("Malformed MQTT properties length");
        // All accepted responses are protected by mutual TLS. Never allocate or
        // interpret optional diagnostic strings/property values supplied by the broker.
        byte[] ignored=new byte[n];in.readFully(ignored);
    }
    static void connack(byte[] body)throws IOException{
        DataInputStream d=new DataInputStream(new ByteArrayInputStream(body));
        if(d.readUnsignedByte()!=0)throw new IOException("Unexpected session state");
        int reason=d.readUnsignedByte();properties(d);
        if(reason==0x86||reason==0x87||reason==0x8c)
            throw new SecurityException("MQTT authentication or authorization refused");
        if(reason!=0)throw new IOException("MQTT connection refused: "+reason);
    }
    static void puback(byte[] body,int requested)throws IOException{
        DataInputStream d=new DataInputStream(new ByteArrayInputStream(body));
        if(d.readUnsignedShort()!=requested)throw new IOException("Mismatched PUBACK");
        int reason=d.available()==0?0:d.readUnsignedByte();
        if(d.available()>0)properties(d);
        if(reason==0x87||reason==0x90)
            throw new SecurityException("MQTT publish denied; event retained");
        // No matching subscribers is not good enough for race telemetry. Preserve row
        // and try other broker. A success PUBACK still does not prove durable DB ingest.
        if(reason!=0)throw new IOException("Telemetry publish not confirmed: "+reason);
    }
}
