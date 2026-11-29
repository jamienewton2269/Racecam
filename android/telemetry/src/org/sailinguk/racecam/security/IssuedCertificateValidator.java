package org.sailinguk.racecam.security;

import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Fail-closed checks of JCM-issued X.509 client identity before storage.
 *
 * JCM/RDM own authorization, certificate issuance, trusted CA bootstrap and
 * revocation. This class cannot enroll, issue or authorize a device.
 */
public final class IssuedCertificateValidator {
    private IssuedCertificateValidator() {}
    /**
     * Validate the leaf public key, chain, EKU, expiry and club trust anchor.
     * The anchors MUST come from independent trusted provisioning, NOT from
     * the presented certificate chain or an untrusted QR invitation.
     */
    public static void validate(
        PublicKey expectedKey,
        X509Certificate[] orderedChain,
        Set<X509Certificate> trustedClubAnchors,
        Instant now) throws Exception {
        if (expectedKey == null || orderedChain == null || orderedChain.length < 2
                || orderedChain.length > 8 || trustedClubAnchors == null
                || trustedClubAnchors.isEmpty() || now == null)
            throw new SecurityException("Incomplete trusted certificate chain");
        X509Certificate leaf = orderedChain[0];
        if (!Arrays.equals(leaf.getPublicKey().getEncoded(), expectedKey.getEncoded()))
            throw new SecurityException("Certificate key does not match device Keystore");
        if (leaf.getBasicConstraints() != -1)
            throw new SecurityException("Client leaf is a CA");
        boolean[] usage = leaf.getKeyUsage();
        if (usage == null || usage.length == 0 || !usage[0])
            throw new SecurityException("Certificate missing digitalSignature usage");
        java.util.List<String> eku = leaf.getExtendedKeyUsage();
        if (eku == null || !eku.contains("1.3.6.1.5.5.7.3.2"))
            throw new SecurityException("Missing TLS clientAuth EKU");
        java.util.Date checkedAt = java.util.Date.from(now);
        Set<X509Certificate> anchors = new HashSet<>(trustedClubAnchors);
        for (int i = 0; i < orderedChain.length; i++) {
            X509Certificate certificate = orderedChain[i];
            certificate.checkValidity(checkedAt);
            if (i > 0 && certificate.getBasicConstraints() < 0)
                throw new SecurityException("Non-CA certificate in issuing chain");
            if (i + 1 < orderedChain.length)
                certificate.verify(orderedChain[i + 1].getPublicKey());
        }
        X509Certificate last = orderedChain[orderedChain.length - 1];
        boolean anchored = false;
        for (X509Certificate anchor : anchors) {
            if (anchor.equals(last)) { anchored = true; break; }
            try {
                last.verify(anchor.getPublicKey());
                if (last.getIssuerX500Principal().equals(anchor.getSubjectX500Principal())) {
                    anchor.checkValidity(checkedAt);
                    anchored = true; break;
                }
            } catch (Exception ignored) {}
        }
        if (!anchored) throw new SecurityException("Certificate chain not anchored to trusted club CA");
        // Server-side JCM and RDM MUST independently enforce subject/SAN identity,
        // club policy, issuance ledger and revocation. Those bindings are not
        // established merely by a valid X.509 signature.
    }
}
