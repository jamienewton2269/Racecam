import unittest
from obs_read_policy import OBSReadPolicy

class OBSReadTests(unittest.TestCase):
    def setUp(self):
        self.policy = OBSReadPolicy(["127.0.0.1", "::1"], ["camera-a"])
        self.request = dict(action="read", protocol="rtsp", ip="::1", path="camera-a")

    def test_allowed(self):
        self.assertTrue(self.policy(self.request))
        self.assertTrue(self.policy(dict(self.request, ip="127.0.0.1")))

    def test_denied(self):
        for change in (dict(action="publish"), dict(protocol="srt"),
                       dict(path="camera-b"), dict(ip="192.0.2.1"),
                       dict(ip=None), dict(path=[])):
            self.assertFalse(self.policy(dict(self.request, **change)))
        self.assertFalse(self.policy(None))

    def test_invalid_configuration(self):
        for addresses, paths in (([], ["camera-a"]), (["::"], ["camera-a"]),
                                 (["::1"], ["*"]), (["::1"], [])):
            with self.assertRaises(ValueError):
                OBSReadPolicy(addresses, paths)
