# Approved video authentication policy — 2026-12-08 (supersedes 2026-11-29)

Retain SRT and MediaMTX. Native mTLS on the SRT media transport is not required. Device authentication must use mTLS against the video authorization endpoint, trusting the RaceDay Manager CA. No independent CA or permanent camera passwords.

- Android generates and retains its device private key in Android Keystore; enrollment uses the RaceDay Manager provisioning contract.
- Authorization validates certificate chain, expiry, revocation and registered device-to-stream assignment before issuing cryptographically random, short-lived, path-scoped SRT publishing credentials.
- MediaMTX external authorization validates credentials, expiry, revocation, protocol, action and exact path. Deny by default; do not log secrets. Store credential digests rather than plaintext where possible.
- Public race footage uses native unencrypted SRT; no media passphrase is required. HTTPS provisioning and certificate authentication remain mandatory. SRT stream IDs may expose bearer credentials to network observers; short expiry and path restriction limit but do not eliminate interception or replay risk. Production exposure requires explicit review of this residual risk.
- Proposed initial authorization lifetime: five minutes for establishing a connection; renew automatically before reconnect. Active stream lifetime and forced disconnection on revocation must be explicitly implemented and tested; credential expiry alone does not terminate existing streams.
- No GPS ingestion, storage or position APIs on the video receiver. MQTT telemetry remains separate and native mTLS only.
- Test invalid, expired and revoked certificates, expired credentials, wrong stream path, unauthorized publishing, native unencrypted SRT transport, reconnect, active-session revocation and Android-to-OBS playback.

This is an approved architecture decision, not evidence of deployed functionality. Existing password-based pairing is legacy and must not be enabled as a production fallback.
