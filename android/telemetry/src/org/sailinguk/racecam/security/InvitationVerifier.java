package org.sailinguk.racecam.security;

import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;

/**
 * Verifies RaceDay Manager configuration-only invitations (schema v1).
 * Mirrors raceday/invitations.py on RaceDay-Manager main.
 * This verifier does NOT authorise device enrollment or MQTT access.
 */
public final class InvitationVerifier {
    private InvitationVerifier() {}
    private static final String[] FIELDS = {
        "club_id", "course_revision", "event_id", "expires_utc",
        "invitation_id", "issued_utc", "issuer_key_id", "purpose",
        "race_id", "schema_version", "start_utc", "yacht_id"
    };
    public interface TrustedIssuerKeys {
        /** Trusted 32-byte raw Ed25519 key installed independently of the QR invitation. */
        byte[] lookup(String issuerKeyId);
    }

    public static JSONObject verify(String json, TrustedIssuerKeys trusted, Instant now) throws Exception {
        if (trusted == null || now == null) throw new SecurityException("Trusted keys and clock required");
        JSONObject envelope = strictEnvelope(json);
        if (envelope.length() != 3 || !envelope.has("payload")
                || !envelope.has("signature") || !"Ed25519".equals(envelope.optString("algorithm")))
            throw new SecurityException("Unsupported invitation envelope");
        JSONObject payload = envelope.getJSONObject("payload");
        String keyId = payload.getString("issuer_key_id");
        byte[] rawKey = trusted.lookup(keyId);
        if (rawKey == null || rawKey.length != 32) throw new SecurityException("Untrusted issuer");
        byte[] signature = signatureBytes(envelope.getString("signature"));
        byte[] message = canonical(payload).getBytes(StandardCharsets.UTF_8);
        // Android 13 omits the standard Ed25519 KeyFactory; use the audited BC lightweight verifier.
        Ed25519Signer verifier = new Ed25519Signer();
        verifier.init(false, new Ed25519PublicKeyParameters(rawKey, 0));
        verifier.update(message, 0, message.length);
        if (!verifier.verifySignature(signature)) throw new SecurityException("Invalid invitation signature");
        if (payload.length() != FIELDS.length) throw new SecurityException("Unsupported invitation fields");
        for (String field : FIELDS)
            if (!payload.has(field) || payload.isNull(field)) throw new SecurityException("Missing " + field);
        if (payload.getInt("schema_version") != 1 ||
                !"race-configuration-only".equals(payload.getString("purpose")))
            throw new SecurityException("Unsupported invitation purpose");
        for (String field : new String[]{"club_id", "event_id", "race_id", "yacht_id", "issuer_key_id"}) {
            String value = payload.getString(field);
            if (value.trim().isEmpty() || value.length() > 128)
                throw new SecurityException("Invalid " + field);
        }
        if (payload.getString("invitation_id").isEmpty())
            throw new SecurityException("Missing invitation ID");
        Instant issued = OffsetDateTime.parse(payload.getString("issued_utc")).toInstant();
        Instant expiry = OffsetDateTime.parse(payload.getString("expires_utc")).toInstant();
        OffsetDateTime.parse(payload.getString("start_utc"));
        if (!now.isBefore(expiry) || issued.isAfter(now.plus(Duration.ofMinutes(5))))
            throw new SecurityException("Expired or not-yet-valid invitation");
        return payload;
    }

    private static JSONObject strictEnvelope(String json) throws Exception {
        if(json==null || json.length()>65536)throw new SecurityException("Invalid invitation size");
        android.util.JsonReader reader=new android.util.JsonReader(new java.io.StringReader(json));
        reader.setLenient(false);
        JSONObject envelope=new JSONObject();
        try{
            reader.beginObject();
            while(reader.hasNext()){
                String name=reader.nextName();
                if(envelope.has(name))throw new SecurityException("Duplicate envelope field");
                if("payload".equals(name)){
                    JSONObject payload=new JSONObject();
                    reader.beginObject();
                    while(reader.hasNext()){
                        String field=reader.nextName();
                        if(payload.has(field) || !java.util.Arrays.asList(FIELDS).contains(field))
                            throw new SecurityException("Unexpected payload field");
                        if("schema_version".equals(field)){
                            if(reader.peek()!=android.util.JsonToken.NUMBER || !"1".equals(reader.nextString()))
                                throw new SecurityException("Invalid schema version");
                            payload.put(field,1);
                        }else{
                            if(reader.peek()!=android.util.JsonToken.STRING)
                                throw new SecurityException("Expected invitation string");
                            payload.put(field,reader.nextString());
                        }
                    }
                    reader.endObject();envelope.put(name,payload);
                }else if("algorithm".equals(name)||"signature".equals(name)){
                    if(reader.peek()!=android.util.JsonToken.STRING)throw new SecurityException("Expected envelope string");
                    envelope.put(name,reader.nextString());
                }else throw new SecurityException("Unexpected envelope field");
            }
            reader.endObject();
            if(reader.peek()!=android.util.JsonToken.END_DOCUMENT)throw new SecurityException("Trailing invitation data");
            return envelope;
        }finally{reader.close();}
    }

    /** Verify using independently selected club context and its trusted issuer keys. */
    public static JSONObject verifyForClub(String json, String expectedClub, TrustedIssuerKeys clubKeys, Instant now) throws Exception {
        if(expectedClub==null || expectedClub.trim().isEmpty())throw new SecurityException("Missing trusted club");
        JSONObject payload=verify(json,clubKeys,now);
        if(!expectedClub.equals(payload.getString("club_id")))throw new SecurityException("Club mismatch");
        return payload;
    }

    static byte[] signatureBytes(String input) {
        if (!input.matches("[A-Za-z0-9_-]{86}"))
            throw new SecurityException("Invalid unpadded URL-safe signature");
        byte[] bytes = Base64.getUrlDecoder().decode(input + "==");
        if (bytes.length != 64 ||
                !Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(input))
            throw new SecurityException("Invalid signature encoding");
        return bytes;
    }

    /** Python json.dumps(sort_keys=True,separators=(',', ':'),ensure_ascii=False), v1 scalar types. */
    static String canonical(JSONObject payload) throws Exception {
        TreeMap<String,Object> sorted = new TreeMap<>();
        Iterator<String> it = payload.keys();
        while (it.hasNext()) {
            String key = it.next();
            sorted.put(key, payload.get(key));
        }
        StringBuilder b = new StringBuilder("{");
        for (Map.Entry<String,Object> entry : sorted.entrySet()) {
            if (b.length() > 1) b.append(',');
            quoted(b, entry.getKey());
            b.append(':');
            Object value = entry.getValue();
            if (value instanceof String) quoted(b, (String)value);
            else if (value instanceof Integer || value instanceof Long || value instanceof Boolean)
                b.append(value.toString());
            else throw new SecurityException("Unsupported v1 canonical JSON value");
        }
        return b.append('}').toString();
    }
    private static void quoted(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); ++i) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == '\b') b.append("\\b");
            else if (c == '\f') b.append("\\f");
            else if (c == '\n') b.append("\\n");
            else if (c == '\r') b.append("\\r");
            else if (c == '\t') b.append("\\t");
            else if (c < 0x20) {
                String hex = Integer.toHexString(c);
                b.append("\\u");
                for (int pad = hex.length(); pad < 4; ++pad) b.append('0');
                b.append(hex);
            } else b.append(c);
        }
        b.append('"');
    }
}
