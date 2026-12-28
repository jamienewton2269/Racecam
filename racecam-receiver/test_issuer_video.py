"""Verify video gate closes grants and active publishers on issuer policy.""" 
import tempfile,unittest
from pathlib import Path
from session_credentials import GrantStore
from video_service import IssuerVideoGate
from types import SimpleNamespace

class IssuerGateTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup)
        self.grants=GrantStore(Path(tmp.name)/"grants.db")
        self.active=set();self.denied=False;self.revoked=set();self.fail_disconnect=False
        class Access:
            def issue_for_peer(_,device):return self.grants.issue(device,"path")
            def authorize_publish(_,request):return self.grants.authorize(request["token"],"path","publish","srt")
        class Control:
            def publishing(_):return self.active
            def disconnect(_,path):
                if self.fail_disconnect:return {"quiescent":False}
                self.active.discard(path);return {"quiescent":True}
        class Crypto:
            def mediamtx_paths(_):return {"path":{}}
        class Trust:
            def check(_):
                if self.denied:raise PermissionError("closed")
                return None,[SimpleNamespace(serial_number=n) for n in self.revoked]
        self.runtime=SimpleNamespace(grants=self.grants,control=Control(),crypto=Crypto(),authorization=Access())
        self.gate=IssuerVideoGate(Trust(),self.runtime)
    def test_disable_and_restart(self):
        token=self.gate.issue_for_peer("camera")["credential"];self.active.update(("path","unrelated"))
        self.assertTrue(self.gate.authorize_publish({"token":token}))
        self.denied=True
        self.assertFalse(self.gate.authorize_publish({"token":token}))
        self.assertEqual(self.active,{"unrelated"})
        self.denied=False
        self.assertFalse(self.gate.authorize_publish({"token":token}))
        new=self.gate.issue_for_peer("camera")["credential"]
        self.assertTrue(self.gate.authorize_publish({"token":new}))
    def test_changed_revocations_drop_grants_and_publisher(self):
        token=self.gate.issue_for_peer("camera")["credential"];self.active.add("path")
        self.revoked.add(123)
        self.assertFalse(self.gate.authorize_publish({"token":token}))
        self.assertFalse(self.active)
    def test_disconnect_failure_never_opens_gate(self):
        self.gate.issue_for_peer("camera");self.active.add("path");self.fail_disconnect=True;self.revoked.add(123)
        with self.assertRaises(RuntimeError):self.gate.issue_for_peer("camera")
        self.assertFalse(self.gate.open)
        self.assertFalse(self.gate.authorize_publish({"token":"wrong"}))
