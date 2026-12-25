package org.sailinguk.racecam.video;

import android.content.Context;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Invoke on a dedicated worker thread only after explicit foreground camera consent.
 * Caller controls foreground lifecycle and stops the worker on camera/session expiry.
 */
public final class CameraSrtFailover {
    private CameraSrtFailover(){}
    public static VideoFailoverWorker create(Context context,VideoFailoverWorker.Receiver primary,
            VideoFailoverWorker.Receiver secondary,PrivateKey key,X509Certificate[] chain,
            Set<X509Certificate> roots,int latencyMs,AtomicBoolean stop){
        if(context==null||key==null||chain==null||roots==null||roots.isEmpty()||stop==null)
            throw new IllegalArgumentException("Explicit identity and lifecycle required");
        final X509Certificate[] identity=chain.clone();
        final Set<X509Certificate> trust=Collections.unmodifiableSet(new HashSet<>(roots));
        return new VideoFailoverWorker(primary,secondary,receiver->{
            NativeSrtPublisher publisher=VideoGrantClient.open(receiver.host,receiver.httpsPort,receiver.srtPort,
                    receiver.path,key,identity,trust,latencyMs);
            return new VideoFailoverWorker.Session(){
                public void run(AtomicBoolean stopped)throws Exception{
                    CameraSrtSession.run(context,publisher,stopped);
                }
                public void close(){publisher.close();}
            };
        },stop);
    }
}
