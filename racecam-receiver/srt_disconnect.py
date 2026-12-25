"""Local MediaMTX SRT publisher disconnect, after authoritative grant revocation."""
import base64,hmac,json,re,time,uuid
from control_policy import CONTROL_USER,ControlPolicy
import urllib.request,urllib.error
from urllib.parse import urlencode

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,req,fp,code,msg,headers,newurl):return None

class LocalSRTControl:
    def __init__(self,port,control_secret):
        if type(port)!=int or not 1<=port<=65535:raise ValueError("Explicit loopback control port required")
        ControlPolicy(control_secret) # validate distinct control credential shape
        self._authorization="Basic "+base64.b64encode((CONTROL_USER+":"+control_secret).encode("ascii")).decode("ascii")
        self.port=port
        self.base=f"http://127.0.0.1:{port}"
        self.opener=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())
    def request(self,method,path):
        req=urllib.request.Request(self.base+path,method=method,headers={"Authorization":self._authorization})
        with self.opener.open(req,timeout=3) as res:
            body=res.read(1024*1024+1)
        if len(body)>1024*1024:raise ValueError("Control response too large")
        return json.loads(body) if body else {}
    def verify_receiver(self,callback_url,expected_paths):
        """Refuse grants until the actual receiver proves the expected secure configuration."""
        cfg=self.request("GET","/v3/config/global/get")
        if (cfg.get("authMethod")!="http" or cfg.get("authHTTPAddress")!=callback_url
            or cfg.get("authHTTPExclude") not in ([],None) or cfg.get("api") is not True
            or cfg.get("apiAddress")!=f"127.0.0.1:{self.port}" or cfg.get("srt") is not True):
            raise ValueError("Receiver authentication/control configuration differs")
        for path,settings in expected_paths.items():
            if not re.fullmatch(r"[A-Za-z0-9_-]{1,128}",path):raise ValueError("Invalid exact path")
            actual=self.request("GET","/v3/config/paths/get/"+path)
            phrase=actual.get("srtPublishPassphrase")
            if (actual.get("source")!="publisher" or actual.get("overridePublisher") is not False
                or not isinstance(phrase,str) or not hmac.compare_digest(phrase,settings["srtPublishPassphrase"])):
                raise ValueError("Receiver encrypted path configuration differs")
        return True
    def publishing(self):
        candidates={}
        for page in range(100):
            result=self.request("GET","/v3/srt/conns/list?"+urlencode({"page":page,"itemsPerPage":100}))
            if not isinstance(result,dict) or not isinstance(result.get("items"),list):raise ValueError("Invalid SRT connection list")
            for item in result["items"]:
                if not isinstance(item,dict):raise ValueError("Invalid SRT connection")
                if item.get("state")=="publish":
                    path=item.get("path")
                    if not isinstance(path,str):raise ValueError("Invalid publication path")
                    identifier=str(uuid.UUID(item["id"]))
                    candidates.setdefault(path,[]).append(identifier)
            pages=result.get("pageCount")
            if type(pages) is not int or pages<0 or pages>100:raise ValueError("Invalid connection pagination")
            if page+1>=pages:return {p:list(dict.fromkeys(ids)) for p,ids in candidates.items()}
        raise ValueError("Exceeded connection page bound")
    def publishers(self,path):
        if not isinstance(path,str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,128}",path):raise ValueError("Exact assigned path required")
        return self.publishing().get(path,[])
    def disconnect(self,path):
        # Repeat after a short grace period to catch an in-flight authorization.
        kicked=set()
        for _ in range(4):
            before=self.publishers(path)
            for conn in before:
                try:self.request("POST","/v3/srt/conns/kick/"+conn)
                except urllib.error.HTTPError as e:
                    if e.code!=404:raise
                kicked.add(conn)
            time.sleep(.4)
            if not self.publishers(path):
                time.sleep(.4)
                if not self.publishers(path):return {"disconnected":len(kicked),"quiescent":True}
        raise RuntimeError("Publisher still present; retry enforcement")

def revoke_assigned_device(grants,assignment_lookup,verified_device,control):
    """Trusted authorization/registry caller only; no public revoke endpoint."""
    if not isinstance(verified_device,str) or not verified_device:raise ValueError("Verified device required")
    # Record durable revocation even if assignment lookup or active disconnect fails.
    # The trusted manager must retain the last assigned path until enforcement.
    grants.revoke(verified_device)
    path=assignment_lookup(verified_device)
    if not isinstance(path,str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,128}",path):raise PermissionError("Device revoked; authoritative last assigned path required")
    result=control.disconnect(path)
    if not result.get("quiescent"):raise RuntimeError("Revocation disconnect not verified")
    return {"revoked":True,**result}
