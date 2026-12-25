package org.sailinguk.racecam.video;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.regex.*;
import javax.net.ssl.SSLSocket;
import org.sailinguk.racecam.security.MqttTlsConnection;

/** Uses only the explicitly provisioned HTTPS endpoint and receiver roots.
 * No redirects, proxy, request identity, implicit trust, or plaintext fallback.
 */
public final class VideoGrantClient {
    private VideoGrantClient(){}
    static final class GrantProtocolException extends IOException {
        GrantProtocolException(String message){super(message);}
    }
    private static final Pattern FIELD=Pattern.compile("\\s*\"([a-z_]+)\"\\s*:\\s*(?:\"([A-Za-z0-9_-]+)\"|([0-9]+))\\s*");
    static final class Grant implements AutoCloseable {
        final String path; final long expires;
        final byte[] token,key;
        Grant(String path,long expires,byte[] token,byte[] key){this.path=path;this.expires=expires;this.token=token;this.key=key;}
        public void close(){Arrays.fill(token,(byte)0);Arrays.fill(key,(byte)0);}
    }
    static Grant parse(String body,String expectedPath,long now)throws IOException{
        if(body==null||body.length()>1024||expectedPath==null||!expectedPath.matches("[A-Za-z0-9_-]{1,128}"))
            throw new GrantProtocolException("Invalid grant");
        String trimmed=body.trim();
        if(!trimmed.startsWith("{")||!trimmed.endsWith("}"))throw new GrantProtocolException("Invalid grant object");
        String fields=trimmed.substring(1,trimmed.length()-1);
        Map<String,String> strings=new HashMap<>(),numbers=new HashMap<>();
        for(String field:fields.split(",",-1)){
            Matcher m=FIELD.matcher(field);
            if(!m.matches()||strings.containsKey(m.group(1))||numbers.containsKey(m.group(1)))throw new GrantProtocolException("Invalid grant field");
            (m.group(2)!=null?strings:numbers).put(m.group(1),m.group(2)!=null?m.group(2):m.group(3));
        }
        if(!strings.keySet().equals(new HashSet<>(Arrays.asList("credential","path","srt_passphrase")))||
                !numbers.keySet().equals(new HashSet<>(Arrays.asList("expires","srt_key_bytes")))||
                !expectedPath.equals(strings.get("path"))||!"32".equals(numbers.get("srt_key_bytes")))
            throw new GrantProtocolException("Grant assignment or encryption mismatch");
        String token=strings.get("credential"),key=strings.get("srt_passphrase");
        if(!token.matches("[A-Za-z0-9_-]{43}")||!key.matches("[A-Za-z0-9_-]{43}")||token.equals(key))
            throw new GrantProtocolException("Invalid video credentials");
        long expiry;
        try{expiry=Long.parseLong(numbers.get("expires"));}catch(NumberFormatException e){throw new GrantProtocolException("Invalid grant expiry");}
        if(expiry<=now||expiry-now>300)throw new GrantProtocolException("Grant expired or lifetime outside policy");
        return new Grant(expectedPath,expiry,token.getBytes(StandardCharsets.US_ASCII),key.getBytes(StandardCharsets.US_ASCII));
    }
    private static String line(InputStream in)throws IOException {
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(int n=0;n<1024;n++){
            int c=in.read();
            if(c=='\r'){if(in.read()!='\n')throw new GrantProtocolException("Invalid HTTPS line");return b.toString("US-ASCII");}
            if(c<32||c>126)throw new GrantProtocolException("Invalid HTTPS response");
            b.write(c);
        }
        throw new GrantProtocolException("HTTPS line too long");
    }
    static String response(InputStream in)throws IOException {
        String status=line(in);
        if(status.matches("HTTP/1\\.[01] 503(?: .*)?"))throw new IOException("Video grant service temporarily unavailable");
        if(!status.matches("HTTP/1\\.[01] 201(?: .*)?"))throw new GrantProtocolException("Video grant denied");
        Map<String,String> headers=new HashMap<>();
        for(int n=0;n<32;n++){
            String h=line(in);
            if(h.isEmpty()){
                if(headers.containsKey("transfer-encoding")||! "application/json".equalsIgnoreCase(headers.get("content-type"))||
                    !"no-store".equalsIgnoreCase(headers.get("cache-control")))throw new GrantProtocolException("Unexpected grant response");
                int size;
                try{size=Integer.parseInt(headers.get("content-length"));}catch(Exception e){throw new GrantProtocolException("Invalid HTTPS length");}
                if(size<2||size>1024)throw new GrantProtocolException("Grant size outside policy");
                byte[] data=new byte[size];
                try{new DataInputStream(in).readFully(data);}catch(EOFException e){throw new GrantProtocolException("Truncated grant");}
                try{
                    for(byte c:data)if(c<32||c>126)throw new GrantProtocolException("Non-ASCII grant");
                    return new String(data,StandardCharsets.US_ASCII);
                }finally{Arrays.fill(data,(byte)0);}
            }
            int colon=h.indexOf(':');
            if(colon<=0)throw new GrantProtocolException("Invalid HTTPS header");
            String name=h.substring(0,colon).toLowerCase(Locale.ROOT);
            if(!name.matches("[a-z0-9-]+")||headers.put(name,h.substring(colon+1).trim())!=null)
                throw new GrantProtocolException("Repeated or malformed HTTPS header");
        }
        throw new GrantProtocolException("Too many HTTPS headers");
    }
    private static Grant obtain(String receiverDns,int httpsPort,String assignedPath,
            PrivateKey privateKey,X509Certificate[] chain,Set<X509Certificate> receiverRoots)throws Exception{
        Grant grant=null;
        try(SSLSocket socket=MqttTlsConnection.connectForVideoGrant(receiverDns,httpsPort,privateKey,chain,receiverRoots)){
            socket.setSoTimeout(5000);
            OutputStream out=socket.getOutputStream();
            out.write(("POST /v1/video/grant HTTP/1.1\r\nHost: "+receiverDns+":"+httpsPort+
                "\r\nContent-Length: 0\r\nConnection: close\r\nAccept: application/json\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            grant=parse(response(new BufferedInputStream(socket.getInputStream())),assignedPath,System.currentTimeMillis()/1000L);
        }catch(GrantProtocolException e){
            if(grant!=null)grant.close();
            throw new SecurityException("Invalid or denied video grant",e);
        }catch(Exception e){
            if(grant!=null)grant.close();
            throw e;
        }
        return grant;
    }
    public static NativeSrtPublisher open(String receiverDns,int httpsPort,int srtPort,String assignedPath,
            PrivateKey privateKey,X509Certificate[] chain,Set<X509Certificate> receiverRoots,int latencyMs)throws Exception{
        try(Grant grant=obtain(receiverDns,httpsPort,assignedPath,privateKey,chain,receiverRoots)){
            return NativeSrtPublisher.open(receiverDns,srtPort,grant.path,grant.token,grant.key,latencyMs);
        }
    }
}
