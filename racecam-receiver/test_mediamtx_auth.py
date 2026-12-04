import http.client
import json
import tempfile
import threading
import unittest
from pathlib import Path
from mediamtx_auth import build_callback
from session_credentials import GrantStore
from video_authorization import VideoAuthorization

class CallbackTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.store = GrantStore(Path(tmp.name) / "test.sqlite")
        self.auth = VideoAuthorization(self.store, {"device-a": "camera-a"}.get)
        self.server = build_callback(self.auth, 0)
        thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        thread.start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(thread.join, 5)
        self.addCleanup(self.server.shutdown)

    def post(self, body, path="/api/mediamtx/auth"):
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=5)
        try:
            conn.request("POST", path, body)
            response = conn.getresponse()
            response.read()
            return response.status
        finally:
            conn.close()

    def test_publish_and_revoke(self):
        grant = self.auth.issue_for_peer("device-a")
        request = dict(action="publish", protocol="srt", path="camera-a",
                       password=grant["credential"])
        self.assertEqual(self.post(json.dumps(request)), 200)
        self.assertEqual(self.post(json.dumps(dict(request, path="camera-b"))), 403)
        self.assertEqual(self.post(json.dumps(dict(request, action="read"))), 403)
        self.store.revoke("device-a")
        self.assertEqual(self.post(json.dumps(request)), 403)

    def test_invalid(self):
        self.assertEqual(self.post("{"), 400)
        self.assertEqual(self.post("{}", "/unknown"), 404)
        self.assertEqual(self.post("{}"), 403)
        self.assertEqual(self.post("x" * 8193), 400)

    def test_loopback(self):
        self.assertEqual(self.server.server_address[0], "127.0.0.1")
