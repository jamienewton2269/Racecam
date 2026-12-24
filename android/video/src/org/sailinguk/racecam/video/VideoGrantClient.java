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
    private static final Pattern FIELD=Pattern.compile("\\s*\"([a-z_]+)\"\\s*:\\s*(?:\"([A-Za-z0-9_-]+)\"|([0-9]+))\\s*");
    static final class Grant implements AutoCloseable {
        final String path; final long expires;
        final byte[] token,key;
        Grant(String path,long expires,byte[] token,byte[] key){this.path=path;this.expires=expires;this.token=token;this.key=key;}
        public void close(){Arrays.fill(token,(byte)0);Arrays.fill(key,(byte)0);}
    }
    static Grant parse(String body,String expectedPath,long now)throws IOException{
        if(body==null||body.length()>1024||expectedPath==null||!expectedPath.matches("[A-Za-z0-9_-]{1,128}"))
            throw new IOException("Invalid grant");
        String trimmed=body.trim();
        if(!trimmed.startsWith("{")||!trimmed.endsWith("}"))throw new IOException("Invalid grant object");
        String fields=trimmed.substring(1,trimmed.length()-1);
        Map<String,String> strings=new HashMap<>(),numbers=new HashMap<>();
        for(String field:fields.split(",",-1)){
            Matcher m=FIELD.matcher(field);
            if(!m.matches()||strings.containsKey(m.group(1))||numbers.containsKey(m.group(1)))throw new IOException("Invalid grant field");
            (m.group(2)!=null?strings:numbers).put(m.group(1),m.group(2)!=null?m.group(2):m.group(3));
        }
        if(!strings.keySet().equals(new HashSet<>(Arrays.asList("credential","path","srt_passphrase")))||
                !numbers.keySet().equals(new HashSet<>(Arrays.asList("expires","srt_key_bytes")))||
                !expectedPath.equals(strings.get("path"))||!"32".equals(numbers.get("srt_key_bytes")))
            throw new IOException("Grant assignment or encryption mismatch");
        String token=strings.get("credential"),key=strings.get("srt_passphrase");
        if(!token.matches("[A-Za-z0-9_-]{43}")||!key.matches("[A-Za-z0-9_-]{43}")||token.equals(key))
            throw new IOException("Invalid video credentials");
        long expiry;
        try{expiry=Long.parseLong(numbers.get("expires"));}catch(NumberFormatException e){throw new IOException("Invalid grant expiry");}
        if(expiry<=now||expiry-now>300)throw new IOException("Grant expired or lifetime outside policy");
        return new Grant(expectedPath,expiry,token.getBytes(StandardCharsets.US_ASCII),key.getBytes(StandardCharsets.US_ASCII));
    }
    private static String line(InputStream in)throws IOException {
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(int n=0;n<1024;n++){
            int c=in.read();
            if(c=='\r'){if(in.read()!='\n')throw new IOException("Invalid HTTPS line");return b.toString("US-ASCII");}
            if(c<32||c>126)throw new IOException("Invalid HTTPS response");
            b.write(c);
        }
        throw new IOException("HTTPS line too long");
    }
    static String response(InputStream in)throws IOException {
        if(!line(in).matches("HTTP/1\\.[01] 201(?: .*)?"))throw new IOException("Video grant denied");
        Map<String,String> headers=new HashMap<>();
        for(int n=0;n<32;n++){
            String h=line(in);
            if(h.isEmpty()){
                if(headers.containsKey("transfer-encoding")||! "application/json".equalsIgnoreCase(headers.get("content-type"))||
                    !"no-store".equalsIgnoreCase(headers.get("cache-control")))throw new IOException("Unexpected grant response");
                int size;
                try{size=Integer.parseInt(headers.get("content-length"));}catch(Exception e){throw new IOException("Invalid HTTPS length");}
                if(size<2||size>1024)throw new IOException("Grant size outside policy");
                byte[] data=new byte[size];
                new DataInputStream(in).readFully(data);
                try{
                    for(byte c:data)if(c<32||c>126)throw new IOException("Non-ASCII grant");
                    return new String(data,StandardCharsets.US_ASCII);
                }finally{Arrays.fill(data,(byte)0);}
            }
            int colon=h.indexOf(':');
            if(colon<=0)throw new IOException("Invalid HTTPS header");
            String name=h.substring(0,colon).toLowerCase(Locale.ROOT);
            if(!name.matches("[a-z0-9-]+")||headers.put(name,h.substring(colon+1).trim())!=null)
                throw new IOException("Repeated or malformed HTTPS header");
        }
        throw new IOException("Too many HTTPS headers");
    }
    public static NativeSrtPublisher open(String receiverDns,int httpsPort,int srtPort,String assignedPath,
            PrivateKey privateKey,X509Certificate[] chain,Set<X509Certificate> receiverRoots,int latencyMs)throws Exception{
        try(SSLSocket socket=MqttTlsConnection.connectForVideoGrant(receiverDns,httpsPort,privateKey,chain,receiverRoots)){
            socket.setSoTimeout(5000);
            OutputStream out=socket.getOutputStream();
            out.write(("POST /v1/video/grant HTTP/1.1\r\nHost: "+receiverDns+":"+httpsPort+
                "\r\nContent-Length: 0\r\nConnection: close\r\nAccept: application/json\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            try(Grant grant=parse(response(new BufferedInputStream(socket.getInputStream())),assignedPath,System.currentTimeMillis()/1000L)){
                return NativeSrtPublisher.open(receiverDns,srtPort,grant.path,grant.token,grant.key,latencyMs);
            }
        }
    }
}
