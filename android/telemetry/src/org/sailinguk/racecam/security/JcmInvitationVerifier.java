package org.sailinguk.racecam.security;

import android.util.JsonReader;
import android.util.JsonToken;
import java.io.StringReader;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;

/** Separate JCM certificate-enrolment invitation, never race configuration. */
public final class JcmInvitationVerifier {
    private JcmInvitationVerifier() {}
    public interface TrustedKeys { byte[] lookup(String club, String issuer); }
    public static final class Verified {
        private final String raw;
        private Verified(String raw) { this.raw = raw; }
        String raw() { return raw; }
    }
    private static JSONObject read(JsonReader r, boolean envelope) throws Exception {
        JSONObject obj = new JSONObject();
        r.beginObject();
        while (r.hasNext()) {
            String name = r.nextName();
            if (obj.has(name)) throw new SecurityException("Duplicate field");
            if (envelope && name.equals("payload")) obj.put(name, read(r, false));
            else if (!envelope && name.equals("schema_version")) {
                if (r.peek() != JsonToken.NUMBER || !"1".equals(r.nextString()))
                    throw new SecurityException("Invalid schema");
                obj.put(name, 1);
            } else {
                if (r.peek() != JsonToken.STRING) throw new SecurityException("Invalid field type");
                obj.put(name, r.nextString());
            }
        }
        r.endObject();
        return obj;
    }
    public static Verified verify(String raw, TrustedKeys keys, String club,
            String device, String audience, Instant now) throws Exception {
        if (raw == null || raw.length() > 65536 || keys == null || now == null
                || club == null || device == null || audience == null)
            throw new SecurityException("Missing trusted context");
        JSONObject e;
        try (JsonReader r = new JsonReader(new StringReader(raw))) {
            r.setLenient(false);
            e = read(r, true);
            if (r.peek() != JsonToken.END_DOCUMENT) throw new SecurityException("Trailing input");
        }
        if (e.length()!=3 || !"Ed25519".equals(e.getString("algorithm")))
            throw new SecurityException("Invalid envelope");
        JSONObject p=e.getJSONObject("payload");
        String[] fields={"purpose","audience","club_id","issuer_key_id","invitation_id","device_id","issued_utc","expires_utc"};
        if (p.length()!=9 || p.getInt("schema_version")!=1)
            throw new SecurityException("Invalid schema");
        for (String field:fields) {
            String v=p.getString(field);
            if (v.trim().isEmpty() || v.length()>256) throw new SecurityException("Invalid field");
        }
        if (!"certificate-enrolment".equals(p.getString("purpose"))
                || !club.equals(p.getString("club_id")) || !device.equals(p.getString("device_id"))
                || !audience.equals(p.getString("audience"))) throw new SecurityException("Wrong assignment");
        byte[] key=keys.lookup(club,p.getString("issuer_key_id"));
        if (key==null || key.length!=32) throw new SecurityException("Untrusted issuer");
        byte[] msg=InvitationVerifier.canonical(p).getBytes(StandardCharsets.UTF_8);
        Ed25519Signer signer=new Ed25519Signer();
        signer.init(false,new Ed25519PublicKeyParameters(key,0));
        signer.update(msg,0,msg.length);
        if (!signer.verifySignature(InvitationVerifier.signatureBytes(e.getString("signature"))))
            throw new SecurityException("Invalid signature");
        Instant issued=OffsetDateTime.parse(p.getString("issued_utc")).toInstant();
        Instant expiry=OffsetDateTime.parse(p.getString("expires_utc")).toInstant();
        if (issued.isAfter(now) || !now.isBefore(expiry)
                || Duration.between(issued,expiry).compareTo(Duration.ofMinutes(30))>0)
            throw new SecurityException("Invalid validity window");
        return new Verified(raw);
    }
}
