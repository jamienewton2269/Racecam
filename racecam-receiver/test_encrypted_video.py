import tempfile,unittest,uuid
from pathlib import Path
from unittest.mock import patch
from session_credentials import GrantStore
from encrypted_video import PathCryptoPolicy,EncryptedVideoAuthorization
from control_policy import ControlPolicy,CONTROL_USER
from srt_disconnect import LocalSRTControl,revoke_assigned_device

class EncryptedVideoTests(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory();self.addCleanup(tmp.cleanup)
        self.grants=GrantStore(Path(tmp.name)/"grants.db")
        self.mapping={"device-a":"camera-a","device-b":"camera-b"}
        self.crypto=PathCryptoPolicy.generate(self.mapping.values())
        self.auth=EncryptedVideoAuthorization(self.grants,self.mapping.get,self.crypto)
    def request(self,grant,path=None):return dict(action="publish",protocol="srt",path=path or grant["path"],password=grant["credential"])
    def test_separate_encryption_and_per_device_grant(self):
        a=self.auth.issue_for_peer("device-a");b=self.auth.issue_for_peer("device-b")
        self.assertNotEqual(a["srt_passphrase"],b["srt_passphrase"]);self.assertEqual(a["srt_key_bytes"],32)
        self.assertTrue(self.auth.authorize_publish(self.request(a)))
        self.assertFalse(self.auth.authorize_publish(self.request(a,"camera-b")))
        paths=self.crypto.mediamtx_paths()
        self.assertEqual(paths["camera-a"]["srtPublishPassphrase"],a["srt_passphrase"])
        self.assertFalse(paths["camera-a"]["overridePublisher"])
        with self.assertRaises(PermissionError):self.auth.issue_for_peer("unknown")
    def test_grant_deadline_is_capped_by_lease(self):
        self.grants.clock=lambda:1000
        a=EncryptedVideoAuthorization(self.grants,self.mapping.get,self.crypto,lambda name:("camera-a",1003) if name=="device-a" else None)
        grant=a.issue_for_peer("device-a")
        self.assertEqual(grant["expires"],1003)
        self.assertTrue(a.authorize_publish(self.request(grant)))
        self.grants.clock=lambda:1003
        self.assertFalse(a.authorize_publish(self.request(grant)))
        with self.assertRaises(PermissionError):a.issue_for_peer("device-a")
        with self.assertRaises(PermissionError):a.issue_for_peer("device-b")
    def test_refuse_shared_or_unconfigured_passphrase(self):
        with self.assertRaises(ValueError):PathCryptoPolicy({"a":"x"*43,"b":"x"*43})
        with self.assertRaises(ValueError):PathCryptoPolicy({"a":"short"})
        self.mapping["device-a"]="unconfigured"
        with self.assertRaises(PermissionError):self.auth.issue_for_peer("device-a")
    def test_control_api_credential_is_loopback_and_action_scoped(self):
        secret=ControlPolicy.generate();policy=ControlPolicy(secret)
        good=dict(action="api",ip="127.0.0.1",user=CONTROL_USER,password=secret)
        self.assertTrue(policy(good));self.assertTrue(policy({**good,"ip":"::1"}))
        for changed in ({"action":"publish"},{"ip":"10.10.0.1"},{"password":"x"*43},{"user":"camera"}):
            self.assertFalse(policy({**good,**changed}))
    def test_revocation_blocks_before_disconnect(self):
        a=self.auth.issue_for_peer("device-a");b=self.auth.issue_for_peer("device-b")
        case=self
        class Control:
            def disconnect(self,path):
                case.assertEqual(path,"camera-a");case.assertFalse(case.auth.authorize_publish(case.request(a)))
                case.assertTrue(case.auth.authorize_publish(case.request(b)))
                return {"quiescent":True,"disconnected":1}
        self.assertTrue(revoke_assigned_device(self.grants,self.mapping.get,"device-a",Control())["revoked"])
        with self.assertRaises(PermissionError):self.auth.issue_for_peer("device-a")
    def test_missing_assignment_still_durably_revokes(self):
        a=self.auth.issue_for_peer("device-a");self.mapping.pop("device-a")
        with self.assertRaises(PermissionError):revoke_assigned_device(self.grants,self.mapping.get,"device-a",None)
        self.mapping["device-a"]="camera-a";self.assertFalse(self.auth.authorize_publish(self.request(a)))
    def test_control_failure_never_claims_enforced(self):
        a=self.auth.issue_for_peer("device-a")
        class Control:
            def disconnect(self,path):raise OSError("API unavailable")
        with self.assertRaises(OSError):revoke_assigned_device(self.grants,self.mapping.get,"device-a",Control())
        self.assertFalse(self.auth.authorize_publish(self.request(a)))
    @patch("srt_disconnect.time.sleep")
    def test_local_controller_kicks_only_exact_publish_path(self,_):
        ids=[str(uuid.uuid4()) for _ in range(3)]
        control=LocalSRTControl(19997,ControlPolicy.generate())
        items=[dict(id=ids[0],path="camera-a",state="publish"),dict(id=ids[1],path="camera-b",state="publish"),dict(id=ids[2],path="camera-a",state="read")]
        kicked=[]
        def request(method,path):
            if method=="GET":return {"items":items[:],"pageCount":1}
            target=path.rsplit("/",1)[-1];kicked.append(target);items[:]=[i for i in items if i["id"]!=target];return {}
        with patch.object(control,"request",side_effect=request):
            self.assertEqual(control.disconnect("camera-a"),{"disconnected":1,"quiescent":True})
        self.assertEqual(kicked,ids[:1]);self.assertEqual(len(items),2)
    def test_receiver_config_preflight_refuses_different_path_crypto(self):
        c=LocalSRTControl(19997,ControlPolicy.generate())
        cb="http://127.0.0.1:8790/api/mediamtx/auth"
        cfg=dict(authMethod="http",authHTTPAddress=cb,authHTTPExclude=[],api=True,apiAddress="127.0.0.1:19997",srt=True)
        paths=self.crypto.mediamtx_paths()
        def request(method,path):
            if path=="/v3/config/global/get":return cfg
            return paths[path.rsplit("/",1)[-1]]
        with patch.object(c,"request",side_effect=request):
            self.assertTrue(c.verify_receiver(cb,paths))
            with self.assertRaises(ValueError):c.verify_receiver(cb,PathCryptoPolicy.generate(paths.keys()).mediamtx_paths())
            cfg["authHTTPExclude"]=[{"action":"publish"}]
            with self.assertRaises(ValueError):c.verify_receiver(cb,paths)
if __name__=="__main__":unittest.main()
