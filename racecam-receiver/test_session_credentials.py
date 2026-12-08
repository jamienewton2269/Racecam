import tempfile
import unittest
from pathlib import Path
import sqlite3
from session_credentials import GrantStore

class GrantTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.now = 1000
        self.path = Path(self.tmp.name) / "grants.sqlite"
        self.store = GrantStore(self.path, clock=lambda: self.now)

    def test_scope(self):
        grant = self.store.issue("device-a", "camera-a")
        token = grant["credential"]
        self.assertTrue(self.store.authorize(token, "camera-a", "publish", "srt"))
        self.assertFalse(self.store.authorize(token, "camera-b", "publish", "srt"))
        self.assertFalse(self.store.authorize(token, "camera-a", "read", "srt"))
        self.assertFalse(self.store.authorize(token, "camera-a", "publish", "rtsp"))

    def test_expiry(self):
        token = self.store.issue("device-a", "camera-a")["credential"]
        self.now += 299
        self.assertTrue(self.store.authorize(token, "camera-a", "publish", "srt"))
        self.now += 1
        self.assertFalse(self.store.authorize(token, "camera-a", "publish", "srt"))

    def test_revocation(self):
        token = self.store.issue("device-a", "camera-a")["credential"]
        other = self.store.issue("device-b", "camera-b")["credential"]
        self.store.revoke("device-a")
        self.assertFalse(self.store.authorize(token, "camera-a", "publish", "srt"))
        self.assertTrue(self.store.authorize(other, "camera-b", "publish", "srt"))
        with self.assertRaises(PermissionError):
            self.store.issue("device-a", "camera-a")

    def test_storage(self):
        token = self.store.issue("device-a", "camera-a")["credential"]
        with sqlite3.connect(self.path) as db:
            digest = db.execute("SELECT digest FROM video_grants").fetchone()[0]
        self.assertNotEqual(token, digest)
        reopened = GrantStore(self.path, clock=lambda: self.now)
        self.assertTrue(reopened.authorize(token, "camera-a", "publish", "srt"))

    def test_invalid(self):
        self.assertFalse(self.store.authorize("invalid", "camera-a", "publish", "srt"))
        with self.assertRaises(ValueError):
            self.store.issue("device-a", "../camera")

if __name__ == "__main__":
    unittest.main()
