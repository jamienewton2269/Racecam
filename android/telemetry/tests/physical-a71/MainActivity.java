package org.sailinguk.racecam.acceptance20261224;
import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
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
import org.sailinguk.racecam.telemetry.BrokerWorker;
import org.sailinguk.racecam.telemetry.GpsCapture;
import org.sailinguk.racecam.telemetry.PositionProducer;
import org.sailinguk.racecam.telemetry.MarineFix;
import org.sailinguk.racecam.telemetry.Nmea0183Position;
import org.sailinguk.racecam.telemetry.SignalKPosition;
import org.sailinguk.racecam.telemetry.MarineLineCapture;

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
  private Thread runner;
  @Override protected void onDestroy(){if(runner!=null)runner.interrupt();super.onDestroy();}
  public void onCreate(Bundle b){
    super.onCreate(b);
    TextView v=new TextView(this); v.setText("RaceCam isolated A71 acceptance test");setContentView(v);
    final String mode=getIntent().getStringExtra("mode");
    runner=new Thread(()->{
      String result;
      try {
        if("gps".equals(mode)){
          result=gpsProbe();
        }else if("marine".equals(mode)){
          result=marineProbe();
        }else if("camera".equals(mode)){
          result=HardwareCameraProbe.run(this);
        }else if("failover".equals(mode)){
          result=failoverProbe();
        }else if("generate".equals(mode)){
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
    });runner.start();
  }
  private String marineProbe()throws Exception{
    String selected=getIntent().getStringExtra("source"),host=getIntent().getStringExtra("host");
    int port=getIntent().getIntExtra("port",0);
    if(!getIntent().getBooleanExtra("isolated",false))throw new SecurityException("Explicit isolated marine probe required");
    MarineFix.Decoder decoder;
    if("nmea".equals(selected))decoder=new Nmea0183Position(getIntent().getStringExtra("talker"));
    else if("signalk".equals(selected))decoder=new SignalKPosition(getIntent().getStringExtra("context"),
         getIntent().getStringExtra("source-id"),getIntent().getStringExtra("accuracy-path"));
    else throw new IllegalArgumentException("Explicit marine source required");
    CountDownLatch stored=new CountDownLatch(1);
    AtomicReference<String> state=new AtomicReference<>("WAITING");
    // Separate local-only scope; never pass marine fixture data to the MQTT worker.
    try(EventOutbox box=new EventOutbox(this,"marine-test","marine-acq","d1")){
      PositionProducer producer=new PositionProducer(box,"marine-test","marine-acq","d1",decoder.source());
      long before=box.count();
      try(MarineLineCapture capture=new MarineLineCapture(host,port,decoder,fix->{producer.captureMarine(fix);stored.countDown();},state::set)){
        capture.start();
        if(!stored.await(45,TimeUnit.SECONDS))return "NO_QUALIFIED_FIX "+state.get();
      }
      if(box.count()<=before)throw new IllegalStateException("Marine event not stored");
      return "PASS selected marine GNSS source persisted locally; new count="+(box.count()-before)+"; no coordinates read or transmitted";
    }
  }
  private String gpsProbe()throws Exception{
    CountDownLatch stored=new CountDownLatch(1);
    AtomicReference<String> error=new AtomicReference<>();
    // Dedicated topic/assignment, intentionally never connected to a broker.
    try(EventOutbox box=new EventOutbox(this,"gps-test","gps-acq","d1")){
      PositionProducer producer=new PositionProducer(box,"gps-test","gps-acq","d1");
      try(GpsCapture capture=new GpsCapture(this,producer,new GpsCapture.Observer(){
        public void onStored(long row){stored.countDown();}
        public void onError(String reason){error.set(reason);}
      })){
        capture.start(1000);
        if(!stored.await(90,TimeUnit.SECONDS))return "NO_FIX real GPS fix not received; "+(error.get()==null?"no callback":error.get());
      }
      if(box.count()<1)throw new IllegalStateException("GPS fix was not stored");
      return "PASS real GPS provider fix persisted locally; count="+box.count()+"; no coordinates read or transmitted";
    }
  }
  private void enqueueFixture(EventOutbox box,long seq)throws Exception{
    JSONObject fix=new JSONObject().put("type","position").put("race_id","r1").put("device_id","d1").put("session_id","a71field").put("sequence",seq)
      .put("fix_ms",System.currentTimeMillis()).put("latitude",53.5).put("longitude",-3.1).put("accuracy_m",5);
    box.enqueue("a71field:"+seq,TOPIC,fix.toString().getBytes(StandardCharsets.UTF_8));
  }
  private void waitCommitted(EventOutbox box,BrokerWorker worker,BrokerWorker.State expected,long timeout)throws Exception{
    long end=SystemClock.elapsedRealtime()+timeout;
    while(SystemClock.elapsedRealtime()<end){
      if(worker.state()==BrokerWorker.State.SECURITY_ERROR)throw new SecurityException("Broker identity/authentication refused");
      if(worker.state()==expected&&box.count()==0)return;
      Thread.sleep(200);
    }
    throw new IOException("Expected "+expected+" durably committed; actual "+worker.state()+" queued="+box.count());
  }
  private String failoverProbe()throws Exception{
    String primary=getIntent().getStringExtra("primary"),secondary=getIntent().getStringExtra("secondary");
    if(primary==null||secondary==null||primary.equalsIgnoreCase(secondary))throw new IllegalArgumentException("Two isolated receiver FQDNs required");
    DeviceIdentity identity=new DeviceIdentity("a71-tls-v2");
    X509Certificate leaf=cert("device.pem"),ca=cert("ca.pem");
    String leafPem=new String(java.nio.file.Files.readAllBytes(new File(getFilesDir(),"device.pem").toPath()),StandardCharsets.US_ASCII);
    String caPem=new String(java.nio.file.Files.readAllBytes(new File(getFilesDir(),"ca.pem").toPath()),StandardCharsets.US_ASCII);
    JSONObject response=new JSONObject().put("certificate_pem",leafPem).put("chain_pem",new org.json.JSONArray().put(caPem))
      .put("device_id","yacht-1").put("serial_hex",leaf.getSerialNumber().toString(16)).put("not_after",leaf.getNotAfter().toInstant().toString());
    identity.installIssuedCertificate(response.toString(),"yacht-1",Collections.singleton(ca));
    X509Certificate[] chain=identity.validatedChain("yacht-1",Collections.singleton(ca));
    File gate=new File(getFilesDir(),"primary-offline");
    if(gate.exists()&&!gate.delete())throw new IOException("Stale failover gate");
    try(EventOutbox box=new EventOutbox(this,"bsc","r1","d1")){
      if(box.count()!=0)throw new IllegalStateException("Fresh test-only outbox required");
      enqueueFixture(box,1);
      BrokerWorker worker=BrokerWorker.forIsolatedAcceptance(box,primary,secondary,"a71-field",identity.signingKey(),chain,Collections.singleton(ca));
      Thread network=new Thread(worker,"racecam-field-broker");network.start();
      try{
        waitCommitted(box,worker,BrokerWorker.State.PRIMARY,30000);
        write("field-report.txt","PRIMARY committed; waiting for isolated primary shutdown");
        long end=SystemClock.elapsedRealtime()+60000;
        while(!gate.exists()&&SystemClock.elapsedRealtime()<end)Thread.sleep(200);
        if(!gate.exists())throw new IOException("Primary shutdown not confirmed by test controller");
        enqueueFixture(box,2);
        waitCommitted(box,worker,BrokerWorker.State.SECONDARY,45000);
        write("field-report.txt","PASS PRIMARY and SECONDARY durable receipts; queue=0");
        return "PASS physical two-receiver failover with synthetic GPS events; both committed; queue=0";
      }finally{worker.close();network.interrupt();network.join(5000);}
    }
  }
}