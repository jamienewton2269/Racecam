# Explicit onboard marine position selection

Select device GPS, one NMEA 0183 talker, or one Signal K own-vessel/source for
the race-assigned producer. No silent fallback or simultaneous mixed source.
Existing durable MQTT outbox and receipt protocol unchanged; the manager
still owns device/race authorization. Local source selection is not a new
server-side trust assertion. Do not select a different onboard authority mid
race without approved configuration.

- Device GPS is unchanged.
- NMEA RMC valid active fix and same-talker, exact-time GST latitude/longitude
  standard deviations produce horizontal RMS in metres. Missing GST, stale
  dates, invalid status/mode, bad checksum, cross-talker or invalid coordinate
  do not produce an event. RMC fixes use WGS84 and speed knots converted to m/s.
- Signal K accepts only exact configured vessel context and server-normalized
  $source GNSS ID, timestamped position and source-reported metre accuracy
  extension at the same timestamp. Standard HDOP is not metres. Commission
  the exact provider-specific horizontal accuracy path on the real system;
  if no such value is available, no qualified fix is generated. No AIS,
  stale values or other vessel/source updates are used. True course radians
  become degrees. See [Signal K vessel schema](https://signalk.org/specification/1.8.4/doc/vesselsBranch.html)
  and [GPSD NMEA reference](https://gpsd.gitlab.io/gpsd/NMEA.html).

The bounded read-only TCP input uses the exact user-provisioned endpoint,
IPv6 first with IPv4 fallback, private/link-local/loopback addresses only.
No scanning, discovery, socket writes, automatic public forwarding or
plaintext internet feed. Raw marine TCP is not authenticated: only enable
on isolated trusted vessel network or approved authenticated VPN. The
operator must identify the authoritative source. Receivers continue to
use certificate-only MQTT with application receipts.

The test-only APK supports local-only mode marine:
`--es mode marine --ez isolated true --es source nmea --es host <private-host> --ei port <port> --es talker GP`
or
`--es mode marine --ez isolated true --es source signalk --es host <private-host> --ei port <port> --es context vessels.self --es source-id <id> --es accuracy-path <commissioned-accurate-metre-key>`.
Actual Signal K TCP must emit newline-delimited deltas with the exact own
vessel ID and normalized $source. Test APK reports only a newly persisted
local count, never reads/transmits real coordinates; remove it afterwards.
Synthetic TCP tests and Android build are not proof of ONELIFE's actual
GNSS data path. Physical endpoint availability and source schema must be
verified before commissioning.
