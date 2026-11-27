"""The sign-in server of tests/framework/oauth.sh, on 127.0.0.1 only: `oauth-server.py
<port file> <links dir>` writes the port it listens on to <port file>, then answers
GET /authorize?redirect_uri=<uri>&state=<s> with a redirect to
<uri>?code=c0de-42&state=<s>, as an OAuth authorization endpoint does after the user signs
in, and prints `authorize state=<s>` for each one. It also stands in for the sites of the
App Links test: GET /assetlinks/<host> answers <links dir>/<host>.json (read at each
request), a 503 when <links dir>/<host>.down exists instead, else a 404, and prints
`assetlinks <host> <status>`."""

import http.server
import os
import sys
import urllib.parse

LINKS = sys.argv[2]


class Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        url = urllib.parse.urlsplit(self.path)
        if url.path.startswith("/assetlinks/"):
            self.asset_links(url.path[len("/assetlinks/"):])
            return
        query = urllib.parse.parse_qs(url.query)
        if url.path != "/authorize" or "redirect_uri" not in query:
            self.send_error(404)
            return
        state = query.get("state", [""])[0]
        print(f"authorize state={state}", flush=True)
        location = query["redirect_uri"][0] + "?" + urllib.parse.urlencode(
            {"code": "c0de-42", "state": state})
        self.send_response(302)
        self.send_header("Location", location)
        self.end_headers()

    def asset_links(self, host):
        base = os.path.join(LINKS, os.path.basename(host))
        body = None
        if os.path.exists(base + ".json"):
            with open(base + ".json", "rb") as f:
                body = f.read()
            status = 200
        else:
            status = 503 if os.path.exists(base + ".down") else 404
        print(f"assetlinks {host} {status}", flush=True)
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body or b"")))
        self.end_headers()
        if body:
            self.wfile.write(body)

    def log_message(self, *args):
        pass


server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
with open(sys.argv[1], "w") as f:
    f.write(str(server.server_address[1]))
server.serve_forever()
