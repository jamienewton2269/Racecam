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

## Physical A71 acceptance — 25 December 2026

**Actual hardware, independent Proxmox hosts and actual OBS.** Jamie authorized
temporary EliteBookG5 USB access. Android 13/API 33. Fresh disposable test
package and keys, not an upgrade of the field application.

- Built the Java-only test APK on EliteBookG5 from Racecam exact commit
  e6f2871d150b7099711963471884647bfab448a2, using SDK 35 and JDK 17.
  Hardware-backed non-exportable key, raw TLS signing verified; legacy
  incompatible key preserved and rejected.
- Actual GPS_PROVIDER fix persisted once into local-only outbox. No actual
  coordinates were read, reported or transmitted. Separate rear Camera2
  hardware AVC encoder OMX.qcom.video.encoder.avc delivered 30 H.264 1280x720
  access units, including 2 keyframes. No images saved or sent in sensor probe.
- CT273 Node B and CT274 Node A, temporary cert-only port 28883, exact ACL,
  independent HA, ingress bridge, consumer and application receipt services.
  Each verified 45 exact source Git blobs against JNS-MQTT-HA
  8cf0d2b6d7e1ac7a43bf9731aeaa149836413392 and RaceDay integration source
  a016e2d5986e24e8718f9c0eaad766725c97f92b. Physical A71 hardware client received PRIMARY committed,
  queue=0. Both HA and RaceDay databases had one synthetic record.
  Stopped only the temporary CT273 broker; live production-development
  Mosquitto on CT273 remained active. A71 BrokerWorker automatically changed
  to SECONDARY, committed the second synthetic event and cleared the queue.
  Restored primary; both independent HA stores had exactly 2 records with
  identical normalized identity/payload digest
  26f045d39861fae3839e1eddf5e42f2fbcfd7154cc7885d9fa49f01a98aeff59.
  Both RaceDay stores had exactly 2 fixes (sequences 1 and 2); all four
  SQLite integrity checks ok. No actual GPS data was transmitted.
- Native ARM64 APK from
  [CI run 51592375503](https://github.com/jamienewton2269/Racecam/actions/runs/51592375503),
  artifact 17769904240: archive SHA-256 matched GitHub artifact metadata;
  APK SHA-256 75baf1406b0146262e06632accc4cc95dd1e03e1a49fadb412abd82b9705b273,
  v2 and v3 signatures verified on EliteBook before separately installing.
  Fresh non-exportable device identity, disposable test CA and CRL; CT270
  MediaMTX 1.21.3, actual encrypted receiver and authenticated grant runtime
  at Racecam 9263bc157aedba69998478894b66a1f1dca4390a. Exact verified
  fingerprint-to-assignment and per-path encryption, test-only private
  endpoints. Native Camera2 -> H.264 -> MPEG-TS -> encrypted SRT:
  A71 sent 285 frames over the bounded 10s test; VM271 FFmpeg independently
  decoded 30 actual frames to null, exit 0. Reconnected for a second 285-frame
  run; actual OBS Studio 30.2.3 in a fresh private Xvfb profile displayed
  changing non-blank physical camera pixels on the explicit test scene.
  OBS WebSocket screenshot data processed in memory only; no image/video
  files saved, no recording or broadcast started. This verifies playback,
  not physical primary/standby media path failure or public broadcasting.
- All test-only apps, local GPS fixture, disposable keys/certificates,
  test listeners and isolated OBS profile removed. Windows temporary access
  key removed exactly, authentication rejection verified, node-side key
  deleted. Original CT273 Mosquitto and CT270 MediaMTX services active,
  CT274 operating broker inactive; no production data or services changed.

**Still outstanding:** ONELIFE actual marine GNSS/Signal K input, production
offline root recovery and certificate commissioning, operational assignment
and service isolation, real race officer and physical signal acceptance,
approved public results / tracking / notice destinations, media standby
failover and race endurance/rollback. Do not merge or activate solely on these
isolated field passes. Full RaceDay 228 and Handicap 48 regression baseline
remains separate from these new physical tests.

## 25 December follow-up — actual video receiver standby and marine input

Racecam candidate commit 3c2e277266370e6b31996e7bc5f7a6c65a3667df adds one-active-session
video failover with fresh mTLS grant, new encoder/muxer per receiver, bounded
backoff and sticky healthy standby. Trust, identity, grant denial, bad scope,
revocation and local camera errors are terminal, not an alternate path to
bypass a security decision. Native library and Android test-only APK built.
[Native CI](https://github.com/jamienewton2269/Racecam/actions/runs/51788454618)
verified actual primary SRT listener closing after 30 decoded synthetic frames,
then fresh encrypted standby connection delivering another 30 frames. Policy
checks cover close-before-open, sticky standby, security/local error,
repeated outage backoff and cancellation. Separate physical A71 standby test
still required; earlier physical single receiver/OBS pass remains valid.

Actual cross-host receiver acceptance: CT270 Node B primary, CT274 Node A
standby; independent temporary MediaMTX v1.21.3 listeners, exact source
9263bc157aedba69998478894b66a1f1dca4390a, standby release binary SHA-256
matched the existing CT270 binary. Both served mTLS grant HTTPS with a
separately generated temporary CA/CRL, exact synthetic client certificate
fingerprint, same authorized path and independently generated SRT passphrases
and grants. VM271 synthetic FFmpeg client obtained its primary grant and
30 independently decoded frames. Stopped only the temporary primary MediaMTX;
actual FFmpeg publisher exited nonzero following the receiver disconnect.
Client obtained a fresh mTLS standby grant, verified separate key/token, and
30 frames decoded on Node A. Restored only temporary primary while the same
standby publisher remained connected; another 30 frames decoded without
forced failback. No recording, broadcast or real footage. All lab processes,
credentials and temporary binary/source removed. CT270 original MediaMTX
active; CT274 operational MQTT state unchanged. This tests actual independent
Proxmox receiver separation and synthetic cross-host outage, while native
worker CI separately tests the real native transport transition.

Marine input: explicit device GPS, NMEA RMC+matching GST uncertainty, or
source-pinned Signal K own-vessel timestamped position + commissioned
metre-accuracy extension. No fabricated accuracy from HDOP, cross-vessel/other
source mixing or silent GPS fallback. Bounded read-only TCP over isolated
approved onboard private network. Qualified marine fixes enter the existing
persistent outbox and receipt protocol; physical test-only local capture
never transmits real fixes. [Marine CI](https://github.com/jamienewton2269/Racecam/actions/runs/51789026383)
passed 31 parser and actual isolated TCP checks, Android compile and signed
APK; [native re-build](https://github.com/jamienewton2269/Racecam/actions/runs/51789026556)
passed. ONELIFE historical names unresolved on Proxmox; actual Raspberry Pi
endpoint and source-specific metre-accuracy schema still needed. The physical
marine test has not yet been performed. Production JCM root recovery,
commissioned source and grants, officer/signal, approved publishing locations
and operational endurance remain release gates.

## Signed lease enforced by actual encrypted video runtime — 25 December

Candidate RaceDay `SignedVideoLease` connects the receiver's read-only signed
cache to the existing encrypted MediaMTX grant service. A fresh grant is capped
at the valid manifest lease deadline, and new SRT connections recheck the current
assignment. The receiver periodically reconciles actual publishing paths via the
protected local API: expired or invalid cache, closed race and unassigned paths
disconnect only affected configured publishers; explicit signed revocation also
persists denial in the grant store. Historical signed assignment is usable only
as an enforcement target, not for granting. A failed disconnect never claims
quiescence and is retried. Cache rollback is refused using the commissioned
minimum revision and in-process highest revision/digest. Production cache must
be protected from unauthorized replacement and commissioning pins restored
independently. The identity fingerprint/CA/CRL check remains mandatory.

Actual isolated CT274 Debian 13/Node A MediaMTX v1.21.3 binary matched the
previous CT270 binary SHA-256. Video runtime source at Racecam 42d4a4b8ef67d3bbac3705ad2298bbc9b83765c6;
13 exact RaceDay Git blobs at ecd6c74e8313f18a64c9565ca9b6fa1e49bb6a64 verified. Manager signer
and cache writer ran as raceday-ingest, grant service as a distinct unprivileged
account with read-only cache access, signing key inaccessible. Disposable test
CA/CRL, separate client certificates and exact two synthetic paths; actual VM271
FFmpeg synthetic publishers and independent decoder. No production certificate,
source data or image/video file used.

- Signed revision 1 issued; manager process exited. Receiver issued distinct fresh
  mTLS grants while cached lease remained valid. Both paths decoded 15 frames.
- At actual lease expiry both already-open SRT publishes were disconnected by
  receiver-local enforcement and both fresh mTLS grant requests returned 403.
- Manager resumed, signed revision 2 renewed both assignments. Both new mTLS
  grants and both independent 15-frame decodes passed, no permanent revocation
  was caused solely by lease expiry.
- Signed revision 3 revoked one device; its new grant returned 403 and its
  existing publisher disconnected. The unaffected device received another
  fresh grant and **the same active unaffected stream** decoded another 15 frames.
- All temporary processes, listeners, local cache, manager signer, CA and client
  keys/test directories removed. CT273 original Mosquitto and CT270 original
  MediaMTX remained active; CT274 operational broker remained inactive.

[RaceDay CI](https://github.com/jamienewton2269/RaceDay-Manager/actions/runs/51794029200):
254 regression tests passed; [Handicap CI](https://github.com/jamienewton2269/RaceDay-Manager/actions/runs/51794029181)
passed. Six new lease adapter checks passed on actual CT274.
[Racecam receiver CI](https://github.com/jamienewton2269/Racecam/actions/runs/51793811032)
passed including encrypted grant/control, real mTLS and actual MediaMTX decoding.
This closes the **video runtime** lease enforcement acceptance only. Production
trusted manifest distribution, telemetry broker runtime lease/ACL reload,
certificate root recovery, ONELIFE actual marine source, physical handset video
standby, officer/signal and deployment/endurance remain separate gates.
