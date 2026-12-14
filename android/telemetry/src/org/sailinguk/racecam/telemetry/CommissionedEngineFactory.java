package org.sailinguk.racecam.telemetry;

import android.content.Context;
import org.json.JSONObject;
import java.time.Instant;
import java.security.cert.X509Certificate;
import java.util.Set;
import java.util.HashSet;
import org.sailinguk.racecam.security.DeviceIdentity;
import org.sailinguk.racecam.security.InvitationVerifier;

/** Internal commissioning boundary. All trust and broker parameters must come
 * from independently authenticated provisioning, never the race QR itself.
 * Race configuration signatures do not confer device or race authorization.
 */
public final class CommissionedEngineFactory {
    private CommissionedEngineFactory(){}
    public static TelemetryEngine create(Context context,String signedRace,
            String club,String authorizedRace,String authorizedYacht,String device,
            InvitationVerifier.TrustedIssuerKeys issuerKeys,
            String primary,String secondary,Set<X509Certificate> clientRoots,
            Set<X509Certificate> brokerRoots,GpsCapture.Observer observer)throws Exception{
        for(String id:new String[]{club,authorizedRace,authorizedYacht,device})
            if(id==null || !id.matches("[A-Za-z0-9_-]{1,128}"))
                throw new SecurityException("Invalid provisioned identity");
        if(clientRoots==null || clientRoots.isEmpty() || brokerRoots==null || brokerRoots.isEmpty())
            throw new SecurityException("Independent trust required");
        JSONObject race=InvitationVerifier.verifyForClub(signedRace,club,issuerKeys,Instant.now());
        if(!authorizedRace.equals(race.getString("race_id")) ||
            !authorizedYacht.equals(race.getString("yacht_id")))
            throw new SecurityException("Race assignment mismatch");
        DeviceIdentity identity=new DeviceIdentity(device);
        X509Certificate[] chain=identity.validatedChain(device,new HashSet<>(clientRoots));
        return new TelemetryEngine(context,club,authorizedRace,device,primary,secondary,
            identity.signingKey(),chain,new HashSet<>(brokerRoots),observer);
    }
}
