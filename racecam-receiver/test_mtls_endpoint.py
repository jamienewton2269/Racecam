import hashlib
import http.client
import json
import ssl
import subprocess
import tempfile
import threading
import unittest
from pathlib import Path
from mtls_endpoint import build_server
from session_credentials import GrantStore
from video_authorization import VideoAuthorization

class MutualTLSTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        def openssl(*args):
            subprocess.run(["openssl", *args], cwd=cls.root, check=True,
                           stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        (cls.root / "index").touch()
        (cls.root / "serial").write_text("1000\n")
        (cls.root / "newcerts").mkdir()
        (cls.root / "ca.cnf").write_text("""[ca]
default_ca=local
[local]
database=index
serial=serial
new_certs_dir=newcerts
certificate=ca.pem
private_key=ca.key
default_md=sha256
default_days=2
default_crl_days=2
policy=policy
[policy]
commonName=supplied
[server]
subjectAltName=DNS:localhost
extendedKeyUsage=serverAuth
basicConstraints=critical,CA:FALSE
keyUsage=critical,digitalSignature,keyEncipherment
subjectKeyIdentifier=hash
authorityKeyIdentifier=keyid,issuer
[client]
extendedKeyUsage=clientAuth
basicConstraints=critical,CA:FALSE
keyUsage=critical,digitalSignature
subjectKeyIdentifier=hash
authorityKeyIdentifier=keyid,issuer
""")
        openssl("req","-x509","-newkey","rsa:2048","-nodes","-days","2",
                "-subj","/CN=Disposable RaceCam Test CA","-keyout","ca.key",
                "-out","ca.pem","-addext","basicConstraints=critical,CA:TRUE",
                "-addext","keyUsage=critical,keyCertSign,cRLSign")
        for name, role in (("localhost","server"),("camera","client"),
                           ("unknown","client"),("revoked","client")):
            openssl("req","-new","-newkey","rsa:2048","-nodes","-subj","/CN="+name,
                    "-keyout",name+".key","-out",name+".csr")
            openssl("ca","-batch","-config","ca.cnf","-extensions",role,
                    "-in",name+".csr","-out",name+".pem","-notext")
        openssl("ca","-config","ca.cnf","-revoke","revoked.pem")
        openssl("ca","-config","ca.cnf","-gencrl","-out","crl.pem")
        fingerprint = hashlib.sha256(ssl.PEM_cert_to_DER_cert(
            (cls.root / "camera.pem").read_text())).hexdigest()
        grants = GrantStore(cls.root / "grants.sqlite")
        auth = VideoAuthorization(grants, {"camera":"camera-a"}.get)
        cls.server = build_server(("127.0.0.1",0),
            str(cls.root/"localhost.pem"),str(cls.root/"localhost.key"),
            str(cls.root/"ca.pem"),str(cls.root/"crl.pem"),auth,
            {fingerprint:"camera"}.get)
        cls.addClassCleanup(cls.server.server_close)
        thread = threading.Thread(target=cls.server.serve_forever,daemon=True)
        thread.start()
        cls.addClassCleanup(thread.join,5)
        cls.addClassCleanup(cls.server.shutdown)

    def request(self, name=None, host="localhost"):
        context = ssl.create_default_context(cafile=str(self.root/"ca.pem"))
        if name:
            context.load_cert_chain(str(self.root/(name+".pem")),
                                    str(self.root/(name+".key")))
        conn = http.client.HTTPSConnection(host,self.server.server_port,
                                           context=context,timeout=5)
        try:
            conn.request("POST","/v1/video/grant",body=b"")
            response=conn.getresponse()
            return response.status,json.loads(response.read())
        finally:
            conn.close()

    def test_registered_camera(self):
        status,body=self.request("camera")
        self.assertEqual(status,201)
        self.assertEqual(body["path"],"camera-a")
        self.assertEqual(len(body["credential"]),43)

    def test_unregistered_certificate(self):
        self.assertEqual(self.request("unknown")[0],403)

    def test_missing_certificate(self):
        with self.assertRaises((ssl.SSLError, ConnectionError)):
            self.request()

    def test_revoked_certificate(self):
        with self.assertRaises((ssl.SSLError, ConnectionError)):
            self.request("revoked")

    def test_wrong_hostname(self):
        with self.assertRaises(ssl.SSLCertVerificationError):
            self.request("camera",host="127.0.0.1")
