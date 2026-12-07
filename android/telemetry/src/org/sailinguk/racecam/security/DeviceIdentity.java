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
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build());
            generator.generateKeyPair();
        }
        return store().getCertificate(alias).getPublicKey();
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
    public boolean isHardwareBacked() throws Exception {
        KeyFactory factory = KeyFactory.getInstance("EC", "AndroidKeyStore");
        return factory.getKeySpec(signingKey(), KeyInfo.class).isInsideSecureHardware();
    }
}
