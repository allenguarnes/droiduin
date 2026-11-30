"""Test DNS servers on 127.0.0.1 for tests/framework/dns.sh: a plain one (UDP and TCP) and,
with a certificate, a DNS over TLS one (RFC 7858). Nothing is forwarded anywhere.

Arguments: <port file> <plain zone> [<cert.pem> <key.pem> <tls zone>]. A zone is
"name=address,..." (IPv4 or IPv6 addresses; a name may repeat), or "name>target" (an alias:
a CNAME record, then the target's addresses). The port file gets
"plain <port>" and "tls <port>" lines once both listen. Each query logs one line:
"<plain|tls> <name> <type number> @<seconds since start>" (tls adds
"sni=<server name|->").

Answers: a name of the zone gets its addresses of the type asked (A or AAAA; NOERROR without
records for other types), any other name NXDOMAIN.
"""

import ipaddress
import os
import socket
import ssl
import struct
import sys
import threading
import time

START = time.monotonic()


def log(line):
    print(f"{line} @{time.monotonic() - START:.2f}", flush=True)


def zone(text):
    out = {}
    for entry in filter(None, text.split(",")):
        if ">" in entry:
            name, target = entry.split(">")
            out.setdefault(name.lower(), []).append(target.lower())
            continue
        name, address = entry.split("=")
        out.setdefault(name.lower(), []).append(ipaddress.ip_address(address))
    return out


def encode(name):
    return b"".join(bytes([len(l)]) + l.encode("ascii") for l in name.split(".")) + b"\0"


def question(msg):
    """The query's name (lower case), type, and where its question ends."""
    at, labels = 12, []
    while msg[at]:
        n = msg[at]
        labels.append(msg[at + 1 : at + 1 + n].decode("ascii").lower())
        at += 1 + n
    qtype = struct.unpack("!H", msg[at + 1 : at + 3])[0]
    return ".".join(labels), qtype, at + 5


def answer(msg, records):
    name, qtype, end = question(msg)
    found = records.get(name)
    rcode = 0 if found is not None else 3
    flags = 0x8180 | (msg[2] & 0x01) << 8 | rcode
    body = msg[12:end]
    count = 0
    owner = b"\xc0\x0c"
    # An alias first: its CNAME record, then its target's addresses under the target's name.
    aliases = [t for t in found or [] if isinstance(t, str)]
    if aliases:
        target = encode(aliases[0])
        body += owner + struct.pack("!HHIH", 5, 1, 60, len(target)) + target
        count += 1
        owner, found = target, records.get(aliases[0], [])
    for ip in found or []:
        if isinstance(ip, str) or (ip.version, qtype) not in ((4, 1), (6, 28)):
            continue
        body += owner + struct.pack("!HHIH", qtype, 1, 60, len(ip.packed)) + ip.packed
        count += 1
    head = msg[:2] + struct.pack("!HHHHH", flags, 1, count, 0, 0)
    return head + body, name, qtype


def read_exact(conn, n):
    buf = b""
    while len(buf) < n:
        chunk = conn.recv(n - len(buf))
        if not chunk:
            return None
        buf += chunk
    return buf


def serve_stream(conn, records, label):
    with conn:
        while True:
            head = read_exact(conn, 2)
            if head is None:
                return
            msg = read_exact(conn, struct.unpack("!H", head)[0])
            if msg is None:
                return
            reply, name, qtype = answer(msg, records)
            log(f"{label} {name} {qtype}")
            conn.sendall(struct.pack("!H", len(reply)) + reply)


def udp_loop(sock, records):
    while True:
        msg, peer = sock.recvfrom(4096)
        reply, name, qtype = answer(msg, records)
        log(f"plain {name} {qtype}")
        sock.sendto(reply, peer)


def tcp_loop(listener, records, context=None):
    while True:
        conn, _ = listener.accept()
        if context is None:
            threading.Thread(target=serve_stream, args=(conn, records, "plain"), daemon=True).start()
            continue

        def tls(conn=conn):
            try:
                wrapped = context.wrap_socket(conn, server_side=True)
            except (ssl.SSLError, OSError) as e:
                log(f"tls handshake failed: {e.__class__.__name__}")
                return
            sni = getattr(wrapped, "sni", None) or "-"
            serve_stream(wrapped, records, f"tls sni={sni}")

        threading.Thread(target=tls, daemon=True).start()


def main():
    port_file, plain = sys.argv[1], zone(sys.argv[2])
    udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    udp.bind(("127.0.0.1", 0))
    port = udp.getsockname()[1]
    tcp = socket.socket()
    tcp.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    tcp.bind(("127.0.0.1", port))
    tcp.listen(16)
    lines = [f"plain {port}"]
    threading.Thread(target=udp_loop, args=(udp, plain), daemon=True).start()
    threading.Thread(target=tcp_loop, args=(tcp, plain), daemon=True).start()
    if len(sys.argv) > 3:
        cert, key, records = sys.argv[3], sys.argv[4], zone(sys.argv[5])
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)

        def remember(conn, name, _):
            conn.sni = name

        context.sni_callback = remember
        dot = socket.socket()
        dot.bind(("127.0.0.1", 0))
        dot.listen(16)
        lines.append(f"tls {dot.getsockname()[1]}")
        threading.Thread(target=tcp_loop, args=(dot, records, context), daemon=True).start()
    with open(port_file + ".tmp", "w") as f:
        f.write("\n".join(lines) + "\n")
    os.rename(port_file + ".tmp", port_file)
    threading.Event().wait()


main()
