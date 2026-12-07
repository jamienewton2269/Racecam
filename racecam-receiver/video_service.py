"""Compose video authorization listeners with shared state.
Manager identity and assignment lookups are injected; no local identity fallback.
"""
from contextlib import ExitStack
from threading import Thread
from session_credentials import GrantStore
from video_authorization import VideoAuthorization
from mtls_endpoint import build_server
from mediamtx_auth import build_callback
from obs_read_policy import OBSReadPolicy

def serve(*, database, address, certfile, keyfile, cafile, crlfile,
          identity_lookup, assignment_lookup, callback_port=8790,
          obs_addresses=(), obs_paths=()):
    read_policy = None
    if obs_addresses or obs_paths:
        read_policy = OBSReadPolicy(obs_addresses, obs_paths)
    grants = GrantStore(database)
    authorization = VideoAuthorization(grants, assignment_lookup)
    with ExitStack() as stack:
        public = build_server(address, certfile, keyfile, cafile, crlfile,
                              authorization, identity_lookup)
        stack.callback(public.server_close)
        local = build_callback(authorization, callback_port, read_policy=read_policy)
        stack.callback(local.server_close)
        worker = Thread(target=local.serve_forever, daemon=True)
        worker.start()
        def stop_local():
            local.shutdown()
            worker.join()
        stack.callback(stop_local)
        public.serve_forever()
