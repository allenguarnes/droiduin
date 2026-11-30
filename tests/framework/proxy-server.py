"""Test proxies on 127.0.0.1 for tests/framework/proxy.sh: a SOCKS5 server and an HTTP
proxy. Neither forwards anything anywhere: each plays the destination itself.

Arguments: <port file> <socks user> <socks password>. The port file gets "socks <port>",
"http <port>" and "slow <port>" lines once all listen ("slow": the SOCKS server answering
the greeting a second late, logging "socks injected <bytes>" and closing when bytes other
than the client's followed it meanwhile). Logged, one line each:
- SOCKS: "socks connect <host>:<port> user=<user|->" for a CONNECT it accepts (it answers
  success and sends "hello <host>:<port>\\n" as the destination), "socks auth failed <user>"
  for a wrong login (RFC 1929 failure), "socks no method" when the client offers no method
  the server takes (user name and password only).
- HTTP: "http <method> <target>" for each request; it answers 200 with the body
  "proxied <target>".
"""

import os
import socket
import struct
import sys
import threading
import time


def log(line):
    print(line, flush=True)


def read(conn, n):
    data = b""
    while len(data) < n:
        chunk = conn.recv(n - len(data))
        if not chunk:
            raise ConnectionError("closed")
        data += chunk
    return data


def socks(conn, user, password, slow=False):
    with conn:
        version, count = read(conn, 2)
        methods = read(conn, count)
        if slow:
            # Answers a second late; anything that came after the greeting meanwhile was
            # written into the handshake by someone else.
            time.sleep(1)
            conn.setblocking(False)
            try:
                extra = conn.recv(64, socket.MSG_PEEK)
            except BlockingIOError:
                extra = b""
            conn.setblocking(True)
            if extra:
                log(f"socks injected {extra!r}")
                return
        if version != 5 or 2 not in methods:
            conn.sendall(b"\x05\xff")
            log("socks no method")
            return
        conn.sendall(b"\x05\x02")
        _, ulen = read(conn, 2)
        got_user = read(conn, ulen).decode()
        (plen,) = read(conn, 1)
        got_password = read(conn, plen).decode()
        if (got_user, got_password) != (user, password):
            conn.sendall(b"\x01\x01")
            log(f"socks auth failed {got_user}")
            return
        conn.sendall(b"\x01\x00")
        version, command, _, kind = read(conn, 4)
        if kind == 1:
            host = socket.inet_ntop(socket.AF_INET, read(conn, 4))
        elif kind == 4:
            host = "[" + socket.inet_ntop(socket.AF_INET6, read(conn, 16)) + "]"
        else:
            (n,) = read(conn, 1)
            host = read(conn, n).decode()
        (port,) = struct.unpack("!H", read(conn, 2))
        if version != 5 or command != 1:
            conn.sendall(b"\x05\x07\x00\x01" + bytes(6))
            return
        log(f"socks connect {host}:{port} user={got_user}")
        # Bound address 127.0.0.1:1, then the destination's first bytes in the same write.
        conn.sendall(b"\x05\x00\x00\x01\x7f\x00\x00\x01\x00\x01" + f"hello {host}:{port}\n".encode())
        conn.recv(1)


def http(conn):
    with conn:
        data = b""
        while b"\r\n\r\n" not in data:
            chunk = conn.recv(4096)
            if not chunk:
                return
            data += chunk
        method, target = data.split(b"\r\n")[0].decode().split(" ")[:2]
        log(f"http {method} {target}")
        body = f"proxied {target}\n".encode()
        conn.sendall(
            b"HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nConnection: close\r\n"
            + f"Content-Length: {len(body)}\r\n\r\n".encode()
            + body
        )


def serve(listener, handle, *args):
    while True:
        conn, _ = listener.accept()
        threading.Thread(target=handle, args=(conn, *args), daemon=True).start()


def main():
    port_file, user, password = sys.argv[1:4]
    listeners = {}
    for name in ("socks", "http", "slow"):
        s = socket.socket()
        s.bind(("127.0.0.1", 0))
        s.listen(16)
        listeners[name] = s
    threading.Thread(target=serve, args=(listeners["socks"], socks, user, password), daemon=True).start()
    threading.Thread(target=serve, args=(listeners["http"], http), daemon=True).start()
    threading.Thread(
        target=serve, args=(listeners["slow"], socks, user, password, True), daemon=True
    ).start()
    with open(port_file + ".tmp", "w") as f:
        for name, s in listeners.items():
            f.write(f"{name} {s.getsockname()[1]}\n")
    os.rename(port_file + ".tmp", port_file)
    threading.Event().wait()


main()
