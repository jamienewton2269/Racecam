package org.sailinguk.racecam.security;

import org.json.JSONObject;
import java.util.UUID;

/** Exact JCM v1 request body. Only construct after trusted invitation verification.
 * Caller must securely persist the complete request before transmission and
 * reuse it unchanged for retries. This class performs no network operations.
 */
public final class JcmEnrolmentRequest {
    private JcmEnrolmentRequest() {}
    public static String create(String verifiedInvitation, byte[] csrDer) throws Exception {
        if (verifiedInvitation == null || verifiedInvitation.trim().isEmpty()
                || verifiedInvitation.length() > 65536)
            throw new IllegalArgumentException("Invalid invitation");
        JSONObject envelope = new JSONObject(verifiedInvitation);
        JSONObject payload = envelope.getJSONObject("payload");
        if (!"Ed25519".equals(envelope.getString("algorithm"))
                || !"certificate-enrolment".equals(payload.getString("purpose"))
                || payload.getInt("schema_version") != 1)
            throw new SecurityException("Not a JCM enrolment invitation");
        return new JSONObject().put("invitation", verifiedInvitation)
            .put("csr_pem", JcmPairing.csrPem(csrDer))
            .put("request_id", UUID.randomUUID().toString()).toString();
    }
}
