"""Optional OBS read policy for a trusted isolated playback network.
IP allowlisting is network authorization, not certificate authentication.
Never enable on a shared or publicly accessible playback network.
"""
import ipaddress
import re

class OBSReadPolicy:
    def __init__(self, addresses, paths):
        self.addresses = frozenset(ipaddress.ip_address(a) for a in addresses)
        self.paths = frozenset(paths)
        if not self.addresses or not self.paths:
            raise ValueError("explicit OBS addresses and paths required")
        if any(a.is_unspecified or a.is_multicast for a in self.addresses):
            raise ValueError("invalid OBS address")
        if any(not isinstance(p, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,128}", p) for p in self.paths):
            raise ValueError("invalid OBS path")

    def __call__(self, request):
        if not isinstance(request, dict):
            return False
        if request.get("action") != "read" or request.get("protocol") != "rtsp":
            return False
        try:
            address = ipaddress.ip_address(request.get("ip"))
            path = request.get("path")
            return isinstance(path, str) and path in self.paths and address in self.addresses
        except (ValueError, TypeError):
            return False
