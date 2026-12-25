package org.sailinguk.racecam.security;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.security.keystore.KeyInfo;
import java.security.KeyStore;
import java.security.KeyPairGenerator;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;

/** Local device identity only. Enrollment and authorization are separate. */
public final class DeviceIdentity {
    private final String alias;
    public DeviceIdentity(String alias) {
        if (alias == null || !alias.matches("[A-Za-z0-9._-]{1,128}"))
            throw new IllegalArgumentException("Invalid identity alias");
        this.alias = "racecam.identity." + alias;
    }
    private KeyStore store() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return ks;
    }
    /** Reuse the existing identity across retries and process restarts. */
    public synchronized PublicKey ensure() throws Exception {
        KeyStore ks = store();
        if (!ks.containsAlias(alias)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                // Android Conscrypt signs pre-hashed TLS handshake data with NONEwithECDSA.
                // SHA-256 remains required for CSR and application proof-of-possession.
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_NONE)
                .setUserAuthenticationRequired(false)
                .build());
            generator.generateKeyPair();
        }
        requireTlsSigning(signingKey());
        return store().getCertificate(alias).getPublicKey();
    }
    /**
     * Existing SHA-256-only keys cannot change their hardware authorization.
     * Never delete or replace them implicitly: operator-managed re-enrolment
     * must use a new identity alias and revoke the prior certificate.
     */
    private static void requireTlsSigning(PrivateKey key) throws Exception {
        KeyInfo info = KeyFactory.getInstance("EC", "AndroidKeyStore").getKeySpec(key, KeyInfo.class);
        java.util.List<String> digests = java.util.Arrays.asList(info.getDigests());
        if (!digests.contains(KeyProperties.DIGEST_SHA256) || !digests.contains(KeyProperties.DIGEST_NONE))
            throw new SecurityException("Existing device key cannot sign TLS; explicit re-enrolment with a new identity is required");
    }
    /** Read an existing identity without generating a replacement during validation. */
    public synchronized PublicKey existingPublicKey() throws Exception {
        signingKey();
        java.security.cert.Certificate cert=store().getCertificate(alias);
        if(cert==null) throw new SecurityException("Missing identity certificate");
        return cert.getPublicKey();
    }
    /** Returns a Keystore handle, not encoded private key material. */
    public PrivateKey signingKey() throws Exception {
        PrivateKey key = (PrivateKey) store().getKey(alias, null);
        if (key == null || key.getEncoded() != null || !"EC".equals(key.getAlgorithm()))
            throw new SecurityException("Missing or invalid Keystore identity");
        return key;
    }
    /** Install only a response validated against independently trusted club context.
     * Does not clear the durable pending request; commissioning owns that step.
     */
    public synchronized void installIssuedCertificate(String response, String expectedDevice,
            java.util.Set<java.security.cert.X509Certificate> anchors) throws Exception {
        PrivateKey key=signingKey(); // fail if original identity is missing
        requireTlsSigning(key);
        boolean hardwareBefore=isHardwareBacked();
        java.security.cert.X509Certificate[] chain=JcmCertificateResponse.validate(
            response,this,expectedDevice,anchors,java.time.Instant.now());
        KeyStore ks=store();
        ks.setKeyEntry(alias,key,null,chain);
        java.security.cert.Certificate[] installed=store().getCertificateChain(alias);
        if(installed==null || installed.length!=chain.length)
            throw new SecurityException("Installed chain unavailable");
        for(int i=0;i<chain.length;i++)
            if(!java.util.Arrays.equals(installed[i].getEncoded(),chain[i].getEncoded()))
                throw new SecurityException("Installed chain mismatch");
        if(hardwareBefore && !isHardwareBacked())
            throw new SecurityException("Hardware key protection changed");
        byte[] challenge=new byte[32];
        new java.security.SecureRandom().nextBytes(challenge);
        java.security.Signature proof=java.security.Signature.getInstance("SHA256withECDSA");
        proof.initSign(signingKey());proof.update(challenge);
        byte[] signature=proof.sign();
        proof.initVerify(chain[0].getPublicKey());proof.update(challenge);
        if(!proof.verify(signature)) throw new SecurityException("Installed identity proof failed");
    }
    /** Revalidate installed identity at each engine startup; never generate a key here. */
    public synchronized java.security.cert.X509Certificate[] validatedChain(String expectedDevice,
            java.util.Set<java.security.cert.X509Certificate> anchors) throws Exception {
        if(expectedDevice==null || !expectedDevice.matches("[A-Za-z0-9_-]{1,128}"))
            throw new SecurityException("Invalid assigned device");
        PrivateKey key=signingKey();
        requireTlsSigning(key);
        java.security.cert.Certificate[] stored=store().getCertificateChain(alias);
        if(stored==null || stored.length<2 || stored.length>8)
            throw new SecurityException("Missing issued certificate chain");
        java.security.cert.X509Certificate[] chain=new java.security.cert.X509Certificate[stored.length];
        for(int i=0;i<stored.length;i++)chain[i]=(java.security.cert.X509Certificate)stored[i];
        java.time.Instant now=java.time.Instant.now();
        IssuedCertificateValidator.validate(existingPublicKey(),chain,anchors,now);
        java.security.cert.X509Certificate leaf=chain[0];
        javax.security.auth.x500.X500Principal expected=new javax.security.auth.x500.X500Principal("CN="+expectedDevice);
        boolean[] usage=leaf.getKeyUsage();
        if(!expected.equals(leaf.getSubjectX500Principal()) || leaf.getExtensionValue("2.5.29.17")!=null
            || !java.util.Collections.singletonList("1.3.6.1.5.5.7.3.2").equals(leaf.getExtendedKeyUsage())
            || (usage.length>5 && usage[5]) || (usage.length>6 && usage[6])
            || !now.isBefore(leaf.getNotAfter().toInstant())
            || java.time.Duration.between(leaf.getNotBefore().toInstant(),leaf.getNotAfter().toInstant()).compareTo(java.time.Duration.ofDays(30))>0
            || leaf.getNotAfter().after(chain[1].getNotAfter()))
            throw new SecurityException("Installed certificate violates device policy");
        byte[] challenge=new byte[32];new java.security.SecureRandom().nextBytes(challenge);
        java.security.Signature proof=java.security.Signature.getInstance("SHA256withECDSA");
        proof.initSign(key);proof.update(challenge);byte[] signature=proof.sign();
        proof.initVerify(leaf.getPublicKey());proof.update(challenge);
        if(!proof.verify(signature))throw new SecurityException("Installed key proof failed");
        return chain;
    }
    public boolean isHardwareBacked() throws Exception {
        KeyFactory factory = KeyFactory.getInstance("EC", "AndroidKeyStore");
        return factory.getKeySpec(signingKey(), KeyInfo.class).isInsideSecureHardware();
    }
}
