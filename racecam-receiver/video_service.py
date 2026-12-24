"""Compose the encrypted video-only receiver with a trusted manager runtime.
Manager identity and immutable path assignment lookups are injected.
"""
from contextlib import ExitStack
from threading import Thread
from session_credentials import GrantStore
from encrypted_video import PathCryptoPolicy,EncryptedVideoAuthorization
from control_policy import ControlPolicy
from srt_disconnect import LocalSRTControl,revoke_assigned_device
from mtls_endpoint import build_server
from mediamtx_auth import build_callback
from obs_read_policy import OBSReadPolicy

class VideoRuntime:
    def __init__(self,*,database,assignment_lookup,path_passphrases,control_secret,control_port):
        self.grants=GrantStore(database);self.assignment_lookup=assignment_lookup
        self.crypto=PathCryptoPolicy(path_passphrases)
        if control_secret in path_passphrases.values():raise ValueError("Use a separate control credential")
        self.control_policy=ControlPolicy(control_secret)
        self.control=LocalSRTControl(control_port,control_secret)
        self.authorization=EncryptedVideoAuthorization(self.grants,assignment_lookup,self.crypto)
    def revoke_device(self,verified_device):
        # Trusted manager revocation worker only; no public request can call this.
        return revoke_assigned_device(self.grants,self.assignment_lookup,verified_device,self.control)

def serve(*,runtime,address,certfile,keyfile,cafile,crlfile,identity_lookup,callback_port=8790,
          obs_addresses=(),obs_paths=()):
    if not isinstance(runtime,VideoRuntime):raise ValueError("Explicit encrypted video runtime required")
    read_policy = OBSReadPolicy(obs_addresses,obs_paths) if obs_addresses or obs_paths else None
    with ExitStack() as stack:
        local=build_callback(runtime.authorization,callback_port,read_policy=read_policy,control_policy=runtime.control_policy)
        stack.callback(local.server_close)
        worker=Thread(target=local.serve_forever,daemon=True)
        worker.start()
        def stop_local():
            local.shutdown();worker.join()
        stack.callback(stop_local)
        # Start the public grant endpoint only after actual MediaMTX configuration is verified.
        runtime.control.verify_receiver(f"http://127.0.0.1:{local.server_port}/api/mediamtx/auth",runtime.crypto.mediamtx_paths())
        public=build_server(address,certfile,keyfile,cafile,crlfile,runtime.authorization,identity_lookup)
        stack.callback(public.server_close)
        public.serve_forever()
