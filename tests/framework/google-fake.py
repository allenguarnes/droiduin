"""Fake Google endpoints for tests/framework/microg-run.sh, served on 127.0.0.1:443 inside the
test's network namespace (no other interface; the test points Google's host names at the
loopback in its own /etc/hosts and trusts the test CA in its own JDK trust store). Nothing
here is reachable from outside the namespace, and nothing ever talks to Google.

  POST android.googleapis.com/auth           microG's AuthRequest: "Auth=" a fake token
  GET  play-fe.googleapis.com/fdfe/apps/checkLicense
                                             LVL v1: LICENSED (0) for nonces ending in 1,
                                             NOT_LICENSED (1) otherwise, as the
                                             GoogleApiResponse protobuf microG decodes
  GET  accounts.google.com/EmbeddedSetup     a sign-in page calling the WebView's "mm" bridge
  anything else                              404

Every request is logged as "<method> <host><path>" (no query, no bodies: no tokens) to the
log file given as the third argument.

Usage: python3 -I google-fake.py <cert.pem> <key.pem> <log>
"""

import base64
import http.server
import ssl
import subprocess
import sys
import time
import urllib.parse

CERT, KEY, LOG = sys.argv[1:4]
FAKE_AUTH = "ya29.droiduin-fake-auth-token"


def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def field(number, wire, payload):
    key = varint((number << 3) | wire)
    if wire == 0:
        return key + varint(payload)
    return key + varint(len(payload)) + payload


def license_response(code, signed, signature):
    v1 = field(1, 0, code) + field(2, 2, signed.encode()) + field(3, 2, signature.encode())
    # GoogleApiResponse { payload = 1 { licenseV1Response = 76 } }
    return field(1, 2, field(76, 2, v1))


EMBEDDED_SETUP = b"""<!doctype html>
<html><head><title>Fake sign-in</title></head>
<body><p>Droiduin test sign-in (not Google)</p>
<script>
document.cookie = "oauth_token=droiduin-fake-oauth; path=/; secure";
if (window.mm) {
    mm.log("droiduin fake EmbeddedSetup");
    mm.setAccountIdentifier("droiduin.test@example.com");
    mm.closeView();
}
</script></body></html>
"""


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def record(self):
        host = (self.headers.get("Host") or "").split(":")[0]
        path = urllib.parse.urlsplit(self.path).path
        with open(LOG, "a") as f:
            f.write(f"{self.command} {host}{path}\n")
        return host, path

    def reply(self, status, body, kind="text/plain"):
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        host, path = self.record()
        query = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
        if host == "play-fe.googleapis.com" and path == "/fdfe/apps/checkLicense":
            nonce = query.get("nnc", ["0"])[0]
            package = query.get("pkgn", [""])[0]
            version = query.get("vc", ["0"])[0]
            code = 0 if nonce.endswith("1") else 1
            signed = f"{code}|{nonce}|{package}|{version}|ANlOHQOShF3uJUwv3Ql+fbsgEG9FD35Hag==|{int(time.time() * 1000)}"
            signature = subprocess.run(
                ["openssl", "dgst", "-sha1", "-sign", KEY],
                input=signed.encode(), capture_output=True, check=True).stdout
            body = license_response(code, signed, base64.b64encode(signature).decode())
            self.reply(200, body, "application/x-protobuf")
        elif host == "accounts.google.com" and path == "/EmbeddedSetup":
            self.reply(200, EMBEDDED_SETUP, "text/html; charset=utf-8")
        else:
            self.reply(404, b"not faked\n")

    def do_POST(self):
        host, path = self.record()
        length = int(self.headers.get("Content-Length") or 0)
        self.rfile.read(length)
        if host == "android.googleapis.com" and path == "/auth":
            expiry = int(time.time()) + 3600
            body = (f"Auth={FAKE_AUTH}\nExpiry={expiry}\nissueAdvice=auto\n"
                    "Token=aas_et/droiduin-fake-master-token\n"
                    "Email=droiduin.test@example.com\nservices=android,googleplay\n"
                    "SID=fake-sid\nLSID=fake-lsid\nfirstName=Droiduin\nlastName=Test\n")
            self.reply(200, body.encode())
        else:
            self.reply(404, b"not faked\n")


context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
context.load_cert_chain(CERT, KEY)
context.set_alpn_protocols(["http/1.1"])
server = http.server.ThreadingHTTPServer(("127.0.0.1", 443), Handler)
server.socket = context.wrap_socket(server.socket, server_side=True)
with open(LOG, "a") as f:
    f.write("ready\n")
server.serve_forever()
