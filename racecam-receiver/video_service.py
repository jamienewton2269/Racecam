"""Compose the encrypted video-only receiver with a trusted manager runtime.
Manager identity and immutable path assignment lookups are injected.
"""
from contextlib import ExitStack,closing
from threading import RLock
from threading import Thread,Event
import logging
from session_credentials import GrantStore
from encrypted_video import PathCryptoPolicy,EncryptedVideoAuthorization
from control_policy import ControlPolicy
from srt_disconnect import LocalSRTControl,revoke_assigned_device
from mtls_endpoint import build_server
from mediamtx_auth import build_callback
from obs_read_policy import OBSReadPolicy

class IssuerVideoGate:
    """Fail closed for grants, re-connections and existing SRT paths.
    Purge transient grants (not durable device revocations) when trust closes
    or revocation set changes. All mapped publishers are disconnected because
    the existing grant rows do not record issuing certificate serials.
    """
    def __init__(self,trust,runtime):
        self.trust,self.runtime=trust,runtime;self.lock=RLock();self.revoked=None;self.open=False
    def _purge(self):
        with closing(self.runtime.grants.connect()) as db,db:db.execute("DELETE FROM video_grants")
        for path in set(self.runtime.control.publishing())&set(self.runtime.crypto.mediamtx_paths()):
            if not self.runtime.control.disconnect(path).get("quiescent"):raise RuntimeError("Issuer trust video disconnect not verified")
    def check(self):
        with self.lock:
            try:
                _,crl=self.trust.check();revoked=frozenset(x.serial_number for x in crl)
            except Exception:
                self.open=False;self._purge();raise PermissionError("Issuer trust unavailable")
            if not self.open or revoked!=self.revoked:
                self.open=False;self._purge();self.revoked=revoked;self.open=True
    def issue_for_peer(self,device):
        with self.lock:
            self.check();return self.runtime.authorization.issue_for_peer(device)
    def authorize_publish(self,request):
        with self.lock:
            try:self.check()
            except Exception:return False
            return self.runtime.authorization.authorize_publish(request)

class VideoRuntime:
    def __init__(self,*,database,assignment_lookup,path_passphrases,control_secret,control_port,lease_lookup=None,revocation_path_lookup=None):
        if (lease_lookup is None)!=(revocation_path_lookup is None):raise ValueError("Lease and enforcement lookup must be paired")
        self.grants=GrantStore(database);self.assignment_lookup=assignment_lookup
        self.revocation_path_lookup=revocation_path_lookup or assignment_lookup
        self.crypto=PathCryptoPolicy(path_passphrases)
        if control_secret in path_passphrases.values():raise ValueError("Use a separate control credential")
        self.control_policy=ControlPolicy(control_secret)
        self.control=LocalSRTControl(control_port,control_secret)
        self.authorization=EncryptedVideoAuthorization(self.grants,assignment_lookup,self.crypto,lease_lookup)
    def revoke_device(self,verified_device):
        # Trusted manager revocation worker only; no public request can call this.
        return revoke_assigned_device(self.grants,self.revocation_path_lookup,verified_device,self.control)

def serve(*,runtime,address,certfile,keyfile,cafile,crlfile,identity_lookup,callback_port=8790,
          obs_addresses=(),obs_paths=(),enforcement=None,layout_check=None,issuer_trust=None):
    if not isinstance(runtime,VideoRuntime):raise ValueError("Explicit encrypted video runtime required")
    read_policy = OBSReadPolicy(obs_addresses,obs_paths) if obs_addresses or obs_paths else None
    gate=IssuerVideoGate(issuer_trust,runtime) if issuer_trust is not None else None
    with ExitStack() as stack:
        local=build_callback(gate or runtime.authorization,callback_port,read_policy=read_policy,control_policy=runtime.control_policy)
        stack.callback(local.server_close)
        worker=Thread(target=local.serve_forever,daemon=True)
        worker.start()
        def stop_local():
            local.shutdown();worker.join()
        stack.callback(stop_local)
        # Start the public grant endpoint only after actual MediaMTX configuration is verified.
        runtime.control.verify_receiver(f"http://127.0.0.1:{local.server_port}/api/mediamtx/auth",runtime.crypto.mediamtx_paths())
        if layout_check is not None:
            layout_check(runtime.control)
        if gate is not None or enforcement is not None:
            def combined():
                if gate is not None:gate.check()
                if enforcement is not None:enforcement()
            # Fail startup if the initial enforcement pass cannot be verified.
            combined()
            stopped=Event()
            def watch():
                while not stopped.wait(1):
                    try:combined()
                    except Exception:
                        # No claim of quiescence; keep retrying on the local API.
                        logging.warning("Video lease enforcement failed; retrying")
            monitor=Thread(target=watch,daemon=True);monitor.start()
            def stop_monitor():stopped.set();monitor.join(5)
            stack.callback(stop_monitor)
        public=build_server(address,certfile,keyfile,cafile,crlfile,gate or runtime.authorization,identity_lookup,issuer_trust=issuer_trust)
        stack.callback(public.server_close)
        public.serve_forever()
