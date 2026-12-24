"""Dedicated local callback; never expose through public reverse proxy."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

def build_callback(authorization, port=8790, read_policy=None,control_policy=None):
    class Handler(BaseHTTPRequestHandler):
        def setup(self):
            self.request.settimeout(3)
            super().setup()

        def log_message(self, *args):
            pass

        def reply(self, status):
            self.send_response(status)
            self.send_header("Content-Length", "0")
            self.send_header("Connection", "close")
            self.end_headers()
            self.close_connection = True

        def do_POST(self):
            if self.path != "/api/mediamtx/auth":
                return self.reply(404)
            try:
                if self.headers.get("Transfer-Encoding"):
                    return self.reply(400)
                n = int(self.headers.get("Content-Length", "0"))
                if not 0 < n <= 8192:
                    return self.reply(400)
                request = json.loads(self.rfile.read(n))
            except (ValueError, OSError):
                return self.reply(400)
            try:
                if isinstance(request, dict) and request.get('action') == 'read':
                    allowed = read_policy is not None and read_policy(request)
                elif isinstance(request,dict) and request.get('action') == 'api':
                    allowed = control_policy is not None and control_policy(request)
                else:
                    allowed = authorization.authorize_publish(request)
            except Exception:
                return self.reply(503)
            return self.reply(200 if allowed else 403)

    return ThreadingHTTPServer(("127.0.0.1", port), Handler)
