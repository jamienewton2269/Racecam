# Encrypted, video-only receiver and controlled active revocation

Candidate based on the recovered video-only receiver development. Original
telemetry and status services must remain separate; this does not reintroduce
GPS into the video receiver.

## Actual isolated acceptance, 24 December 2026

MediaMTX v1.21.3 on CT270 / Node B and FFmpeg synthetic H.264 on VM271 / Node A.
Unique 32-byte random URL-safe passphrases per exact video path, short-lived
authorization grant and a separate loopback Control API credential.
Real receiver refused a missing encryption passphrase, wrong encryption key,
invalid grant and a grant used on another camera's path. Two authorized video
publishers each decoded 15 frames remotely. Authorized revocation durably
blocked the first device's grants, then kicked only that actual SRT publisher
through the authenticated Control API; reconnect refused. Other path's same
connection remained active and another 15 decoded frames arrived. API without
credentials or with the wrong credential was explicitly refused. Protected API
configuration preflight was tested against actual MediaMTX, accepting the
correct exact crypto settings and rejecting a mismatch. Temporary credentials,
state, processes, listeners and files removed; original loopback RTSP service
remained active. No real video, audio, public streaming or production data.

## Receiver preparation

A trusted manager must provide actual verified certificate fingerprint -> device
identity lookup and a unique authoritative device -> path assignment. It also
retains the last assigned path through revocation until active disconnection is
confirmed; a removed assignment must not erase the enforcement target.

- Construct PathCryptoPolicy with independently generated path keys (43
  URL-safe characters from 32 random bytes) and a separately generated control
  credential. Do not reuse across paths or roles.
- Configure each exact MediaMTX path as publisher, with overridePublisher false
  and srtPublishPassphrase set to its own secret. Keep the generated receiver
  configuration readable only as operationally required. Never log or commit
  path keys, grants or control secrets.
- Set MediaMTX authMethod=http and authHTTPAddress to the dedicated local
  callback, authHTTPExclude empty, Control API bound only to 127.0.0.1 on an
  explicit private port. API actions require their own dedicated Basic
  credential checked by the callback; publisher or OBS credentials cannot
  authorize Control API. Do not expose the Control API or callback publicly.
- VideoRuntime encapsulates encrypted grants, policy and local control.
  The trusted manager owns this runtime; serve() starts the callback, verifies
  the actual receiver global config and each exact path passphrase through the
  authenticated API, and only then starts the certificate-only grant HTTPS
  endpoint. The returned grant contains path, one short-lived publishing
  credential and the separate SRT encryption passphrase with a 32-byte key.
  The caller uses the passphrase as its SRT socket encryption option, not as
  a stream ID or bearer token.
- Bind authorized OBS reads to a separate trusted playback network and exact
  path/address rules. This is private-network playback authorization only;
  production isolation is still required.
- For revocation, the trusted manager calls runtime.revoke_device with the
  authorized identity. Revocation is persisted before API disconnection.
  Only exact assigned-path publish connections are targeted, not other paths
  or readers. If path lookup or API fails, grants remain revoked and the
  operation must be retried by the authoritative enforcement worker. It never
  claims quiescence on a failed control request.
- The trusted manager must commission configuration and identity lookup,
  protect receiver configuration against unauthorized edits and monitor drift.
  There is no public revocation endpoint or automatic access escalation.
  A production grant must be delivered via the verified mTLS endpoint, not a
  plaintext configuration QR or an unauthenticated HTTP video port.

MediaMTX documentation: https://mediamtx.org/docs/references/configuration-file
and https://mediamtx.org/docs/references/control-api.

Native on-device SRT sender and actual camera capture/field operator acceptance
remain required before production. Existing legacy HTTP camera preview is not
a secure substitute.
