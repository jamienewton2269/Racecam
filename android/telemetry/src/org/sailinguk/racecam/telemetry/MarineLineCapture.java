package org.sailinguk.racecam.telemetry;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Read-only explicitly configured onboard TCP feed, no discovery or commands.
 * Raw NMEA and Signal K TCP are not authenticated; only private/link-local/
 * loopback addresses on an isolated trusted marine LAN or approved VPN.
 */
public final class MarineLineCapture implements AutoCloseable {
    public interface Sink {void stored(MarineFix fix)throws Exception;}
    public interface Observer {void state(String state);}
    private final String host;private final int port;
    private final MarineFix.Decoder decoder;private final Sink sink;private final Observer observer;
    private final AtomicBoolean stopped=new AtomicBoolean(false);
    private volatile Socket socket;private Thread worker;
    public MarineLineCapture(String host,int port,MarineFix.Decoder decoder,Sink sink,Observer observer){
        if(host==null||host.length()>253||!host.matches("[A-Za-z0-9_.:%-]+")||port<1||port>65535||
           decoder==null||sink==null||observer==null)throw new IllegalArgumentException("Explicit marine endpoint required");
        this.host=host;this.port=port;this.decoder=decoder;this.sink=sink;this.observer=observer;
    }
    static boolean privateAddress(InetAddress a){
        if(a.isAnyLocalAddress()||a.isMulticastAddress())return false;
        byte[] b=a.getAddress();
        return a.isLoopbackAddress()||a.isSiteLocalAddress()||a.isLinkLocalAddress()||
               (b.length==16&&(b[0]&0xfe)==0xfc);
    }
    static String line(InputStream input,int max)throws IOException {
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        for(;;){
            int c=input.read();
            if(c<0){if(b.size()==0)return null;throw new IOException("Incomplete marine line");}
            if(c=='\n'){
                byte[] bytes=b.toByteArray();int len=bytes.length;
                if(len>0&&bytes[len-1]=='\r')len--;
                return new String(bytes,0,len,StandardCharsets.UTF_8);
            }
            if(b.size()>=max)throw new IOException("Oversized marine line");
            b.write(c);
        }
    }
    private Socket connect()throws IOException{
        InetAddress[] addresses=InetAddress.getAllByName(host);
        for(InetAddress a:addresses)if(!privateAddress(a))throw new SecurityException("Marine feed resolved outside trusted private address space");
        Arrays.sort(addresses,Comparator.comparingInt(a->a instanceof Inet6Address?0:1));
        IOException last=null;
        for(int i=0;i<Math.min(4,addresses.length)&&!stopped.get();i++){
            Socket s=new Socket();socket=s;
            if(stopped.get()){s.close();break;}
            try{s.connect(new InetSocketAddress(addresses[i],port),3000);s.setSoTimeout(5000);return s;}
            catch(IOException e){last=e;try{s.close();}catch(IOException ignored){}}
        }
        throw new IOException("Marine source unavailable",last);
    }
    public synchronized void start(){
        if(worker!=null||stopped.get())throw new IllegalStateException("One capture lifecycle");
        worker=new Thread(()->{
            while(!stopped.get()){
                try(Socket s=connect();InputStream in=new BufferedInputStream(s.getInputStream())){
                    decoder.resetPending();observer.state("CONNECTED");
                    while(!stopped.get()){
                        String line=line(in,8192);if(line==null)throw new EOFException();
                        MarineFix fix=decoder.accept(line,System.currentTimeMillis());
                        if(fix!=null&&!stopped.get()){try{sink.stored(fix);}catch(Exception e){throw new IllegalStateException("Outbox write failed",e);}observer.state("FIX_STORED");}
                    }
                }catch(SecurityException e){if(!stopped.get())observer.state("SECURITY_ERROR");break;}
                catch(IOException e){if(!stopped.get())observer.state("SOURCE_UNAVAILABLE");}
                catch(Exception e){if(!stopped.get())observer.state("LOCAL_ERROR");break;}
                finally{socket=null;decoder.resetPending();}
                if(!stopped.get())try{Thread.sleep(1000);}catch(InterruptedException e){break;}
            }
            stopped.set(true);
        },"racecam-marine-input");
        worker.start();
    }
    @Override public void close(){
        stopped.set(true);Socket active=socket;if(active!=null)try{active.close();}catch(IOException ignored){}
        Thread t; synchronized(this){t=worker;}
        if(t!=null&&t!=Thread.currentThread()){t.interrupt();try{t.join(4000);}catch(InterruptedException e){Thread.currentThread().interrupt();}}
    }
}
