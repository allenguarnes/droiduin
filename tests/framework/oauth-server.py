"""The sign-in server of tests/framework/oauth.sh, on 127.0.0.1 only: `oauth-server.py
<port file>` writes the port it listens on to <port file>, then answers
GET /authorize?redirect_uri=<uri>&state=<s> with a redirect to
<uri>?code=c0de-42&state=<s>, as an OAuth authorization endpoint does after the user signs
in, and prints `authorize state=<s>` for each one."""

import http.server
import sys
import urllib.parse


class Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        url = urllib.parse.urlsplit(self.path)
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

    def log_message(self, *args):
        pass


server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
with open(sys.argv[1], "w") as f:
    f.write(str(server.server_address[1]))
server.serve_forever()
