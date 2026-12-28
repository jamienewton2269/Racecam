"""HTTPS grant endpoint; requires manager-provided certificate identity lookup.
Not a standalone deployment. No trust in forwarded headers or request identities.
"""
import hashlib
import json
import ssl
import socket
import threading
import logging
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def build_server(address, certfile, keyfile, cafile, crlfile, authorization, identity_lookup, *, issuer_trust=None):
    """identity_lookup maps SHA256 leaf fingerprint to a currently authorized device.
    CRL must be current and cover the issuing chain; restart/reload on rotation.
    """
    if issuer_trust is not None:
        context=issuer_trust.context(server=True,certfile=certfile,keyfile=keyfile)
    else:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        context.load_cert_chain(certfile, keyfile)
        context.load_verify_locations(cafile=cafile)
        context.load_verify_locations(cafile=crlfile)
        if context.cert_store_stats().get("crl",0)<1:raise ValueError("Current issuer CRL required")
        context.verify_flags |= ssl.VERIFY_CRL_CHECK_LEAF | ssl.VERIFY_X509_STRICT
        context.verify_mode = ssl.CERT_REQUIRED

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def reply(self, status, payload):
            body = json.dumps(payload).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(body)
            self.close_connection = True

        def do_POST(self):
            if self.path != "/v1/video/grant":
                return self.reply(404, {"error": "not_found"})
            if self.headers.get("Transfer-Encoding") or self.headers.get("Content-Length", "0") != "0":
                return self.reply(400, {"error": "unexpected_body"})
            try:
                leaf = self.connection.getpeercert(binary_form=True)
                if not leaf:
                    raise PermissionError()
                if issuer_trust is not None:
                    from cryptography import x509
                    issuer_trust.verify_leaf(x509.load_der_x509_certificate(leaf))
                device = identity_lookup(hashlib.sha256(leaf).hexdigest())
                grant = authorization.issue_for_peer(device)
            except PermissionError:
                return self.reply(403, {"error": "denied"})
            except Exception:
                return self.reply(503, {"error": "unavailable"})
            return self.reply(201, grant)

    class Server(ThreadingHTTPServer):
        daemon_threads = True
        allow_reuse_address = True
        address_family=socket.AF_INET6 if ":" in address[0] else socket.AF_INET
        def __init__(self,*args):
            self.slots=threading.BoundedSemaphore(32)
            super().__init__(*args)
        def process_request(self,request,client_address):
            if not self.slots.acquire(blocking=False):self.shutdown_request(request);return
            try:super().process_request(request,client_address)
            except BaseException:self.slots.release();raise
        def process_request_thread(self,request,client_address):
            try:super().process_request_thread(request,client_address)
            finally:self.slots.release()
        def handle_error(self,request,client_address):
            logging.warning("Video grant request terminated")
        def get_request(self):
            sock, addr = self.socket.accept()
            sock.settimeout(5)
            try:
                current=issuer_trust.context(server=True,certfile=certfile,keyfile=keyfile) if issuer_trust is not None else context
                return current.wrap_socket(sock, server_side=True), addr
            except Exception:
                sock.close()
                raise

    return Server(address, Handler)
