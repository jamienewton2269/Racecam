package org.sailinguk.racecam.security;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.security.KeyStore;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Single provisioning per app. All callers must use the same process.
 * Never discard pending state automatically on network or decryption failure.
 */
public final class ProvisioningStore {
    private static final String ALIAS="racecam.provisioning.storage.v1";
    private static final byte[] AAD="racecam.provisioning.record.v1".getBytes(StandardCharsets.UTF_8);
    private static final int MAX=262144;
    private final AtomicFile file;
    public ProvisioningStore(Context context) {
        file=new AtomicFile(new File(context.getNoBackupFilesDir(),"provisioning-record.v1"));
    }
    private boolean hasArtifacts() {
        File base=file.getBaseFile();
        return base.exists() || new File(base.getPath()+".bak").exists()
            || new File(base.getPath()+".new").exists();
    }
    private SecretKey key(boolean create) throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            if (!create) throw new SecurityException("Provisioning key unavailable");
            KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build());
            gen.generateKey();
        }
        return (SecretKey)ks.getKey(ALIAS,null);
    }
    public interface RecordVerifier { void verify(String signedRecord) throws Exception; }
    public String loadVerified(RecordVerifier verifier) throws Exception {
        if(verifier==null)throw new SecurityException("Independent verifier required");
        String record=load();if(record!=null)verifier.verify(record);return record;
    }
    private String load() throws Exception {
        synchronized(ProvisioningStore.class) {
            byte[] data;
            try (java.io.FileInputStream in=file.openRead();
                 java.io.ByteArrayOutputStream buffer=new java.io.ByteArrayOutputStream()) {
                byte[] chunk=new byte[4096]; int n;
                while((n=in.read(chunk))!=-1) {
                    if(buffer.size()+n>MAX+29)
                        throw new SecurityException("Provisioning file too large");
                    buffer.write(chunk,0,n);
                }
                data=buffer.toByteArray();
            }
            catch(java.io.FileNotFoundException e) {
                if (hasArtifacts()) throw e;
                return null;
            }
            if(data.length<29 || data.length>MAX+29 || data[0]!=1)
                throw new SecurityException("Invalid provisioning storage");
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,Arrays.copyOfRange(data,1,13)));
            c.updateAAD(AAD);
            return new String(c.doFinal(data,13,data.length-13),StandardCharsets.UTF_8);
        }
    }
    /** Persist an independently verified signed record; never overwrite a different record. */
    public void save(String request, RecordVerifier verifier) throws Exception {
        synchronized(ProvisioningStore.class) {
            if(request==null || request.isEmpty()) throw new IllegalArgumentException("Missing request");
            if(verifier==null)throw new SecurityException("Independent verifier required");
            verifier.verify(request);
            byte[] plain=request.getBytes(StandardCharsets.UTF_8);
            if(plain.length>MAX) throw new IllegalArgumentException("Request too large");
            String previous=load();
            if(previous!=null) {
                if(!previous.equals(request)) throw new SecurityException("Provisioning already exists");
                return;
            }
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE,key(true)); c.updateAAD(AAD);
            byte[] iv=c.getIV();
            if(iv.length!=12) throw new SecurityException("Unexpected IV length");
            byte[] encrypted=c.doFinal(plain);
            FileOutputStream out=file.startWrite();
            try {out.write(1);out.write(iv);out.write(encrypted);file.finishWrite(out);}
            catch(Exception e){file.failWrite(out);throw e;}
            if(!request.equals(load())) throw new java.io.IOException("Provisioning record readback failed");
        }
    }
    /** Call only after explicit authorized decommissioning. */
    public void clear(String expected) throws Exception {
        synchronized(ProvisioningStore.class) {
            if(expected==null || !expected.equals(load())) throw new SecurityException("Provisioning record mismatch");
            file.delete();
            if(hasArtifacts()) throw new java.io.IOException("Provisioning record not removed");
        }
    }
}
