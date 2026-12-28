package org.sailinguk.racecam.security;

import java.security.MessageDigest;
import java.util.Base64;

/** Public pairing fingerprint and stable CSR encoding for JCM enrolment.
 * Persist the exact CSR and request ID together before submitting; do not
 * regenerate an ECDSA CSR on retry. No private key is exported.
 */
public final class JcmPairing {
    private JcmPairing() {}
    public static String fingerprint(DeviceIdentity identity) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(identity.ensure().getEncoded());
        StringBuilder out = new StringBuilder(64);
        for (byte b : digest) {
            int n = b & 255;
            out.append(Character.forDigit(n >>> 4, 16)).append(Character.forDigit(n & 15, 16));
        }
        return out.toString();
    }
    public static String csrPem(byte[] der) {
        if (der == null || der.length == 0 || der.length > 32768)
            throw new IllegalArgumentException("Invalid CSR");
        return "-----BEGIN CERTIFICATE REQUEST-----\n"
            + Base64.getMimeEncoder(64, new byte[]{10}).encodeToString(der)
            + "\n-----END CERTIFICATE REQUEST-----\n";
    }
}
