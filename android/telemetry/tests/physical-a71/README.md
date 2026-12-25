# Physical Android TLS and durable receipt acceptance

Test-only, separately installed package. Initial TLS fixtures use synthetic race coordinates. Expanded physical probes request local GPS/camera permissions only for their isolated test modes. Never connect to a production broker.
The Android Keystore key, CA, signed leaf and APK signing key used during testing
are disposable. No production application was updated or reconfigured.

## Defect discovered on the physical Samsung Galaxy A71 (Android 13)

A hardware-backed P-256 key created with SHA-256 only could sign a CSR but not
the Conscrypt TLS client-auth pre-hashed ECDSA digest. The actual log reported
`InvalidKeyException: Keystore operation failed`, caused by
`Incompatible digest (code -13)`. The queued observation remained present.
Android's KeyGenParameterSpec documentation explicitly notes that TLS private
keys commonly require DIGEST_NONE: https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder#setDigests(java.lang.String...)

New identities authorize both SHA-256 (CSR/proof-of-possession) and NONE (TLS's
pre-hashed ECDSA operation). Keys remain non-exportable, signing-only EC keys.
Existing hardware key authorizations are immutable. The code does not destroy
or silently rotate an existing key: incompatible identities require explicit
operator-managed re-enrolment under a new alias and old-certificate revocation.
Do not delete an existing queued event on migration.

## Evidence (2026-12-24)

- Physical A71, Android 13/API 33; build compiled Java with Android SDK 35.
- Initial SHA-256-only key reproduced the TLS error; 1 queued event retained.
- Corrected DeviceIdentity: legacy key preserved and rejected; raw ECDSA signing
  verified; new key non-exportable and hardware-backed.
- An incorrectly issued lab leaf outliving its root was rejected, retaining queue.
- A valid short-lived leaf was installed and revalidated with actual
  DeviceIdentity/IssuedCertificateValidator; certificate-only MQTT connection
  accepted by a dedicated temporary Mosquitto receiver.
- Synthetic observation durably inserted to an isolated SQLite HA-shaped fixture
  through the real RaceDay ingress adapter. Receiver reported pending until the
  real pinned RaceDay consumer committed it. Android result:
  `RETAINED IOException Durable receiver receipt pending; queued for replay before=1 after=1`.
- Stopping/relaunching the test app still reported 1 persistent queued event.
- Actual RaceDay consumer accepted 1; same handset replay produced one duplicate
  at the fixture sink and received the real RaceDay committed-local receipt:
  `COMMITTED before=1 after=0`.
- Both fixture HA and RaceDay stores ended with 1 record each; SQLite integrity
  checks returned ok. No live brokers, race data, production keys, or installed
  field app touched. This proves the physical client's receipt mechanism, not
  yet two-peer failover from a handset or live location/video capture. The
  separate two-host HA test proves replication independently.

## Reproduction

Build via SDK 35, JDK 17, and Bouncy Castle 1.87 from Maven Central (SHA-256
12d2d3dd82a9ec15e92ec7c7943ee64f6097c6dc12c07e984f1693b77565b9aa).
Use the disposable APK signing key and an isolated broker with exact ACLs,
synthetic assignment bsc/r1/d1, certificate CN yacht-1, and matching test-only CA.
The broker must listen on its private FQDN on port 8883; do not use an existing
production listener. The test package identifier is
`org.sailinguk.racecam.acceptance20261224`.

Build with `powershell -File build.ps1` (creates a separate temp directory,
prints the signed APK path; never installs automatically).
Install the resulting APK on an explicitly authorized test device with ADB.
Start the activity with `--es mode generate`, read only
`run-as <package> cat files/public.pem` and `files/result.txt`. Issue a short
test certificate against the public key (no exported device private key).
Transfer the public leaf/root PEM into the test app's private files as
`device.pem` and `ca.pem`. Then run `--es mode enqueue`, force-stop and launch
`--es mode attempt --es host <isolated-test-broker-fqdn>`; keep the consumer
paused for the first attempt and verify retained count. Start the actual
RaceDay consumer, force-stop/relaunch count then attempt; verify committed
transition, duplicate rejection and store integrity. Uninstall only the test
package and remove the isolated receiver/PKI afterwards.

## Expanded field acceptance (24 December preparation)

Three explicitly test-only modes (field results below):

- `gps`: with precise location consent, use real GpsCapture and
  PositionProducer to persist a genuine GPS_PROVIDER fix in a separate
  local-only outbox scope. Reports only a count/provider success; no real
  coordinates are read, displayed or transmitted. A no-fix result is not a
  pass. Uninstall the test app to remove any local test location record.
- `camera`: with camera consent, use Android Camera2 and MediaCodec to verify
  30 actual rear-camera H.264 access units including a keyframe; report only
  size, count and encoder. No image bytes are saved or sent. Physical H.264
  hardware capture is distinct from production SRT transport.
- `failover`: explicitly uses fixed isolated lab TLS port 28883, never a
  production receiver. Both endpoints must have their own verified DNS
  certificate, real application receipt service and exact test ACLs. Uses the
  actual BrokerWorker, same hardware-backed client key and two synthetic
  positions only. It waits for PRIMARY committed with no queued rows;
  the test controller stops only the disposable primary and creates private
  `files/primary-offline` via ADB. It then queues another immutable event
  and waits for SECONDARY committed with an empty queue. Inspect both receiver
  stores and replication, not just handset status. No untrusted port override,
  insecure TLS fallback or production defaults changed.

Example ADB invocation after explicitly installing the isolated test APK:
```sh
adb shell am start -S -n org.sailinguk.racecam.acceptance20261224/.MainActivity --es mode gps
adb shell am start -S -n org.sailinguk.racecam.acceptance20261224/.MainActivity --es mode camera
adb shell am start -S -n org.sailinguk.racecam.acceptance20261224/.MainActivity --es mode failover --es primary primary-test.example.test --es secondary secondary-test.example.test
```
Grant the test package only the requested runtime permission before running
the sensor test. Camera should point at a non-sensitive scene. The app is
test-only, separately signed and removed after the authorized acceptance test.
The CI workflow now builds a full disposable APK; no real certificate, signing
key, phone data or production credentials are included.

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
