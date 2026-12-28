# RaceDay Manager signed invitations — Android compatibility

This branch adds a **schema v1 verification-only** Android module and deliberately does **not** implement an invented enrollment protocol.

## Authoritative upstream files

- [raceday/invitations.py](https://github.com/jamienewton2269/RaceDay-Manager/blob/main/raceday/invitations.py)
- [tests/test_invitations.py](https://github.com/jamienewton2269/RaceDay-Manager/blob/main/tests/test_invitations.py)
- [CLIENT_PROVISIONING_CONTRACT.md](https://github.com/jamienewton2269/RaceDay-Manager/blob/main/docs/CLIENT_PROVISIONING_CONTRACT.md)

At implementation time upstream `invitations.py` blob SHA: `cc9074be3df2e6b38de11c41c2a8d50dd79ab65e`.

The exact envelope is `{"payload":...,"signature":"...","algorithm":"Ed25519"}`.
Signature input is the payload canonicalised using Python `json.dumps(sort_keys=True,separators=(',', ':'),ensure_ascii=False).encode('utf-8')`.
Signature is 64 bytes, URL-safe Base64 **without padding**. Issuer public keys must be installed independently of the QR payload and selected by `issuer_key_id`.

Schema v1 has exactly the fields currently declared in `raceday/invitations.py`, with `purpose="race-configuration-only"`. **It grants no MQTT access and cannot enroll a client certificate.** No invitation must be promoted to authorization absent a manager-side issuance ledger and trusted provisioning endpoint.

## Planned integration gate

The manager must publish schema revision, device identity and constraints, primary/secondary broker FQDNs, HTTPS enrollment API, TLS trust chain, certificate identity binding and renewal/revocation policy. Add golden cross-language fixtures signed by the manager and test tampered/expired/wrong-issuer inputs and replay.

The current standalone A71 telemetry and camera APKs stay installed. No username/password compatibility mode will be added. Client MQTT authentication must ultimately be TLS-only with a non-exportable Android Keystore private key.

## Physical A71 regression test — 2026-11-28

The Galaxy A71 (SM-A715F), running Android 13, lacks a usable platform `Ed25519` KeyFactory. The verifier therefore uses Bouncy Castle's lightweight Ed25519 API, pinned to `org.bouncycastle:bcprov-jdk18on:1.87`, rather than relying on the Android platform's removed/partial provider.

Official dependency: https://central.sonatype.com/artifact/org.bouncycastle/bcprov-jdk18on/1.87

Verified Maven Central SHA-256: `12d2d3dd82a9ec15e92ec7c7943ee64f6097c6dc12c07e984f1693b77565b9aa`.

The **test-only** APK sources and manual build script are in `android/telemetry/tests/android-smoke`. On SAGE, download the pinned JAR from Maven Central and verify its hash before running `build.cmd`.

On 2026-11-28 the independent test APK `org.sailinguk.racecam.invitesmoketest` compiled and installed on the physical A71. Android logcat reported:

```
PASS valid manager-format signature
PASS changed yacht rejected
PASS untrusted issuer rejected
PASS expired invitation rejected
PASS unsupported purpose rejected
```

The signature fixture was produced with Python `cryptography`, canonical payload sorted with `ensure_ascii=False`, and includes the Unicode yacht identifier `yacht-\u00e9`. Its public key is **test-only** and must never be used as a trusted production issuer. The fixture is not a genuine club signing key.

This validates the **verification primitive** only. No QR scanning, production trust establishment, issuance ledger, Android Keystore enrollment, TLS client certificate, MQTT broker commissioning or background GPS was tested. Integration awaits the published manager-side extended provisioning schema and certificate enrollment API. Do not change or publish the existing telemetry/video APKs solely for this test.

## Android Keystore physical test — 2026-11-29

Updated smoke APK installed and launched on Galaxy A71 Android 13. Logcat at 15:42:50 reported all five invitation checks passed, plus persistent device identity, non-exportable private key and ECDSA proof of possession. Hardware-backed: true. Persistence check covers repeated ensure() calls, not yet a cross-reboot comparison. No production identity, CSR, certificate enrollment or MQTT connection tested.

## PKCS#10 CSR physical test — 2026-11-29 17:44

DeviceCsr generates DER PKCS#10 with EC P-256 public key and SHA256withECDSA signature from Android Keystore. Subject CN=RaceCam enrollment is a placeholder, not an authorized identity; issuer must derive identity from its enrollment ledger. A71 logcat confirms 10/10 checks, including CSR public key match and signature verification, hardware-backed true. No enrollment request sent and no CA-issued certificate or TLS session tested. Existing telemetry/video APKs unchanged.

## JCM architectural integration — 2026-11-29

The canonical suite-wide certificate service is [JNS Certificate Manager](https://github.com/jamienewton2269/JNS-Certificate-Manager). Review the complete [RaceCam JCM contract](JCM_INTEGRATION.md) and the manager-side [JCM integration contract](https://github.com/jamienewton2269/RaceDay-Manager/blob/feature/jcm-integration/docs/JCM_INTEGRATION.md) before altering client enrollment or trust behavior.

A new `IssuedCertificateValidator` module uses platform PKIX validation for authenticated club trust anchors, device public-key matching and clientAuth EKU. Compiled on SAGE against Android SDK 35; no issuance/renewal API is yet implemented in the current JCM main branch. These are **source compilation results**, not proof of certificate enrollment or successful MQTT mTLS.

The existing A71-tested hardware-backed P-256 key and signed CSR remain unchanged. JCM owns step-ca and lifecycle; RaceDay Manager owns assignment authorization. Do not add direct step-ca calls, offline signer logic, password MQTT, or a second CA implementation within RaceCam.

## JCM client regression — 2026-11-30 19:40 UTC

Rechecked JCM main invitations.py. SAGE SDK35 build and physical A71 install/launch succeeded. Logcat reports 20 PASS, hardware-backed true. New checks cover signed test invitation, request shape, fingerprint format, six altered/malformed inputs and expiry. Test-only deterministic Ed25519 key; no production trust. Fingerprint test checks format only; no independent server comparison or network enrolment. Certificate validator compiled but not exercised. Existing video and telemetry APKs unchanged. Next: encrypted persistent request state, trusted HTTPS transport, certificate installation and live JCM integration.

## Integrated Android regression — 2026-12-01 14:49 UTC

SAGE SDK35 build succeeded including EnrolmentStore, JcmHttpsTransport, JcmCertificateResponse, DeviceIdentity installation and MqttTlsConnection. A71 smoke APK installed successfully. Logcat at 14:49:21 PID11244 and 14:49:24 PID11481 reports 26 PASS each, hardware-backed true; storage preexisting false then true after force-stop. Exact pending test request recovered across process termination. No reboot, corruption injection, live HTTPS, certificate installation or broker handshake exercised. Existing camera and telemetry APKs unchanged. Compiler retains source8 bootstrap and deprecated API warnings.
