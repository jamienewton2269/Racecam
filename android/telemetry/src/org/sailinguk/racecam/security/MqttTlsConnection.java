package org.sailinguk.racecam.security;

import java.net.*;
import java.io.IOException;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import javax.net.ssl.*;

/** One broker connection. Caller owns MQTT protocol, retry and socket lifetime. */
public final class MqttTlsConnection {
    private MqttTlsConnection() {}
    public static SSLSocket connect(String host, PrivateKey key, X509Certificate[] chain,
            Set<X509Certificate> serverRoots) throws Exception {
        return connectAt(host,key,chain,serverRoots,8883);
    }
    /** Explicit isolated acceptance endpoint; never selected by production configuration. */
    public static SSLSocket connectForLab(String host, PrivateKey key, X509Certificate[] chain,
            Set<X509Certificate> serverRoots) throws Exception {
        return connectAt(host,key,chain,serverRoots,28883);
    }
    /** HTTPS grant endpoint, using an independently provisioned receiver trust anchor. */
    public static SSLSocket connectForVideoGrant(String host,int port,PrivateKey key,
            X509Certificate[] chain,Set<X509Certificate> serverRoots)throws Exception {
        if(port<1||port>65535)throw new IllegalArgumentException("Invalid TLS endpoint");
        return connectAt(host,key,chain,serverRoots,port);
    }
    private static SSLSocket connectAt(String host, PrivateKey key, X509Certificate[] chain,
            Set<X509Certificate> serverRoots,int port) throws Exception {
        if(host==null || !host.matches("(?i)[a-z0-9-]+(?:\\.[a-z0-9-]+)+")
                || host.matches("[0-9.]+") || key==null || key.getEncoded()!=null
                || chain==null || chain.length<2 || serverRoots==null || serverRoots.isEmpty())
            throw new SecurityException("Incomplete MQTT TLS configuration");
        final X509Certificate[] clientChain=chain.clone();
        clientChain[0].checkValidity();
        if(clientChain[0].getBasicConstraints()!=-1 ||
                !Collections.singletonList("1.3.6.1.5.5.7.3.2").equals(clientChain[0].getExtendedKeyUsage()))
            throw new SecurityException("Invalid client certificate purpose");
        KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType());trust.load(null);
        int i=0;
        for(X509Certificate root:serverRoots){
            root.checkValidity();
            if(root.getBasicConstraints()<0) throw new SecurityException("Invalid broker trust anchor");
            trust.setCertificateEntry("broker-"+i++,root);
        }
        TrustManagerFactory tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tm.init(trust);
        X509KeyManager km=new X509KeyManager(){
            public String[] getClientAliases(String type,Principal[] issuers){
                if(!"EC".equals(type)) return null;
                if(issuers!=null && issuers.length>0){
                    boolean match=false;
                    for(Principal issuer:issuers) for(X509Certificate c:clientChain)
                        if(issuer.equals(c.getIssuerX500Principal())) match=true;
                    if(!match)return null;
                }
                return new String[]{"device"};
            }
            public String chooseClientAlias(String[] types,Principal[] issuers,Socket socket){
                if(types!=null)for(String type:types)if(getClientAliases(type,issuers)!=null)return "device";
                return null;
            }
            public String[] getServerAliases(String t,Principal[] i){return null;}
            public String chooseServerAlias(String t,Principal[] i,Socket s){return null;}
            public X509Certificate[] getCertificateChain(String a){return "device".equals(a)?clientChain.clone():null;}
            public PrivateKey getPrivateKey(String a){return "device".equals(a)?key:null;}
        };
        SSLContext context=SSLContext.getInstance("TLS");
        context.init(new KeyManager[]{km},tm.getTrustManagers(),null);
        InetAddress[] addresses=InetAddress.getAllByName(host);
        Arrays.sort(addresses,Comparator.comparingInt(a->a instanceof Inet6Address?0:1));
        IOException last=null;
        for(InetAddress address:addresses){
            Socket raw=new Socket();
            SSLSocket tls=null;
            try{
                raw.connect(new InetSocketAddress(address,port),5000);
                tls=(SSLSocket)context.getSocketFactory().createSocket(raw,host,port,true);
                tls.setSoTimeout(10000);
                SSLParameters p=tls.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                p.setServerNames(Collections.singletonList(new SNIHostName(host)));
                ArrayList<String> protocols=new ArrayList<>();
                for(String v:tls.getSupportedProtocols())if("TLSv1.3".equals(v)||"TLSv1.2".equals(v))protocols.add(v);
                if(protocols.isEmpty())throw new SecurityException("No approved TLS protocol");
                p.setProtocols(protocols.toArray(new String[0]));
                tls.setSSLParameters(p);
                tls.startHandshake();
                java.security.cert.Certificate[] local=tls.getSession().getLocalCertificates();
                if(local==null || local.length==0 || !clientChain[0].equals(local[0]))
                    throw new SecurityException("Broker did not authenticate device certificate");
                return tls;
            }catch(SSLException e){
                if(tls!=null)try{tls.close();}catch(IOException ignored){}
                try{raw.close();}catch(IOException ignored){}
                throw e;
            }catch(IOException e){
                last=e;
                if(tls!=null)try{tls.close();}catch(IOException ignored){}
                try{raw.close();}catch(IOException ignored){}
            }catch(RuntimeException e){
                if(tls!=null)try{tls.close();}catch(IOException ignored){}
                try{raw.close();}catch(IOException ignored){}
                throw e;
            }
        }
        throw new IOException("Broker unreachable",last);
    }
}
