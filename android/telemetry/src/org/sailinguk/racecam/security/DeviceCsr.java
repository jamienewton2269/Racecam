package org.sailinguk.racecam.security;

import java.security.Signature;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.pkcs.CertificationRequest;
import org.bouncycastle.asn1.pkcs.CertificationRequestInfo;
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers;
import org.bouncycastle.asn1.DERBitString;
import org.bouncycastle.asn1.DERSet;

/** PKCS#10 proof of possession; the server assigns the authorized identity. */
public final class DeviceCsr {
    private DeviceCsr() {}
    public static byte[] generate(DeviceIdentity identity) throws Exception {
        SubjectPublicKeyInfo publicKey = SubjectPublicKeyInfo.getInstance(identity.ensure().getEncoded());
        CertificationRequestInfo info = new CertificationRequestInfo(
            new X500Name("CN=RaceCam enrollment"), publicKey, new DERSet());
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(identity.signingKey());
        signer.update(info.getEncoded("DER"));
        return new CertificationRequest(info,
            new AlgorithmIdentifier(X9ObjectIdentifiers.ecdsa_with_SHA256),
            new DERBitString(signer.sign())).getEncoded("DER");
    }
}
