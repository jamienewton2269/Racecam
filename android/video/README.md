# RaceCam native video framing candidate

The old legacy-sage application is a LAN development POC serving unauthenticated
raw HTTP H.264. Do not deploy that stream as a field receiver or enable public
access. The revised video architecture separates GPS to the certificate-only
MQTT telemetry receivers and video to the explicitly authorized SRT receiver.

This first native video module converts Android MediaCodec H.264 access units
into a standards-compatible single-video MPEG transport stream (188-byte
packets, program association and map tables, PCR on first packet of each frame,
90 kHz PTS, continuity counters and explicit codec start gate). It does not
capture a camera, open a socket, publish/accept arbitrary media or expose a LAN
listener. No audio track or original sound is generated.

Use codecConfig for Annex B SPS/PPS fragments or validated AVC decoder
configuration record with four-byte NAL lengths. Use mux for Annex B access
units or muxLengthPrefixed for explicitly length-framed four-byte units. The
caller decides framing from the actual encoder contract, not an ambiguous byte
guess. Do not pass raw arbitrary buffers or B-frame-reordered output; configure
a monotonic, low-latency encoder. Wait for first independently decodable IDR
with SPS/PPS; every output contains whole TS packets; repeat PSI on IDR or
after 500 ms. Single current SPS and PPS are retained; additional
multi-parameter-set profiles require explicit validation before support.

The regression workflow round-trips an FFmpeg synthetic H.264 fixture through
both AVC framings, checks packet alignment, PSI CRC, continuity, PCR, timing
and decodable start, then decodes the output using actual FFmpeg and counts 30
frames. No physical camera feed or personal data is used in CI.

Next, connect the existing Camera2/MediaCodec encoder to a bounded queue and
a native SRT caller with per-device authorized publishing, encrypted transport
and validated reconnect. This candidate is the mux/transport-framing component,
not a finished field video sender or a production-ready APK.
