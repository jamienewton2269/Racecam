"""Video-only encrypted SRT policy; separate credential and path encryption."""
import re,secrets
from video_authorization import VideoAuthorization

class PathCryptoPolicy:
    def __init__(self,passphrases):
        if not isinstance(passphrases,dict) or not passphrases or len(passphrases)>1000:
            raise ValueError("Explicit bounded video paths required")
        if any(not isinstance(k,str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,128}",k) or not isinstance(v,str) or not re.fullmatch(r"[A-Za-z0-9_-]{43}",v) for k,v in passphrases.items()):
            raise ValueError("Use exact video paths and generated 32-byte passphrases")
        if len(set(passphrases.values()))!=len(passphrases):raise ValueError("Per-path encryption keys must be distinct")
        self._keys=dict(passphrases)
    @staticmethod
    def generate(paths):
        paths=list(paths)
        if not paths or len(paths)!=len(set(paths)):raise ValueError("Unique video paths required")
        return PathCryptoPolicy({path:secrets.token_urlsafe(32) for path in paths})
    def for_path(self,path):
        value=self._keys.get(path)
        if value is None:raise PermissionError("No encrypted path assigned")
        return value
    def mediamtx_paths(self):
        # This mapping contains sensitive passphrases; write only to a private receiver config.
        return {path:{"source":"publisher","overridePublisher":False,"srtPublishPassphrase":key} for path,key in self._keys.items()}

class EncryptedVideoAuthorization(VideoAuthorization):
    def __init__(self,grants,assignment_lookup,crypto,lease_lookup=None):
        super().__init__(grants,assignment_lookup)
        self.crypto=crypto
        self.lease_lookup=lease_lookup
    def issue_for_peer(self,verified_device):
        # Caller must supply identity from an authenticated certificate-only control plane.
        if not isinstance(verified_device,str) or not verified_device:raise PermissionError("Verified device required")
        deadline=None
        if self.lease_lookup is not None:
            lease=self.lease_lookup(verified_device)
            if not isinstance(lease,tuple) or len(lease)!=2 or type(lease[1]) is not int:
                raise PermissionError("No valid authorization lease")
            path,deadline=lease
        else:path=self.assignment_lookup(verified_device)
        passphrase=self.crypto.for_path(path)
        issued=self.grants.issue(verified_device,path) if deadline is None else self.grants.issue(verified_device,path,not_after=deadline)
        return {**issued,"srt_passphrase":passphrase,"srt_key_bytes":32}
    def authorize_publish(self,request):
        try:self.crypto.for_path(request.get("path"))
        except (AttributeError,PermissionError,TypeError):return False
        return super().authorize_publish(request)
