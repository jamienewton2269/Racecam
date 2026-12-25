"""Video publish grants. Caller must authenticate and authorize device via mTLS.
This module does not terminate TLS or configure SRT encryption.
"""
import hashlib
import secrets
import sqlite3
import time
import re
from contextlib import closing

class GrantStore:
    def __init__(self, database, ttl=300, clock=time.time):
        if not 1 <= ttl <= 300:
            raise ValueError("invalid grant lifetime")
        self.database, self.ttl, self.clock = database, ttl, clock
        with closing(self.connect()) as db, db:
            db.execute("""CREATE TABLE IF NOT EXISTS video_grants (
                digest TEXT PRIMARY KEY, device TEXT NOT NULL,
                path TEXT NOT NULL, expires INTEGER NOT NULL)""")
            db.execute("CREATE INDEX IF NOT EXISTS video_grants_device ON video_grants(device)")
            db.execute("CREATE TABLE IF NOT EXISTS video_revoked (device TEXT PRIMARY KEY)")

    def connect(self):
        return sqlite3.connect(self.database, timeout=5)

    @staticmethod
    def digest(token):
        return hashlib.sha256(token.encode("ascii")).hexdigest()

    def issue(self, device, path, *, not_after=None):
        """Only call after verified certificate and authoritative path assignment."""
        if not isinstance(device, str) or not 1 <= len(device) <= 256:
            raise ValueError("invalid device")
        if not isinstance(path, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", path):
            raise ValueError("invalid path")
        token = secrets.token_urlsafe(32)
        now = int(self.clock())
        if not_after is not None and (type(not_after) is not int or not_after<=now):
            raise PermissionError("Authorization lease expired")
        expires=min(now+self.ttl,not_after) if not_after is not None else now+self.ttl
        with closing(self.connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            if db.execute("SELECT 1 FROM video_revoked WHERE device=?", (device,)).fetchone():
                raise PermissionError("revoked device")
            db.execute("DELETE FROM video_grants WHERE expires<=?", (now,))
            db.execute("INSERT INTO video_grants VALUES (?,?,?,?)",
                       (self.digest(token), device, path, expires))
        return {"credential": token, "path": path, "expires": expires}

    def authorized_device(self, token, path, action, protocol):
        if action != "publish" or protocol != "srt":
            return False
        if not isinstance(token, str) or not re.fullmatch(r"[A-Za-z0-9_-]{43}", token):
            return False
        with closing(self.connect()) as db:
            row = db.execute("""SELECT g.device FROM video_grants g
                WHERE digest=? AND path=? AND expires>?
                AND NOT EXISTS (SELECT 1 FROM video_revoked r WHERE r.device=g.device)""",
                (self.digest(token), path, int(self.clock()))).fetchone()
            return row[0] if row else None

    def authorize(self, token, path, action, protocol):
        return bool(self.authorized_device(token, path, action, protocol))

    def revoke(self, device):
        """Reject future grants and connections; active disconnect is separate."""
        with closing(self.connect()) as db, db:
            db.execute("BEGIN IMMEDIATE")
            db.execute("INSERT OR IGNORE INTO video_revoked VALUES (?)", (device,))
            db.execute("DELETE FROM video_grants WHERE device=?", (device,))
