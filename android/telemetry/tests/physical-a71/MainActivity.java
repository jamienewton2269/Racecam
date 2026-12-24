package org.sailinguk.racecam.acceptance20261224;
import android.app.Activity;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.widget.TextView;
import java.io.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.security.cert.X509Certificate;
import java.security.cert.CertificateFactory;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;
import org.sailinguk.racecam.security.DeviceIdentity;
import org.sailinguk.racecam.telemetry.EventOutbox;
import org.sailinguk.racecam.telemetry.MqttPublisher;

public final class MainActivity extends Activity {
  static final String ALIAS="racecam.identity.a71-tls-v2";
  static final String LEGACY="racecam.identity.a71-legacy";
  static final String TOPIC="sailinguk/v1/clubs/bsc/races/r1/devices/d1/events";
  private void write(String name,String text)throws Exception {
    try(FileOutputStream out=openFileOutput(name,MODE_PRIVATE)){out.write(text.getBytes(StandardCharsets.UTF_8));}
  }
  private KeyStore ks()throws Exception {KeyStore k=KeyStore.getInstance("AndroidKeyStore");k.load(null);return k;}
  private X509Certificate cert(String file)throws Exception {
    try(InputStream in=openFileInput(file)){return (X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in);}
  }
  public void onCreate(Bundle b){
    super.onCreate(b);
    TextView v=new TextView(this); v.setText("RaceCam isolated A71 acceptance test");setContentView(v);
    final String mode=getIntent().getStringExtra("mode");
    new Thread(()->{
      String result;
      try {
        if("generate".equals(mode)){
          if(!ks().containsAlias(LEGACY)){
            KeyPairGenerator oldKey=KeyPairGenerator.getInstance("EC","AndroidKeyStore");
            oldKey.initialize(new KeyGenParameterSpec.Builder(LEGACY,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
              .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build());
            oldKey.generateKeyPair();
          }
          PublicKey previous=ks().getCertificate(LEGACY).getPublicKey();
          boolean denied=false;
          try{new DeviceIdentity("a71-legacy").ensure();}catch(SecurityException expected){denied=true;}
          if(!denied || !Arrays.equals(previous.getEncoded(),ks().getCertificate(LEGACY).getPublicKey().getEncoded()))
              throw new SecurityException("legacy identity not preserved");
          DeviceIdentity identity=new DeviceIdentity("a71-tls-v2");
          PublicKey p=identity.ensure(); PrivateKey k=identity.signingKey();
          if(k.getEncoded()!=null)throw new SecurityException("exportable key");
          android.security.keystore.KeyInfo info=KeyFactory.getInstance("EC","AndroidKeyStore").getKeySpec(k,android.security.keystore.KeyInfo.class);
          Signature raw=Signature.getInstance("NONEwithECDSA"); byte[] digest=MessageDigest.getInstance("SHA-256").digest("TLS signing fixture".getBytes(StandardCharsets.UTF_8));raw.initSign(k);raw.update(digest);byte[] sig=raw.sign();raw.initVerify(p);raw.update(digest);if(!raw.verify(sig))throw new SecurityException("TLS signing proof failed");
          write("public.pem","-----BEGIN PUBLIC KEY-----\n"+java.util.Base64.getMimeEncoder(64,new byte[]{10}).encodeToString(p.getEncoded())+"\n-----END PUBLIC KEY-----\n");
          result="PASS legacy key preserved and rejected; raw TLS signing verified; non-exportable key hardware="+info.isInsideSecureHardware();
        }else {
          try(EventOutbox box=new EventOutbox(this,"bsc","r1","d1")){
            if("enqueue".equals(mode)){
              if(box.count()==0){
                JSONObject fix=new JSONObject().put("type","position").put("race_id","r1").put("device_id","d1").put("session_id","a71lab").put("sequence",1)
                  .put("fix_ms",System.currentTimeMillis()).put("latitude",53.5).put("longitude",-3.1).put("accuracy_m",5);
                box.enqueue("a71lab:1",TOPIC,fix.toString().getBytes(StandardCharsets.UTF_8));
              }
              result="PASS queue count="+box.count();
            }else if("count".equals(mode)){result="PASS persisted queue count="+box.count();}
            else if("attempt".equals(mode)){
              long before=box.count(); String status;
              try{
                DeviceIdentity identity=new DeviceIdentity("a71-tls-v2");
                X509Certificate leaf=cert("device.pem"), ca=cert("ca.pem");
                String leafPem=new String(java.nio.file.Files.readAllBytes(new File(getFilesDir(),"device.pem").toPath()),StandardCharsets.US_ASCII);
                String caPem=new String(java.nio.file.Files.readAllBytes(new File(getFilesDir(),"ca.pem").toPath()),StandardCharsets.US_ASCII);
                JSONObject response=new JSONObject().put("certificate_pem",leafPem).put("chain_pem",new org.json.JSONArray().put(caPem))
                  .put("device_id","yacht-1").put("serial_hex",leaf.getSerialNumber().toString(16)).put("not_after",leaf.getNotAfter().toInstant().toString());
                identity.installIssuedCertificate(response.toString(),"yacht-1",Collections.singleton(ca));
                X509Certificate[] chain=identity.validatedChain("yacht-1",Collections.singleton(ca));
                String host=getIntent().getStringExtra("host");
                if(host==null)throw new IllegalArgumentException("Explicit disposable receiver FQDN required");
                try(MqttPublisher p=MqttPublisher.connect(host,"a71-lab",identity.signingKey(),chain,Collections.singleton(ca))){
                  status=p.publishNext(box)?"COMMITTED":"EMPTY";
                }
              }catch(Exception failure){status="RETAINED "+failure.getClass().getSimpleName()+" "+failure.getMessage();}
              result=status+" before="+before+" after="+box.count();
            }else throw new IllegalArgumentException("unknown mode");
          }
        }
      }catch(Exception ex){result="FAIL "+ex.getClass().getSimpleName()+" "+ex.getMessage();}
      try{write("result.txt",result);}catch(Exception ignored){}
      final String shown=result;runOnUiThread(()->v.setText(shown));
    }).start();
  }
}