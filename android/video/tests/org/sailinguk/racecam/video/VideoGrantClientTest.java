package org.sailinguk.racecam.video;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
public final class VideoGrantClientTest {
    interface Step{void run()throws Exception;}
    static void reject(Step x)throws Exception{try{x.run();throw new AssertionError("Invalid grant accepted");}catch(IOException expected){}}
    public static void main(String[] args)throws Exception{
        char[] a=new char[43],b=new char[43];Arrays.fill(a,'A');Arrays.fill(b,'B');
        String token=new String(a),key=new String(b);
        String body="{\"credential\":\""+token+"\",\"path\":\"camera\",\"expires\":1300,\"srt_passphrase\":\""+key+"\",\"srt_key_bytes\":32}";
        try(VideoGrantClient.Grant g=VideoGrantClient.parse(body,"camera",1000)){
            if(g.expires!=1300||!Arrays.equals(g.token,token.getBytes(StandardCharsets.US_ASCII)))throw new AssertionError();
            g.close();if(g.key[0]!=0||g.token[0]!=0)throw new AssertionError("Grant not cleared");
        }
        reject(()->VideoGrantClient.parse(body,"other",1000));
        reject(()->VideoGrantClient.parse(body,"camera",1300));
        reject(()->VideoGrantClient.parse(body,"camera",999));
        reject(()->VideoGrantClient.parse(body.replace("\"srt_key_bytes\":32","\"srt_key_bytes\":16"),"camera",1000));
        reject(()->VideoGrantClient.parse(body.replace(key,token),"camera",1000));
        reject(()->VideoGrantClient.parse(body.replace("\"path\":\"camera\"","\"path\":\"camera\",\"path\":\"camera\""),"camera",1000));
        String response="HTTP/1.0 201 Created\r\nContent-Type: application/json\r\nCache-Control: no-store\r\nContent-Length: "+body.length()+"\r\nConnection: close\r\n\r\n"+body;
        if(!body.equals(VideoGrantClient.response(new ByteArrayInputStream(response.getBytes(StandardCharsets.US_ASCII)))))throw new AssertionError();
        for(String invalid:new String[]{response.replace("201 Created","302 Found"),response.replace("no-store","public"),response.replace("Content-Type:","Transfer-Encoding: chunked\r\nContent-Type:"),response.substring(0,response.length()-1)})
            reject(()->VideoGrantClient.response(new ByteArrayInputStream(invalid.getBytes(StandardCharsets.US_ASCII))));
        try{VideoGrantClient.response(new ByteArrayInputStream("HTTP/1.1 403 Denied\r\n".getBytes(StandardCharsets.US_ASCII)));throw new AssertionError();}catch(VideoGrantClient.GrantProtocolException expected){}
        try{VideoGrantClient.response(new ByteArrayInputStream("HTTP/1.1 503 Unavailable\r\n".getBytes(StandardCharsets.US_ASCII)));throw new AssertionError();}catch(VideoGrantClient.GrantProtocolException e){throw new AssertionError("Availability treated as security denial");}catch(IOException expected){}
        System.out.println("PASS grant assignment, time, credential separation, duplicate fields, HTTPS status, bounded response and no-store");
    }
}
