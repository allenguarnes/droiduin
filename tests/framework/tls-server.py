"""A TLS server on 127.0.0.1 for tests/framework/tls.sh that offers h2 and http/1.1 through
ALPN, as web and API servers do. Arguments: <port file> <cert.pem> <key.pem>.

Each connection logs one line, "tls sni=<server name|-> alpn=<protocol|->", then answers one
request: over h2 with a minimal HTTP/2 exchange (the server's SETTINGS, ACKs of the client's,
and per request stream a ":status 200" HEADERS frame and a DATA frame; requests are not
decoded), over anything else as HTTP/1.1. The body is "proto=<protocol the server speaks>".
"""

import os
import socket
import ssl
import struct
import sys
import threading

PREFACE = b"PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"
DATA, HEADERS, SETTINGS, PING, GOAWAY = 0, 1, 4, 6, 7
END_STREAM, ACK, END_HEADERS = 0x1, 0x1, 0x4


def log(line):
    print(line, flush=True)


def read_exact(conn, n):
    buf = b""
    while len(buf) < n:
        chunk = conn.recv(n - len(buf))
        if not chunk:
            raise EOFError
        buf += chunk
    return buf


def frame(kind, flags, stream, payload=b""):
    return struct.pack(">I", len(payload))[1:] + bytes([kind, flags]) + struct.pack(
        ">I", stream) + payload


def serve_h2(conn):
    if read_exact(conn, len(PREFACE)) != PREFACE:
        return
    conn.sendall(frame(SETTINGS, 0, 0))
    body = b"proto=h2"
    while True:
        head = read_exact(conn, 9)
        length = int.from_bytes(head[:3], "big")
        kind, flags = head[3], head[4]
        stream = int.from_bytes(head[5:9], "big") & 0x7FFFFFFF
        payload = read_exact(conn, length)
        if kind == SETTINGS and not flags & ACK:
            conn.sendall(frame(SETTINGS, ACK, 0))
        elif kind == PING and not flags & ACK:
            conn.sendall(frame(PING, ACK, 0, payload))
        elif kind == HEADERS:
            # 0x88: ":status 200" from HPACK's static table.
            conn.sendall(frame(HEADERS, END_HEADERS, stream, b"\x88") +
                         frame(DATA, END_STREAM, stream, body))
        elif kind == GOAWAY:
            return


def serve_http1(conn):
    request = b""
    while b"\r\n\r\n" not in request:
        chunk = conn.recv(4096)
        if not chunk:
            return
        request += chunk
    body = b"proto=http/1.1"
    conn.sendall(b"HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: %d\r\n"
                 b"Connection: close\r\n\r\n%s" % (len(body), body))


def handle(raw, context):
    names = {}

    def sni(sock, name, ctx):
        names["sni"] = name

    context.sni_callback = sni
    try:
        with context.wrap_socket(raw, server_side=True) as conn:
            protocol = conn.selected_alpn_protocol()
            log("tls sni=%s alpn=%s" % (names.get("sni") or "-", protocol or "-"))
            (serve_h2 if protocol == "h2" else serve_http1)(conn)
    except (OSError, EOFError, ssl.SSLError) as e:
        log("tls error %s" % e)


def main():
    port_file, cert, key = sys.argv[1:4]
    server = socket.create_server(("127.0.0.1", 0))
    with open(port_file + ".tmp", "w") as f:
        f.write(str(server.getsockname()[1]))
    os.rename(port_file + ".tmp", port_file)
    while True:
        raw, _ = server.accept()
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.load_cert_chain(cert, key)
        context.set_alpn_protocols(["h2", "http/1.1"])
        threading.Thread(target=handle, args=(raw, context), daemon=True).start()


if __name__ == "__main__":
    main()
