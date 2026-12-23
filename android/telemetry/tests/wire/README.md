# MQTT 5 telemetry publisher regression

Source branch feature/raceday-signed-invitations (40c8649dbc1f5b0ba974c559f36ac798da5bfedc) already contains a persistent assignment-scoped SQLite outbox and network worker selecting primary/secondary. The existing Android publisher uses MQTT 3.1.1, whose PUBACK has no negative reason code: a denied MQTT write can be acknowledged without reaching ingestion. A certificate-only receiver requires safe acknowledgement handling.

This change uses MQTT 5.0 CONNECT/PUBLISH, bounded response framing, explicit CONNACK and PUBACK reason checks, and only acknowledges the local outbox on a matching success PUBACK. A negative reason, no matching subscribers, incorrect packet ID or malformed/ambiguous response retains the event. Authentication and authorization rejection is a security error rather than an alternate password path. One QoS1 event in flight and existing device certificate validation/failover policy retained.

Protocol reference: OASIS MQTT 5.0 standard, sections 3.2 and 3.5: https://docs.oasis-open.org/mqtt/mqtt/v5.0/os/mqtt-v5.0-os.html

Eighteen pure Java checks passed with the local Java compiler, including negative acknowledgements and no subscribers. CI compiles real Android outbox/TLS/publisher/worker code using SDK 35. No APK installed, no device key handled and no live Android claim. A successful PUBACK remains broker-level acceptance, not proof of durable database ingestion. An application receipt and live Samsung A71 failover/replay remain required for production acceptance.

## Follow-up: application receipt required
RaceDay now has a certificate-only committed-local application receipt
responder. The publisher subscribes to the exact assigned receipt topic,
publishes one immutable event, requests its SHA-256 identity and payload digest
receipt and removes the queued row only on a matching version-1 committed /
local-committed response. Pending, missing, invalid or mismatched replies keep
the event in the SQLite outbox. The original MQTT negative reason checks remain.
The receiver can regenerate a receipt after interruption; do not deploy this
candidate until both commissioned receivers provide the scoped service/ACLs.
The contract is local durable DB commit, not synchronous peer commit.
28 pure Java checks pass, including cross-language identity vector and receipt
MQTT framing. Actual Android compiler CI and physical A71 testing remain
distinct. Do not treat a protocol test as an installed field release.
