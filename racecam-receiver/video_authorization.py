"""Transport-independent authorization adapter.
Only a trusted mTLS endpoint may call issue_for_peer with a verified identity.
The assignment lookup must enforce current manager authorization and revocation.
"""
class VideoAuthorization:
    def __init__(self, grants, assignment_lookup):
        self.grants = grants
        self.assignment_lookup = assignment_lookup

    def issue_for_peer(self, verified_device):
        if not isinstance(verified_device, str) or not verified_device:
            raise PermissionError("verified device required")
        path = self.assignment_lookup(verified_device)
        if not path:
            raise PermissionError("video assignment unavailable")
        return self.grants.issue(verified_device, path)

    def authorize_publish(self, request):
        if not isinstance(request, dict):
            return False
        if request.get("action") != "publish" or request.get("protocol") != "srt":
            return False
        path = request.get("path")
        if not isinstance(path, str):
            return False
        device = self.grants.authorized_device(request.get("password"), path, "publish", "srt")
        return bool(device and self.assignment_lookup(device) == path)
