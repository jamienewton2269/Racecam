package org.sailinguk.racecam.video;
import java.nio.file.*;
import java.util.Arrays;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
public final class NativeSrtPublisherTest {
    public static void main(String[] args)throws Exception{
        int port=Integer.parseInt(args[0]);byte[] secret=args[1].getBytes(StandardCharsets.US_ASCII);
        byte[] token=new byte[43];Arrays.fill(token,(byte)'T');
        if(args[2].equals("reject")){
            try(NativeSrtPublisher s=NativeSrtPublisher.openForAcceptance(port,"camera",token,secret,120)){
                throw new AssertionError("Wrong encryption accepted");
            }catch(IOException expected){System.out.println("PASS incompatible encryption refused");}
            return;
        }
        byte[] ts=Files.readAllBytes(Paths.get(args[2]));
        try(NativeSrtPublisher s=NativeSrtPublisher.openForAcceptance(port,"camera",token,secret,120)){
            try{s.send(new byte[188]);throw new AssertionError("Invalid TS accepted");}
            catch(IllegalArgumentException expected){}
            for(int i=0;i<ts.length;){
                int n=Math.min(1316,ts.length-i);s.send(Arrays.copyOfRange(ts,i,i+n));i+=n;
                Thread.sleep(10);
            }
            Thread.sleep(2500);
        }
        System.out.println("PASS native encrypted SRT transfer");
    }
}
