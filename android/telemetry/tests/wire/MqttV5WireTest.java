package org.sailinguk.racecam.telemetry;
import java.io.*;
import java.util.Arrays;
public final class MqttV5WireTest {
    interface Check { void run() throws Exception; }
    static int tests=0;
    static void check(boolean value){if(!value)throw new AssertionError();}
    static void expect(Class<? extends Throwable> type,Check body)throws Exception{
        try{body.run();throw new AssertionError("Expected "+type.getName());}
        catch(Throwable e){if(!type.isInstance(e))throw e; tests++;}
    }
    public static void main(String[] args)throws Exception{
        byte[] c=MqttV5Wire.connectBody("test");
        check(c[6]==5 && c[7]==2 && c[10]==0);tests++;
        byte[] p=MqttV5Wire.publishBody(1,"t",new byte[]{1,2});
        check(Arrays.equals(p,new byte[]{0,1,116,0,1,0,1,2}));tests++;
        MqttV5Wire.connack(new byte[]{0,0,0});tests++;
        expect(SecurityException.class,()->MqttV5Wire.connack(new byte[]{0,(byte)0x87,0}));
        expect(IOException.class,()->MqttV5Wire.connack(new byte[]{0,0,2,0}));
        MqttV5Wire.puback(new byte[]{0,1},1);tests++;
        MqttV5Wire.puback(new byte[]{0,1,0},1);tests++;
        MqttV5Wire.puback(new byte[]{0,1,0,0},1);tests++;
        expect(SecurityException.class,()->MqttV5Wire.puback(new byte[]{0,1,(byte)0x87},1));
        expect(SecurityException.class,()->MqttV5Wire.puback(new byte[]{0,1,(byte)0x90,0},1));
        expect(IOException.class,()->MqttV5Wire.puback(new byte[]{0,1,0x10},1));
        expect(IOException.class,()->MqttV5Wire.puback(new byte[]{0,2},1));
        expect(IOException.class,()->MqttV5Wire.puback(new byte[]{0,1,0,1},1));
        expect(IOException.class,()->MqttV5Wire.receive(new DataInputStream(new ByteArrayInputStream(new byte[]{0x40,(byte)0x80,0})),0x40));
        expect(IOException.class,()->MqttV5Wire.receive(new DataInputStream(new ByteArrayInputStream(new byte[]{0x40,(byte)0x81,0x40})),0x40));
        expect(IOException.class,()->MqttV5Wire.receive(new DataInputStream(new ByteArrayInputStream(new byte[]{0x40,2,0})),0x40));
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] payload=new byte[300];
        MqttV5Wire.send(new DataOutputStream(out),0x40,payload);
        check(Arrays.equals(payload,MqttV5Wire.receive(new DataInputStream(new ByteArrayInputStream(out.toByteArray())),0x40)));tests++;
        check(MqttV5Wire.receive(new DataInputStream(new ByteArrayInputStream(new byte[]{(byte)0xd0,0})),0xd0).length==0);tests++;
        ReceiptIdentity receipt=ReceiptIdentity.from("sailinguk/v1/clubs/bsc/races/r1/devices/d1/events","s1",2,new byte[]{97,98,99});
        check(receipt.identity.equals("4a3e5a9c1d12047dfd2872f31291344a790cf9e247c8af73042e352595dcae30")&&receipt.digest.equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));tests++;
        check(receipt.replyTopic.endsWith("/receipt")&&receipt.requestTopic.endsWith("/receipt-request"));tests++;
        expect(IOException.class,()->ReceiptIdentity.from("bad","s1",2,new byte[]{1}));
        MqttV5Wire.suback(new byte[]{0,1,0,1},1);tests++;
        expect(SecurityException.class,()->MqttV5Wire.suback(new byte[]{0,1,0,(byte)0x87},1));
        expect(IOException.class,()->MqttV5Wire.suback(new byte[]{0,2,0,1},1));
        byte[] sub=MqttV5Wire.subscribeBody(1,"x");
        check(Arrays.equals(sub,new byte[]{0,1,0,0,1,120,0x21}));tests++;
        MqttV5Wire.Incoming msg=MqttV5Wire.incoming(new MqttV5Wire.Packet(0x32,new byte[]{0,1,120,0,3,0,65}));
        check(msg.topic.equals("x")&&msg.id==3&&msg.payload[0]==65);tests++;
        expect(IOException.class,()->MqttV5Wire.incoming(new MqttV5Wire.Packet(0x33,new byte[]{0,1,120,0,3,0,65})));
        check(Arrays.equals(MqttV5Wire.ackBody(3),new byte[]{0,3}));tests++;
        System.out.println(tests+" MQTT 5 and receipt wire checks passed");
    }
}
