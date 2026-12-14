package org.sailinguk.racecam.security;

import java.security.PublicKey;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Arrays;
import java.security.cert.CertPath;
import java.security.cert.CertificateFactory;
import java.security.cert.PKIXParameters;
import java.security.cert.CertPathValidator;
import java.security.cert.TrustAnchor;
import java.util.ArrayList;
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
        // PKIX validates the full path, including CA constraints, key usage,
        // path-length constraints, critical extensions and trust anchoring.
        // Revocation is checked separately against JCM's authoritative state;
        // this local validation must never be described as revocation enforcement.
        Set<TrustAnchor> anchors = new HashSet<>();
        for (X509Certificate anchor : trustedClubAnchors) {
            anchor.checkValidity(checkedAt);
            if (anchor.getBasicConstraints() < 0)
                throw new SecurityException("Untrusted non-CA root");
            anchors.add(new TrustAnchor(anchor, null));
        }
        ArrayList<X509Certificate> pathCertificates = new ArrayList<>(Arrays.asList(orderedChain));
        if (trustedClubAnchors.contains(pathCertificates.get(pathCertificates.size() - 1)))
            pathCertificates.remove(pathCertificates.size() - 1);
        CertPath path = CertificateFactory.getInstance("X.509")
            .generateCertPath(pathCertificates);
        PKIXParameters parameters = new PKIXParameters(anchors);
        parameters.setDate(checkedAt);
        parameters.setRevocationEnabled(false);
        CertPathValidator.getInstance("PKIX").validate(path, parameters);
        // Server-side JCM and RDM MUST independently enforce subject/SAN identity,
        // club policy, issuance ledger and revocation. Those bindings are not
        // established merely by a valid X.509 signature.
    }
}
