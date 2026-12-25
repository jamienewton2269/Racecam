"""Dedicated loopback MediaMTX control API credential; never a publish grant."""
import hmac,ipaddress,re,secrets
CONTROL_USER="racecam-control"
class ControlPolicy:
    def __init__(self,secret):
        if not isinstance(secret,str) or not re.fullmatch(r"[A-Za-z0-9_-]{43}",secret):
            raise ValueError("Generated 32-byte control credential required")
        self._secret=secret
    @staticmethod
    def generate():return secrets.token_urlsafe(32)
    def __call__(self,request):
        if not isinstance(request,dict) or request.get("action")!="api":return False
        try:
            if not ipaddress.ip_address(request.get("ip")).is_loopback:return False
        except (ValueError,TypeError):return False
        supplied=request.get("password")
        return (request.get("user")==CONTROL_USER and isinstance(supplied,str)
            and bool(re.fullmatch(r"[A-Za-z0-9_-]{43}",supplied))
            and hmac.compare_digest(supplied,self._secret))
