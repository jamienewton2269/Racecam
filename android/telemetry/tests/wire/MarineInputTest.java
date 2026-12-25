package org.sailinguk.racecam.telemetry;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

public final class MarineInputTest {
    static int checks;
    static void check(boolean value){checks++;if(!value)throw new AssertionError("Marine check "+checks);}
    static String checksum(String body){int c=0;for(char k:body.toCharArray())c^=k;return "$"+body+"*"+String.format("%02X",c);}
    static String rmc(long now,String talker,String status){
        ZonedDateTime z=Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC);
        return checksum(talker+"RMC,"+z.format(DateTimeFormatter.ofPattern("HHmmss.SSS"))+","+status+
                ",5300.000,N,00300.000,W,4.0,270.0,"+z.format(DateTimeFormatter.ofPattern("ddMMyy"))+",,,A");
    }
    static String gst(long now,String talker){
        return checksum(talker+"GST,"+Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("HHmmss.SSS"))+
                ",1.0,1.0,1.0,0.0,3.0,4.0,5.0");
    }
    static String delta(long time,String ctx,String src,String values){
        return "{\"context\":\""+ctx+"\",\"updates\":[{\"$source\":\""+src+"\",\"timestamp\":\""+Instant.ofEpochMilli(time)+"\",\"values\":["+values+"]}]}";
    }
    static final String POS="{\"path\":\"navigation.position\",\"value\":{\"latitude\":53.0,\"longitude\":-3.0}}";
    static final String ACC="{\"path\":\"navigation.gnss.horizontalAccuracy\",\"value\":5}";
    static SignalKPosition signal(){return new SignalKPosition("vessels.self","gnss.GP","navigation.gnss.horizontalAccuracy");}
    static void tcp(MarineFix.Decoder decoder,String[] lines)throws Exception{
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){
            CountDownLatch got=new CountDownLatch(1);AtomicReference<MarineFix> fix=new AtomicReference<>();
            AtomicReference<Throwable> serverError=new AtomicReference<>();
            Thread publisher=new Thread(()->{
                try(Socket peer=server.accept()){
                    peer.setSoTimeout(5000);
                    OutputStream out=peer.getOutputStream();for(String l:lines)out.write((l+"\r\n").getBytes(StandardCharsets.UTF_8));out.flush();
                    if(peer.getInputStream().read()!=-1)throw new AssertionError("Marine consumer sent commands");
                }catch(Throwable e){serverError.set(e);}
            });
            publisher.start();
            try(MarineLineCapture capture=new MarineLineCapture("127.0.0.1",server.getLocalPort(),decoder,x->{fix.set(x);got.countDown();},state->{})){
                capture.start();check(got.await(4,TimeUnit.SECONDS));check(fix.get().source==decoder.source());
            }finally{publisher.join(6000);}
            check(!publisher.isAlive()&&serverError.get()==null);
        }
    }
    public static void main(String[] args)throws Exception{
        long t=System.currentTimeMillis();
        Nmea0183Position n=new Nmea0183Position("GP");
        check(n.accept(rmc(t,"GN","A"),t)==null);
        check(n.accept(rmc(t,"GP","A").replace("*","X"),t)==null);
        check(n.accept(rmc(t,"GP","A"),t)==null);
        check(n.accept(gst(t-1000,"GP"),t)==null);
        MarineFix a=n.accept(gst(t,"GP"),t);
        check(a!=null&&a.latitude==53&&a.longitude==-3&&a.accuracyM==5&&a.courseDeg==270);
        check(n.accept(rmc(t,"GP","A"),t)==null&&n.accept(gst(t,"GP"),t)==null);
        n=new Nmea0183Position("GP");
        check(n.accept(gst(t,"GP"),t)==null);
        check(n.accept(rmc(t,"GP","V"),t)==null);
        check(n.accept(rmc(t,"GP","A"),t)==null); // invalid status discarded prior pending GST
        n.resetPending();check(n.accept(gst(t,"GP"),t)==null);
        check(n.accept(rmc(t-60000,"GP","A"),t)==null);
        SignalKPosition sk=signal();
        check(sk.accept(delta(t,"vessels.urn:other","gnss.GP",POS+","+ACC),t)==null);
        check(sk.accept(delta(t,"vessels.self","ais.other",POS+","+ACC),t)==null);
        check(sk.accept(delta(t,"vessels.self","gnss.GP",POS),t)==null);
        check(sk.accept(delta(t,"vessels.self","gnss.GP","{\"path\":\"navigation.gnss.horizontalDilution\",\"value\":0.9}"),t)==null);
        MarineFix b=sk.accept(delta(t,"vessels.self","gnss.GP",ACC),t);
        check(b!=null&&b.latitude==53&&b.longitude==-3&&b.accuracyM==5);
        check(sk.accept(delta(t,"vessels.self","gnss.GP",POS+","+ACC),t)==null);
        sk=signal();check(sk.accept(delta(t-60000,"vessels.self","gnss.GP",POS+","+ACC),t)==null);
        check(sk.accept(delta(t,"vessels.self","gnss.GP",POS),t)==null);sk.resetPending();
        check(sk.accept(delta(t,"vessels.self","gnss.GP",ACC),t)==null);
        try{new SignalKPosition("vessels.self","gnss.GP","navigation.gnss.horizontalDilution");throw new AssertionError();}catch(IllegalArgumentException expected){checks++;}
        check(MarineLineCapture.privateAddress(InetAddress.getByName("192.168.1.15")));
        check(MarineLineCapture.privateAddress(InetAddress.getByName("fd01::1")));
        check(!MarineLineCapture.privateAddress(InetAddress.getByName("8.8.8.8")));
        check(!MarineLineCapture.privateAddress(InetAddress.getByName("2001:4860:4860::8888")));
        t=System.currentTimeMillis();tcp(new Nmea0183Position("GP"),new String[]{rmc(t,"GP","A"),gst(t,"GP")});
        t=System.currentTimeMillis();tcp(signal(),new String[]{delta(t,"vessels.self","gnss.GP",POS+","+ACC)});
        System.out.println("PASS "+checks+" marine parser and real loopback TCP checks (synthetic only)");
    }
}
