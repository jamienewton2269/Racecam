# JCM integration for RaceCam video
Status: integration design; upstream APIs pending.

Authoritative upstream references:
- https://github.com/jamienewton2269/JNS-Certificate-Manager
- https://github.com/jamienewton2269/RaceDay-Manager/blob/feature/jcm-integration/docs/JCM_INTEGRATION.md

JCM owns trust, issuance, renewal and revocation. RDM owns device identity,
video permission and path assignment. RaceCam owns only temporary SRT grants.
No custom CA, permanent password fallback, GPS ingestion or private-key transfer.

## Adapter requirements
- Trust only the configured club client CA. Verify TLS hostname on clients.
- Resolve the verified leaf certificate fingerprint through authoritative
  current device registration; support certificate rotation without changing
  device identity. Never trust client-provided device IDs.
- Require current video role and exact stream assignment at grant issuance
  and at each new publish. Deny on unavailable or stale authorization.
- Consume JCM trust and revocation material through its eventual authenticated
  interface; validate freshness and issuer, atomically replace material,
  and reload TLS safely. Do not assume a CRL API already exists.
- Revocation must invalidate outstanding grants and disconnect active SRT
  publishers; grant expiry alone does not disconnect an active stream.
- Preserve separate encryption and publish-authorization requirements for SRT.
- Keep OBS playback separately restricted; no blanket read exemption.
- IPv6-first, DNS-name-first, no Docker.

## Integration gates
Test cross-club rejection, certificate rotation, expired and revoked certificates,
stale authorization, changed assignment, wrong path, encrypted SRT, active
disconnect and Android-to-OBS playback. Upstream provisioning acceptance gates
remain in force. No production deployment until these tests pass.

The current Python endpoint requires injected identity and assignment lookups.
Do not deploy with a static permissive mapping or fabricated upstream API.
