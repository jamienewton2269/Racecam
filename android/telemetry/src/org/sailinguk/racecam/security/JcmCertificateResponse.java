package org.sailinguk.racecam.security;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.Duration;
import java.util.Set;
import javax.security.auth.x500.X500Principal;
import org.bouncycastle.asn1.x500.X500NameBuilder;
import org.bouncycastle.asn1.x500.style.BCStyle;
import org.json.JSONObject;
import org.json.JSONArray;

/** Validate JCM v1 issuance response before any Keystore mutation. */
public final class JcmCertificateResponse {
    private JcmCertificateResponse() {}
    private static X509Certificate parse(String pem) throws Exception {
        if(pem==null || pem.length()>65536 || !pem.trim().matches(
            "-----BEGIN CERTIFICATE-----[\\r\\n]+[A-Za-z0-9+/=\\r\\n]+-----END CERTIFICATE-----"))
            throw new SecurityException("Invalid certificate PEM");
        return (X509Certificate)CertificateFactory.getInstance("X.509")
            .generateCertificate(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)));
    }
    public static X509Certificate[] validate(String response, DeviceIdentity identity,
            String expectedDevice, Set<X509Certificate> anchors, Instant now) throws Exception {
        if(response==null || response.length()>262144 || expectedDevice==null
                || expectedDevice.trim().isEmpty() || expectedDevice.length()>256)
            throw new SecurityException("Missing trusted response context");
        JSONObject obj=new JSONObject();
        android.util.JsonReader reader=new android.util.JsonReader(new java.io.StringReader(response));
        reader.setLenient(false);
        java.util.Set<String> seen=new java.util.HashSet<>();
        try {
            reader.beginObject();
            while(reader.hasNext()){
                String name=reader.nextName();
                if(!seen.add(name)) throw new SecurityException("Duplicate response field");
                switch(name){
                    case "certificate_pem": case "device_id": case "serial_hex": case "not_after":
                        if(reader.peek()!=android.util.JsonToken.STRING) throw new SecurityException("Expected string");
                        obj.put(name,reader.nextString());break;
                    case "chain_pem":
                        JSONArray values=new JSONArray();
                        reader.beginArray();
                        while(reader.hasNext()){
                            if(values.length()>=7 || reader.peek()!=android.util.JsonToken.STRING)
                                throw new SecurityException("Invalid certificate chain");
                            values.put(reader.nextString());
                        }
                        reader.endArray();obj.put(name,values);break;
                    default: throw new SecurityException("Unknown certificate response field");
                }
            }
            reader.endObject();
            if(reader.peek()!=android.util.JsonToken.END_DOCUMENT)
                throw new SecurityException("Trailing certificate response data");
        } finally {reader.close();}
        if(obj.length()!=5 || !expectedDevice.equals(obj.get("device_id")))
            throw new SecurityException("Unexpected certificate response identity");
        JSONArray ca=obj.getJSONArray("chain_pem");
        if(ca.length()<1 || ca.length()>7) throw new SecurityException("Invalid chain length");
        X509Certificate[] chain=new X509Certificate[ca.length()+1];
        chain[0]=parse(obj.getString("certificate_pem"));
        for(int i=0;i<ca.length();i++) chain[i+1]=parse(ca.getString(i));
        IssuedCertificateValidator.validate(identity.existingPublicKey(),chain,anchors,now);
        X509Certificate leaf=chain[0];
        X500Principal expected=new X500Principal(new X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.CN,expectedDevice).build().getEncoded());
        if(!expected.equals(leaf.getSubjectX500Principal()) || leaf.getExtensionValue("2.5.29.17")!=null)
            throw new SecurityException("Unexpected certificate subject");
        java.util.List<String> eku=leaf.getExtendedKeyUsage();
        if(eku==null || eku.size()!=1 || !"1.3.6.1.5.5.7.3.2".equals(eku.get(0)))
            throw new SecurityException("Unexpected certificate purpose");
        boolean[] usage=leaf.getKeyUsage();
        if((usage.length>5 && usage[5]) || (usage.length>6 && usage[6]))
            throw new SecurityException("CA signing usage forbidden");
        if(Duration.between(leaf.getNotBefore().toInstant(),leaf.getNotAfter().toInstant())
                .compareTo(Duration.ofDays(30))>0 || !now.isBefore(leaf.getNotAfter().toInstant())
                || leaf.getNotAfter().after(chain[1].getNotAfter()))
            throw new SecurityException("Invalid certificate lifetime");
        if(!leaf.getSerialNumber().toString(16).equals(obj.get("serial_hex"))
                || !leaf.getNotAfter().toInstant().equals(OffsetDateTime.parse(obj.getString("not_after")).toInstant()))
            throw new SecurityException("Certificate metadata mismatch");
        return chain;
    }
}
