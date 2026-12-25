package org.sailinguk.racecam.acceptance20261224;
import android.app.Activity;
import android.os.*;
import android.widget.TextView;
import android.view.WindowManager;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.*;
import org.sailinguk.racecam.security.DeviceIdentity;
import org.sailinguk.racecam.video.*;

/** Disposable USB/ADB field acceptance only. Explicit isolated LAN receiver and
 * visibly foreground activity. No recordings or GPS payloads are generated. */
public final class VideoAcceptanceActivity extends Activity {
    private final AtomicBoolean stop=new AtomicBoolean();
    private Thread runner;
    private volatile VideoFailoverWorker failover;
    private final AtomicBoolean sawPrimary=new AtomicBoolean(),sawSecondary=new AtomicBoolean();
    private final Runnable observe=new Runnable(){public void run(){VideoFailoverWorker w=failover;
        if(w==null||stop.get())return;
        if(w.state()==VideoFailoverWorker.State.CONNECTED_PRIMARY)sawPrimary.set(true);
        if(w.state()==VideoFailoverWorker.State.CONNECTED_SECONDARY)sawSecondary.set(true);
        ui.postDelayed(this,100);
    }};
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable limit=()->stop.set(true);
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        TextView label=new TextView(this);label.setText("Isolated RaceCam rear camera video test");setContentView(label);
        final String host=getIntent().getStringExtra("host");
        final String secondary=getIntent().getStringExtra("secondary");
        if(!getIntent().getBooleanExtra("isolated",false)||host==null||
           !host.matches("(?i)[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.home\\.arpa")||
           (secondary!=null&&(!secondary.matches("(?i)[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.home\\.arpa")||secondary.equalsIgnoreCase(host)))){
            label.setText("Refused: explicit isolated receiver required");return;
        }
        runner=new Thread(()->{
            String result;
            try {
                DeviceIdentity id=new DeviceIdentity("a71-tls-v2");
                X509Certificate leaf=cert("device.pem"),root=cert("ca.pem");
                String pem=read("device.pem"),rootPem=read("ca.pem");
                JSONObject response=new JSONObject().put("certificate_pem",pem)
                    .put("chain_pem",new JSONArray().put(rootPem)).put("device_id","yacht-1")
                    .put("serial_hex",leaf.getSerialNumber().toString(16)).put("not_after",leaf.getNotAfter().toInstant().toString());
                id.installIssuedCertificate(response.toString(),"yacht-1",Collections.singleton(root));
                X509Certificate[] chain=id.validatedChain("yacht-1",Collections.singleton(root));
                if(secondary!=null){
                    failover=CameraSrtFailover.create(this,
                        new VideoFailoverWorker.Receiver(host,28443,28890,"a71-acceptance"),
                        new VideoFailoverWorker.Receiver(secondary,28443,28890,"a71-acceptance"),
                        id.signingKey(),chain,Collections.singleton(root),120,stop);
                    ui.post(observe);ui.postDelayed(limit,35000);
                    failover.run();
                    if(!sawPrimary.get()||!sawSecondary.get()||failover.state()!=VideoFailoverWorker.State.STOPPED)
                        throw new IOException("Physical failover not observed");
                    result="PASS connected primary and secondary with same assigned camera (independent receiver decode required)";
                }else try(NativeSrtPublisher sender=VideoGrantClient.open(host,28443,28890,"a71-acceptance",id.signingKey(),chain,Collections.singleton(root),120)){
                    if(stop.get())throw new InterruptedException();
                    ui.postDelayed(limit,10000);
                    int n=CameraSrtSession.run(this,sender,stop);
                    if(n<30)throw new IOException("Insufficient transmitted video frames");
                    result="PASS physical camera encoded and transmitted "+n+" frames (receiver decode independently required)";
                }
            }catch(Exception|LinkageError e){result="FAIL "+e.getClass().getSimpleName();}
            finally{ui.removeCallbacks(limit);ui.removeCallbacks(observe);}
            try(FileOutputStream out=openFileOutput("video-result.txt",MODE_PRIVATE)){out.write(result.getBytes(StandardCharsets.UTF_8));}catch(IOException ignored){}
            final String show=result;runOnUiThread(()->label.setText(show));
        },"racecam-isolated-video");
        runner.start();
    }
    private String read(String name)throws IOException{
        byte[] bytes=java.nio.file.Files.readAllBytes(new File(getFilesDir(),name).toPath());
        return new String(bytes,StandardCharsets.US_ASCII);
    }
    private X509Certificate cert(String name)throws Exception{
        try(InputStream input=openFileInput(name)){return (X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(input);}
    }
    @Override protected void onStop(){stop.set(true);if(runner!=null)runner.interrupt();super.onStop();}
    @Override protected void onDestroy(){stop.set(true);ui.removeCallbacks(limit);ui.removeCallbacks(observe);if(runner!=null)runner.interrupt();super.onDestroy();}
}
