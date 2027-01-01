#!/usr/bin/env python3
"""Fake server for the iOS pictures. No live server and no keys."""
import json
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer

MEMBER = "10000000-0000-4000-8000-000000000001"
OTHER = "10000000-0000-4000-8000-000000000002"
GUEST = "10000000-0000-4000-8000-0000000000a1"
ZERO = "00000000-0000-0000-0000-000000000000"
SHARED = "20000000-0000-4000-8000-000000000001"
JOIN = "30000000-0000-4000-8000-000000001001"

CHANGES = [
    {"seq": 1, "actor": MEMBER, "at": 1000, "payload": {
        "kind": "list", "id": "c0000000-0000-4000-8000-000000000001", "time": 1000,
        "rows": [
            {"id": "i0000000-0000-4000-8000-000000000001", "name": "milk", "done": False, "action": "add", "source": "typed"},
            {"id": "i0000000-0000-4000-8000-000000000002", "name": "eggs", "done": False, "action": "add", "source": "typed"},
            {"id": "i0000000-0000-4000-8000-000000000003", "name": "bread", "done": False, "action": "add", "source": "typed"},
        ]}},
    {"seq": 2, "actor": OTHER, "at": 1001, "payload": {
        "kind": "list", "id": "c0000000-0000-4000-8000-000000000002", "time": 1001,
        "rows": [
            {"id": "i0000000-0000-4000-8000-000000000004", "name": "coffee", "done": False, "action": "add", "source": "typed"},
            {"id": "i0000000-0000-4000-8000-000000000001", "name": "milk", "done": False, "action": "claim", "source": "manual"},
        ]}},
    {"seq": 3, "actor": ZERO, "at": 1002, "payload": {
        "kind": "list", "id": "c0000000-0000-4000-8000-000000000003", "time": 1002,
        "guest": {"id": GUEST, "name": "leo"},
        "rows": [
            {"id": "i0000000-0000-4000-8000-000000000003", "name": "bread", "done": False, "action": "claim", "source": "browser"},
        ]}},
    {"seq": 4, "actor": ZERO, "at": 1003, "payload": {
        "kind": "list", "id": "c0000000-0000-4000-8000-000000000004", "time": 1003,
        "guest": {"id": "10000000-0000-4000-8000-0000000000a2"},
        "rows": [
            {"id": "i0000000-0000-4000-8000-000000000002", "name": "eggs", "done": False, "action": "claim", "source": "browser"},
        ]}},
]
REVISION = 4

LISTS = [
    {"id": SHARED, "name": "weekend trip", "temporary": False, "owner": MEMBER},
]
MEMBERS = [{"id": MEMBER, "name": "sam"}, {"id": OTHER, "name": "maya"}]


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        sys.stderr.write("fake %s\n" % (fmt % args))

    def reply(self, body, code=200):
        data = json.dumps(body).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            body = json.loads(raw.decode("utf-8") or "{}")
        except Exception:
            body = {}
        path = self.path.split("?")[0]
        if path == "/auth/v1/otp":
            return self.reply({})
        if path == "/auth/v1/verify":
            email = body.get("email", "sam@example.com")
            return self.reply({
                "access_token": "test-access", "refresh_token": "test-refresh", "expires_in": 3600,
                "user": {"id": MEMBER, "email": email},
            })
        if path == "/auth/v1/token":
            return self.reply({
                "access_token": "test-access", "refresh_token": "test-refresh", "expires_in": 3600,
                "user": {"id": MEMBER},
            })
        if path == "/auth/v1/logout":
            return self.reply({})
        if path == "/rest/v1/rpc/invite_card":
            if body.get("link") == JOIN:
                return self.reply({"name": "weekend trip", "from": "maya", "people": 3, "left": 4, "house": ""})
            return self.reply({})
        if path == "/rest/v1/rpc/invite_from":
            return self.reply({})
        if path == "/rest/v1/rpc/grocery_v2":
            command = body.get("command", "")
            house = body.get("house")
            if command == "status":
                return self.reply({"lists": LISTS, "house": SHARED, "owner": MEMBER, "members": MEMBERS, "link": True})
            if command == "sync":
                after = int(body.get("after_seq") or 0)
                changes = [c for c in CHANGES if c["seq"] > after]
                return self.reply({"house": house or SHARED, "revision": REVISION, "changes": changes})
            if command in ("create", "rename", "invite"):
                name = (body.get("options") or {}).get("name", "shared list")
                lists = [{"id": SHARED, "name": name, "temporary": False, "owner": MEMBER}]
                out = {"lists": lists, "house": SHARED, "owner": MEMBER, "members": MEMBERS}
                if command == "invite":
                    out["invite"] = JOIN
                return self.reply(out)
            if command == "join":
                lists = LISTS + [{"id": JOIN, "name": "party list", "temporary": False, "owner": OTHER}]
                return self.reply({"lists": lists, "house": JOIN, "owner": OTHER, "members": MEMBERS})
            if command in ("leave", "drop_list", "remove"):
                return self.reply({"lists": LISTS, "house": None, "owner": None, "members": []})
            return self.reply({"lists": LISTS, "house": SHARED, "owner": MEMBER, "members": MEMBERS})
        self.reply({"error": "not found"}, 404)

    def do_GET(self):
        if self.path == "/health":
            return self.reply({"ok": True})
        self.reply({"error": "not found"}, 404)


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8787
    HTTPServer(("127.0.0.1", port), Handler).serve_forever()
