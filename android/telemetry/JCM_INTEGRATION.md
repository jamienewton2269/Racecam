# RaceCam Android — JNS Certificate Manager integration

**Status:** integration contract and implementation gate; no live certificate enrollment or mTLS service currently deployed.

## Canonical source of truth

- JCM service: https://github.com/jamienewton2269/JNS-Certificate-Manager
- RDM integration: https://github.com/jamienewton2269/RaceDay-Manager/blob/feature/jcm-integration/docs/JCM_INTEGRATION.md
- RaceDay invitation source: https://github.com/jamienewton2269/RaceDay-Manager/blob/main/raceday/invitations.py
- Upstream CA engine: https://github.com/smallstep/certificates
- Upstream documentation: https://smallstep.com/docs/step-ca/

Reviewed 2026-11-29. JCM `main` currently implements *preflight only*: `jcm/__main__.py`, `install_state.py`, `release.py`, `upstream.py`, `checksums.py`; no authorized issuance service. RDM `feature/jcm-integration` document expressly says implementation pending. Recheck these live files before implementing the final client API.

## Ownership boundary

| Component | Responsibility |
|---|---|
| RDM | Signed Ed25519 invitation, officer approval, race/yacht assignment, device registration, replay protection, one-use invitation ledger, issuance authorization |
| JCM | Per-club Smallstep step-ca service, trust domain, authorized CSR issuance, certificate lifetime, SAN/EKU enforcement, renewal/revocation, inventory, recovery |
| RaceCam | Trust anchors independently established, invitation verification, hardware-backed non-exportable device key, signed PKCS#10 CSR, validated leaf/chain installation, fail-closed TLS use, connectivity/renewal status |
| MQTT brokers | Require client X.509 auth on port 8883, independent host validation, certificate-to-device identity and topic ACLs, immediate revocation enforcement on **both** brokers |

**Separate Ed25519 invitation signatures from X.509 client identities.** RaceCam's EC P-256 private key and signed PKCS#10 CSR are already verified on the physical Samsung A71. Never generate a CA/private issuing key or sign a device certificate within RaceCam.

## Client enrollment sequence (API request/response **not finalised**)

1. Verify signed manager invitation with independently trusted Ed25519 issuer key. Existing schema v1 authorizes configuration **only**, never device enrollment.
2. Show club/event/race/yacht assignment for confirmation. A remote shared invite is not proof of possession or global one-time redemption.
3. On a trusted TLS channel to the manager-authorized enrollment gateway, submit the manager's pending identity binding request and CSR signed by the Android Keystore key.
4. RDM validates officer approval, invitation expiry/audience, device uniqueness and assignment; atomically authorizes the binding. JCM authenticates RDM's issuance request and uses step-ca to issue the X.509 client identity according to policy.
5. Validate returned certificate public key matches Keystore key, chain anchors in independently trusted club CA, permitted EKU clientAuth, validity, appropriate device identity and intended club trust domain. Commit a new valid identity atomically; failure must leave the previous valid identity intact.
6. Establish client-authenticated TLS to **both independently configured DNS endpoints** using that non-exportable key and valid certificate. TLS 1.3 preferred, TLS 1.2 minimum; no username/password, anonymous, plaintext or insecure fallback.
7. Certificate renewal proves possession and current authorization; post-revocation all brokers terminate active sessions and block reconnect.

**Never use a generic CSR subject to select certificate authorization.** JCM derives the authorized subject, SAN, EKU and lifetime from server-side policy, ignoring unapproved attributes supplied in a CSR.

## Lifecycle implementation gates

- JCM publishes an authenticated, versioned enrollment/renewal/revocation contract and per-club trust bootstrap policy.
- RDM publishes a signed schema update including a device binding, issuer key ID, trust bootstrap and both MQTT endpoints; no parser guesses.
- Six client enrollment/replay/cross-club tests pass against an actual JCM-enabled RDM test installation.
- Broker session revocation and failover verified on both servers.
- Android tests cover CSR binding, wrong EKU, wrong root, expired/revoked cert, untrusted hostname, non-exportable private key, network loss and software-only Keystore fallback.
- Public HTTPS identities may be issued by Let's Encrypt; private MQTT client certificates come from the club's JCM trust domain.
- Native Windows and Linux club deployment is JCM's responsibility; no Docker/VM/cloud requirement. RaceCam must not configure or install the club CA.

## Security constraints

Never persist QR enrollment bearer secrets as plaintext, commit secrets or keys to GitHub, or include certificates/private key material in telemetry. No custom CA, certificate issuance or bespoke cryptography. Bouncy Castle provides the existing verified invitation/CSR primitives in Android; official Smallstep provides server-side CA and lifecycle functionality. Track both in suite-wide third-party license inventory.
