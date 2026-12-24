package org.sailinguk.racecam.video;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Encrypted SRT transport for an already authenticated short-lived video grant.
 * No transport fallback. A failed write closes the socket; reconnect with a fresh grant
 * and reset the muxer so the next stream starts with a decodable keyframe.
 */
public final class NativeSrtPublisher implements AutoCloseable {
    static { System.loadLibrary("racecam_srt"); }
    private long socket;
    private NativeSrtPublisher(long socket) { this.socket=socket; }
    public static NativeSrtPublisher open(String dnsHost,int port,String path,byte[] token,
            byte[] passphrase,int latencyMs)throws IOException {
        if(dnsHost==null||dnsHost.length()>253||
                !dnsHost.matches("(?i)(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?"))
            throw new IllegalArgumentException("Receiver DNS name required");
        return connect(dnsHost,port,path,token,passphrase,latencyMs);
    }
    static NativeSrtPublisher openForAcceptance(int port,String path,byte[] token,
            byte[] passphrase,int latencyMs)throws IOException {
        return connect("127.0.0.1",port,path,token,passphrase,latencyMs);
    }
    private static boolean secret(byte[] v){
        if(v==null||v.length!=43)return false;
        for(byte c:v)if(!((c>='A'&&c<='Z')||(c>='a'&&c<='z')||(c>='0'&&c<='9')||c=='-'||c=='_'))return false;
        return true;
    }
    private static NativeSrtPublisher connect(String host,int port,String path,byte[] token,
            byte[] passphrase,int latencyMs)throws IOException {
        if(port<1||port>65535||path==null||!path.matches("[A-Za-z0-9_-]{1,128}")||
                !secret(token)||!secret(passphrase)||Arrays.equals(token,passphrase)||
                latencyMs<120||latencyMs>5000)throw new IllegalArgumentException("Invalid video grant or SRT settings");
        byte[] prefix=("publish:"+path+":racecam:").getBytes(StandardCharsets.US_ASCII);
        byte[] id=Arrays.copyOf(prefix,prefix.length+token.length);
        byte[] key=passphrase.clone();
        try {
            System.arraycopy(token,0,id,prefix.length,token.length);
            long handle=nativeOpen(host,port,id,key,latencyMs);
            if(handle<=0)throw new IOException("Encrypted SRT connection failed");
            return new NativeSrtPublisher(handle);
        }finally{Arrays.fill(key,(byte)0);Arrays.fill(id,(byte)0);}
    }
    public synchronized void send(byte[] ts)throws IOException {
        if(socket==0)throw new IOException("SRT publisher closed");
        if(ts==null||ts.length%188!=0)throw new IllegalArgumentException("Complete TS packets required");
        for(int i=0;i<ts.length;i+=188)if(ts[i]!=0x47)throw new IllegalArgumentException("Invalid TS sync");
        try {
            for(int offset=0;offset<ts.length;){
                int n=Math.min(1316,ts.length-offset);
                nativeSend(socket,ts,offset,n);
                offset+=n;
            }
        }catch(IOException e){close();throw e;}
    }
    @Override public synchronized void close(){
        if(socket!=0){long old=socket;socket=0;nativeClose(old);}
    }
    private static native long nativeOpen(String host,int port,byte[] streamId,byte[] key,int latencyMs)throws IOException;
    private static native void nativeSend(long socket,byte[] ts,int offset,int count)throws IOException;
    private static native void nativeClose(long socket);
}
