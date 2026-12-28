# Receiver commissioning gate — 2026-12-08

Verified baseline: commit 74b7969; video workflow 48124477740 and offline workflow 48124477647 both successful.

Native unencrypted SRT input and RTSP output; no GPS processing. Certificate-authenticated HTTPS grant issuance remains required. Loopback synthetic tests establish successful publishing, unauthorized publisher rejection, decoding and reconnect with a fresh grant. They do not establish Android automatic reconnect, WAN performance or OBS recovery.

## Before production activation

- Confirm authoritative RaceDay Manager provisioning API and JNS Certificate Manager trust and revocation contracts.
- Verify current CT270 service inventory, configuration, backups and rollback procedure without changing running services.
- Confirm IPv6 and DNS-name-first endpoint configuration.
- Verify active publisher revocation and forced disconnection; expiration alone is not disconnection.
- Review residual interception/replay and footage integrity risks of unencrypted SRT before WAN exposure.
- Disable unused protocols and keep management interfaces private.
- Test isolated Android-to-receiver-to-OBS playback, reconnect and fallback.
- Preserve legacy pairing and telemetry source in history; do not activate legacy password or GPS ingestion on this receiver.

No production activation is authorized by this test evidence alone.
