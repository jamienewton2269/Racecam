package org.sailinguk.racecam.security;

import java.net.URL;
import java.net.URI;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Set;
import javax.net.ssl.*;
import java.net.Socket;
import java.io.IOException;
import java.net.InetAddress;

/** Initial enrolment only. Endpoint and roots must be independently authenticated.
 * No client certificate, redirects, automatic application retries or trust bypass.
 */
public final class JcmHttpsTransport {
    private final URL endpoint;
    private final SSLSocketFactory factory;
    public JcmHttpsTransport(URI trustedOrigin, Set<X509Certificate> roots) throws Exception {
        if (trustedOrigin==null || !"https".equals(trustedOrigin.getScheme())
            || trustedOrigin.getHost()==null || trustedOrigin.getUserInfo()!=null
            || trustedOrigin.getQuery()!=null || trustedOrigin.getFragment()!=null
            || !(trustedOrigin.getPath().isEmpty() || "/".equals(trustedOrigin.getPath()))
            || !trustedOrigin.getHost().matches("(?i)[a-z0-9-]+(?:\\.[a-z0-9-]+)+")
            || trustedOrigin.getHost().matches("[0-9.]+"))
            throw new SecurityException("Trusted HTTPS DNS origin required");
        endpoint=trustedOrigin.resolve("/v1/enrolments").toURL();
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        if(roots==null) tm.init((KeyStore)null); // public CA mode, explicitly selected by caller
        else {
            if(roots.isEmpty()) throw new SecurityException("Empty club trust");
            KeyStore ks=KeyStore.getInstance(KeyStore.getDefaultType());ks.load(null);
            int i=0;
            for(X509Certificate root:roots){
                root.checkValidity();
                if(root.getBasicConstraints()<0) throw new SecurityException("Non-CA trust anchor");
                ks.setCertificateEntry("club-"+i++,root);
            }
            tm.init(ks);
        }
        SSLContext tls=SSLContext.getInstance("TLS");
        tls.init(new KeyManager[0],tm.getTrustManagers(),null);
        factory=new RestrictedFactory(tls.getSocketFactory());
    }
    public static final class Result {
        public final int status;
        public final String body;
        private Result(int status,String body){this.status=status;this.body=body;}
    }
    /** Worker thread only. Request must already have been saved durably. */
    public Result submit(EnrolmentStore store) throws Exception {
        String request=store.load();
        if(request==null) throw new SecurityException("No pending enrolment");
        byte[] bytes=request.getBytes(StandardCharsets.UTF_8);
        if(bytes.length==0 || bytes.length>262144) throw new SecurityException("Invalid request size");
        HttpsURLConnection c=(HttpsURLConnection)endpoint.openConnection();
        try {
            c.setSSLSocketFactory(factory);
            // Explicit platform HTTPS hostname verification, never a permissive callback.
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);c.setReadTimeout(15000);
            c.setUseCaches(false);c.setDoOutput(true);c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type","application/json");
            c.setRequestProperty("Accept","application/json");
            c.setRequestProperty("Cache-Control","no-store");
            c.setFixedLengthStreamingMode(bytes.length);
            try(OutputStream out=c.getOutputStream()){out.write(bytes);}
            int status=c.getResponseCode();
            if(status>=300 && status<400) throw new SecurityException("Redirect forbidden");
            if(status!=200 && status!=400 && status!=403 && status!=503)
                throw new IOException("Unexpected enrolment status");
            String type=c.getContentType();
            if(type==null || !"application/json".equalsIgnoreCase(type.split(";",2)[0].trim()))
                throw new IOException("Unexpected response type");
            InputStream in=status==200?c.getInputStream():c.getErrorStream();
            if(in==null) throw new IOException("Missing response");
            try(InputStream input=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buf=new byte[4096];int n;
                while((n=input.read(buf))!=-1){
                    if(out.size()+n>262144) throw new IOException("Response too large");
                    out.write(buf,0,n);
                }
                return new Result(status,new String(out.toByteArray(),StandardCharsets.UTF_8));
            }
        } finally {c.disconnect();}
    }
    private static final class RestrictedFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        RestrictedFactory(SSLSocketFactory delegate){this.delegate=delegate;}
        private Socket restrict(Socket socket) throws IOException {
            SSLSocket s=(SSLSocket)socket;
            java.util.ArrayList<String> allowed=new java.util.ArrayList<>();
            for(String p:s.getSupportedProtocols()) if("TLSv1.3".equals(p)||"TLSv1.2".equals(p)) allowed.add(p);
            if(allowed.isEmpty()){s.close();throw new IOException("TLS 1.2 unavailable");}
            s.setEnabledProtocols(allowed.toArray(new String[0]));
            return s;
        }
        public String[] getDefaultCipherSuites(){return delegate.getDefaultCipherSuites();}
        public String[] getSupportedCipherSuites(){return delegate.getSupportedCipherSuites();}
        public Socket createSocket() throws IOException{return restrict(delegate.createSocket());}
        public Socket createSocket(Socket s,String h,int p,boolean close)throws IOException{return restrict(delegate.createSocket(s,h,p,close));}
        public Socket createSocket(String h,int p)throws IOException{return restrict(delegate.createSocket(h,p));}
        public Socket createSocket(String h,int p,InetAddress a,int q)throws IOException{return restrict(delegate.createSocket(h,p,a,q));}
        public Socket createSocket(InetAddress h,int p)throws IOException{return restrict(delegate.createSocket(h,p));}
        public Socket createSocket(InetAddress h,int p,InetAddress a,int q)throws IOException{return restrict(delegate.createSocket(h,p,a,q));}
    }
}
