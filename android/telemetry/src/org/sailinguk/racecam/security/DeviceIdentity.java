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
    /** Returns a Keystore handle, not encoded private key material. */
    public PrivateKey signingKey() throws Exception {
        PrivateKey key = (PrivateKey) store().getKey(alias, null);
        if (key == null || key.getEncoded() != null || !"EC".equals(key.getAlgorithm()))
            throw new SecurityException("Missing or invalid Keystore identity");
        return key;
    }
    public boolean isHardwareBacked() throws Exception {
        KeyFactory factory = KeyFactory.getInstance("EC", "AndroidKeyStore");
        return factory.getKeySpec(signingKey(), KeyInfo.class).isInsideSecureHardware();
    }
}
