"""Opt-in integration test. Requires locally installed mediamtx and ffmpeg.
Uses disposable loopback listeners; never modifies an installed service.
"""
import os
import shutil
import secrets
import socket
import subprocess
import tempfile
import threading
import time
import unittest
from pathlib import Path
from session_credentials import GrantStore
from video_authorization import VideoAuthorization
from mediamtx_auth import build_callback
from obs_read_policy import OBSReadPolicy

def port(kind):
    with socket.socket(socket.AF_INET, kind) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]

@unittest.skipUnless(os.environ.get("RACECAM_LIVE_TEST") == "1", "opt-in live test")
class MediaMTXLive(unittest.TestCase):
    def test_encrypted_video(self):
        binary = shutil.which("mediamtx")
        self.assertIsNotNone(binary, "mediamtx required")
        self.assertIsNotNone(shutil.which("ffmpeg"))
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            store = GrantStore(root / "grants.db")
            auth = VideoAuthorization(store, {"test-device":"camera-test"}.get)
            grant = auth.issue_for_peer("test-device")["credential"]
            passphrase = secrets.token_urlsafe(32)
            callback = build_callback(auth, 0, OBSReadPolicy(["127.0.0.1"], ["camera-test"]))
            worker = threading.Thread(target=callback.serve_forever, daemon=True)
            worker.start()
            srt, rtsp = port(socket.SOCK_DGRAM), port(socket.SOCK_STREAM)
            config = root / "mediamtx.yml"
            config.write_text(f"""logLevel: info
authMethod: http
authHTTPAddress: http://127.0.0.1:{callback.server_port}/api/mediamtx/auth
rtsp: yes
rtspAddress: 127.0.0.1:{rtsp}
rtspTransports: [tcp]
rtmp: no
hls: no
webrtc: no
srt: yes
srtAddress: 127.0.0.1:{srt}
paths:
  camera-test:
    srtPublishPassphrase: {passphrase}
""")
            server = publisher = None
            logs = [root / name for name in ("receiver.log", "publisher.log", "decoder.log")]
            handles = [p.open("wb") for p in logs]
            try:
                server = subprocess.Popen([binary, str(config)], stdout=handles[0], stderr=subprocess.STDOUT)
                time.sleep(1)
                self.assertIsNone(server.poll(), "MediaMTX failed to start")
                url = f"srt://127.0.0.1:{srt}?streamid=publish:camera-test:camera:{grant}&passphrase={passphrase}&pbkeylen=32"
                publisher = subprocess.Popen(["ffmpeg","-nostdin","-loglevel","error","-re",
                    "-f","lavfi","-i","testsrc2=size=320x240:rate=15","-t","40",
                    "-c:v","libx264","-preset","ultrafast","-tune","zerolatency",
                    "-g","15","-keyint_min","15","-sc_threshold","0",
                    "-f","mpegts",url], stdout=handles[1], stderr=subprocess.STDOUT)
                time.sleep(3)
                self.assertIsNone(publisher.poll(), "encrypted publisher exited")
                result = subprocess.run(["ffmpeg","-nostdin","-loglevel","error",
                    "-rtsp_transport","tcp","-i",f"rtsp://127.0.0.1:{rtsp}/camera-test",
                    "-frames:v","15","-f","null","-"], timeout=25,
                    stdout=handles[2], stderr=subprocess.STDOUT)
                self.assertEqual(result.returncode,0,"video decode failed")
            finally:
                for process in (publisher, server):
                    if process is not None:
                        process.terminate()
                        try:
                            process.wait(timeout=3)
                        except subprocess.TimeoutExpired:
                            process.kill()
                            process.wait()
                for handle in handles:
                    handle.close()
                for log in logs:
                    content = log.read_text(errors="replace").replace(grant,"[REDACTED]").replace(passphrase,"[REDACTED]")
                    print(log.name + ":\n" + content[-4000:])
                callback.shutdown()
                worker.join(5)
                callback.server_close()
