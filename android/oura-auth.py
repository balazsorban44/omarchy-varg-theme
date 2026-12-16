#!/usr/bin/env python3
"""Link the Varg body-log widget to Oura (OAuth2), without the secret leaving this terminal.

Asks for the Oura app's client id and secret, opens the Oura consent page, catches the
redirect on http://localhost:8765/callback, swaps the code for tokens and hands client
id, secret and refresh token to the phone over adb. Nothing is written to disk and no
token is printed.

usage: oura-auth.py [adb-serial]
"""
import getpass
import http.server
import json
import secrets
import shlex
import subprocess
import sys
import urllib.parse
import urllib.request
import webbrowser

SERIAL = sys.argv[1] if len(sys.argv) > 1 else "192.168.1.60:34655"
REDIRECT = "http://localhost:8765/callback"
SCOPES = "daily heartrate personal"

cid = input("Oura client id: ").strip()
secret = getpass.getpass("Oura client secret (hidden): ").strip()
state = secrets.token_urlsafe(16)
got = {}


class Handler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
        if q.get("state", [""])[0] == state and "code" in q:
            got["code"] = q["code"][0]
            msg = "Linked. You can close this tab."
        else:
            got["error"] = q.get("error", ["bad state"])[0]
            msg = "Failed: " + got["error"]
        self.send_response(200)
        self.send_header("Content-Type", "text/plain; charset=utf-8")
        self.end_headers()
        self.wfile.write(msg.encode())

    def log_message(self, *a):
        pass


url = "https://cloud.ouraring.com/oauth/authorize?" + urllib.parse.urlencode(
    {"response_type": "code", "client_id": cid, "redirect_uri": REDIRECT, "scope": SCOPES, "state": state})
srv = http.server.HTTPServer(("127.0.0.1", 8765), Handler)
print("Opening the Oura consent page in your browser...")
webbrowser.open(url)
while not got:
    srv.handle_request()
if "code" not in got:
    sys.exit("Oura said: " + got["error"])

body = urllib.parse.urlencode({"grant_type": "authorization_code", "code": got["code"], "redirect_uri": REDIRECT,
                               "client_id": cid, "client_secret": secret}).encode()
try:
    with urllib.request.urlopen(urllib.request.Request("https://api.ouraring.com/oauth/token", data=body)) as r:
        tok = json.load(r)
except urllib.error.HTTPError as e:
    sys.exit(f"Token exchange failed: HTTP {e.code}")

cmd = " ".join(["am", "broadcast", "-n", "dev.varg.wallpaper/.OuraSetup",
                "--es", "id", shlex.quote(cid), "--es", "secret", shlex.quote(secret),
                "--es", "refresh", shlex.quote(tok["refresh_token"])])
out = subprocess.run(["adb", "-s", SERIAL, "shell", cmd], capture_output=True, text=True).stdout
print("Phone:", "stored" if 'data="stored"' in out else "FAILED (" + out.strip().splitlines()[-1] + ")")
