import tempfile
import unittest
from pathlib import Path
from session_credentials import GrantStore
from video_authorization import VideoAuthorization

class VideoAuthorizationTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.store = GrantStore(Path(tmp.name) / "test.sqlite")
        self.assignments = {"device-a": "camera-a"}
        self.auth = VideoAuthorization(self.store, self.assignments.get)

    def test_authoritative_assignment(self):
        grant = self.auth.issue_for_peer("device-a")
        request = {"action": "publish", "protocol": "srt",
                   "path": "camera-a", "password": grant["credential"]}
        self.assertTrue(self.auth.authorize_publish(request))
        self.assertFalse(self.auth.authorize_publish(dict(request, path="camera-b")))
        self.assertFalse(self.auth.authorize_publish(dict(request, action="read")))
        self.assertFalse(self.auth.authorize_publish(dict(request, protocol="rtsp")))

    def test_unknown_device(self):
        for identity in ("device-b", "", None):
            with self.assertRaises(PermissionError):
                self.auth.issue_for_peer(identity)

    def test_revoked_device(self):
        grant = self.auth.issue_for_peer("device-a")
        self.store.revoke("device-a")
        with self.assertRaises(PermissionError):
            self.auth.issue_for_peer("device-a")
        self.assertFalse(self.auth.authorize_publish({
            "action": "publish", "protocol": "srt",
            "path": "camera-a", "password": grant["credential"]}))

    def test_malformed(self):
        for request in (None, [], {}, {"action": "publish", "protocol": "srt"}):
            self.assertFalse(self.auth.authorize_publish(request))

    def test_assignment_changed(self):
        grant = self.auth.issue_for_peer("device-a")
        request = dict(action="publish", protocol="srt", path="camera-a",
                       password=grant["credential"])
        self.assertTrue(self.auth.authorize_publish(request))
        self.assignments["device-a"] = "camera-b"
        self.assertFalse(self.auth.authorize_publish(request))
        self.assignments.clear()
        self.assertFalse(self.auth.authorize_publish(request))

    def test_registry_unavailable(self):
        grant = self.auth.issue_for_peer("device-a")
        def unavailable(device):
            raise OSError("registry unavailable")
        self.auth.assignment_lookup = unavailable
        with self.assertRaises(OSError):
            self.auth.authorize_publish(dict(action="publish", protocol="srt",
                path="camera-a", password=grant["credential"]))
