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
  POST android.clients.google.com/checkin    a device registration (CheckinResponse: an Android
                                             ID), once the file "checkin" exists beside the
                                             log; until then 404
  POST android.clients.google.com/c2dm/register3
                                             a push registration token for the app
  anything else                              404

Google's push server, mtalk.google.com, is on port 5228 (MCS, as microG's McsService speaks it:
a version byte, then tag, length and protobuf): it accepts any login, answers heartbeats, and
sends the message in the file "push" beside the log ("<package> <text>"), which it removes.
It logs "mcs login <device id>", "mcs ping", "mcs ack" (the client's acknowledgement of
messages) and "mcs closed".

Every request is logged as "<method> <host><path>" (no query, no bodies: no tokens) to the
log file given as the third argument.

Usage: python3 -I google-fake.py <cert.pem> <key.pem> <log>
"""

import base64
import gzip
import http.server
import os
import socket
import ssl
import struct
import subprocess
import sys
import threading
import time
import urllib.parse

CERT, KEY, LOG = sys.argv[1:4]
CHECKIN, PUSH = (os.path.join(os.path.dirname(LOG), f) for f in ("checkin", "push"))
ANDROID_ID, SECURITY_TOKEN = 0x1234567890ABCDE, 0x7654321
FAKE_AUTH = "ya29.droiduin-fake-auth-token"


def log(line):
    with open(LOG, "a") as f:
        f.write(line + "\n")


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
    if wire == 1:
        return key + struct.pack("<Q", payload)
    return key + varint(len(payload)) + payload


def license_response(code, signed, signature):
    v1 = field(1, 0, code) + field(2, 2, signed.encode()) + field(3, 2, signature.encode())
    # GoogleApiResponse { payload = 1 { licenseV1Response = 76 } }
    return field(1, 2, field(76, 2, v1))


def checkin_response():
    return (field(1, 0, 1) + field(3, 0, int(time.time() * 1000))
            + field(7, 1, ANDROID_ID) + field(8, 1, SECURITY_TOKEN))


def strings(message):
    """The length-delimited fields of a protobuf message, by number (the last of each)."""
    out, at = {}, 0

    def number():
        nonlocal at
        n = shift = 0
        while True:
            b = message[at]
            at += 1
            n |= (b & 0x7F) << shift
            shift += 7
            if not b & 0x80:
                return n

    while at < len(message):
        key = number()
        if key & 7 == 2:
            size = number()
            out[key >> 3] = message[at:at + size]
            at += size
        else:
            number()
    return out


# MCS message tags.
PING, PING_ACK, LOGIN, LOGIN_RESPONSE, IQ, DATA = 0, 1, 2, 3, 7, 8


def mcs_message(package, text):
    """DataMessageStanza: id, from, category, app data, persistent id, sent."""
    data = field(1, 2, b"text") + field(2, 2, text.encode())
    return (field(2, 2, b"m1") + field(3, 2, b"123456789") + field(5, 2, package.encode())
            + field(7, 2, data) + field(9, 2, b"0:droiduin-fake%1")
            + field(18, 0, int(time.time())))


def mcs_client(conn):
    def exact(n):
        data = b""
        while len(data) < n:
            chunk = conn.recv(n - len(data))
            if not chunk:
                raise EOFError
            data += chunk
        return data

    def send(tag, message):
        conn.sendall(bytes([tag]) + varint(len(message)) + message)

    try:
        exact(1)
        conn.sendall(bytes([41]))
        while True:
            # Between messages: what the test wants sent.
            conn.settimeout(0.2)
            try:
                tag = exact(1)[0]
            except TimeoutError:
                if os.path.exists(PUSH):
                    with open(PUSH) as f:
                        package, text = f.read().split()
                    os.remove(PUSH)
                    send(DATA, mcs_message(package, text))
                continue
            conn.settimeout(10)
            size = shift = 0
            while True:
                b = exact(1)[0]
                size |= (b & 0x7F) << shift
                shift += 7
                if not b & 0x80:
                    break
            message = exact(size)
            if tag == LOGIN:
                log(f"mcs login {strings(message)[6].decode()}")
                send(LOGIN_RESPONSE, field(1, 2, b"droiduin"))
            elif tag == PING:
                log("mcs ping")
                send(PING_ACK, b"")
            elif tag == IQ:
                log("mcs ack")
    except (EOFError, OSError):
        log("mcs closed")
    finally:
        conn.close()


def mcs_server():
    listener = socket.create_server(("127.0.0.1", 5228))

    def accept(conn):
        try:
            conn = context.wrap_socket(conn, server_side=True)
        except OSError as e:
            log(f"mcs handshake failed: {e.__class__.__name__}")
            return
        mcs_client(conn)

    def serve():
        while True:
            threading.Thread(target=accept, args=(listener.accept()[0],), daemon=True).start()

    threading.Thread(target=serve, daemon=True).start()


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
        log(f"{self.command} {host}{path}")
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
        elif (host, path) == ("android.clients.google.com", "/checkin") and os.path.exists(CHECKIN):
            self.reply(200, gzip.compress(checkin_response()), "application/x-protobuffer")
        elif (host, path) == ("android.clients.google.com", "/c2dm/register3"):
            self.reply(200, b"token=droiduin-fake-push-token\n")
        else:
            self.reply(404, b"not faked\n")


context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
context.load_cert_chain(CERT, KEY)
context.set_alpn_protocols(["http/1.1"])
mcs_server()
server = http.server.ThreadingHTTPServer(("127.0.0.1", 443), Handler)
server.socket = context.wrap_socket(server.socket, server_side=True)
log("ready")
server.serve_forever()
