#!/usr/bin/env python3
"""Fake server for the iOS pictures and UI tests. No live server and no keys."""
import copy
import json
import socket
import sys
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

MEMBER = "10000000-0000-4000-8000-000000000001"
OTHER = "10000000-0000-4000-8000-000000000002"
GUEST = "10000000-0000-4000-8000-0000000000a1"
ZERO = "00000000-0000-0000-0000-000000000000"
SHARED = "20000000-0000-4000-8000-000000000001"
JOIN = "30000000-0000-4000-8000-000000001001"
CREATED = "40000000-0000-4000-8000-000000000001"
NAMES = {MEMBER: "sam", OTHER: "maya"}

DEFAULT_CHANGES = [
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


class State:
    def __init__(self):
        self.reset({"pictures": True})

    def reset(self, options=None):
        options = options or {}
        self.down = False
        owner = options.get("owner", MEMBER)
        name = options.get("name", "weekend trip")
        changes = options.get("changes")
        if changes is None:
            changes = DEFAULT_CHANGES if options.get("pictures") else []
        self.lists = {
            SHARED: {"id": SHARED, "name": name, "temporary": False, "owner": owner},
        }
        self.members = {
            SHARED: [MEMBER, OTHER] if owner == MEMBER else [OTHER, MEMBER],
        }
        self.changes = {SHARED: copy.deepcopy(changes)}
        self.revision = {SHARED: max([c["seq"] for c in self.changes[SHARED]], default=0)}
        self.links = {SHARED: bool(options.get("link", False))}
        self.active = SHARED
        self.ops_received = []
        self.sync_requests = 0

    def directory(self):
        out = {
            "lists": [self.lists[i] for i in self.lists if MEMBER in self.members.get(i, [])],
            "link": True,
        }
        active = self.active if self.active in self.lists and MEMBER in self.members.get(self.active, []) else None
        if active is not None:
            out["house"] = active
            out["owner"] = self.lists[active]["owner"]
            if self.lists[active]["owner"] == MEMBER:
                out["link"] = self.links.get(active, False)
            out["members"] = [
                {"id": member, "name": NAMES.get(member, member[:8])}
                for member in self.members.get(active, [])
            ]
        else:
            out["owner"] = None
            out["members"] = []
        return out

    def join(self, code):
        if str(code).lower() != JOIN.lower():
            return None
        if JOIN not in self.lists:
            self.lists[JOIN] = {"id": JOIN, "name": "party list", "temporary": False, "owner": OTHER}
            self.members[JOIN] = [OTHER]
            self.changes[JOIN] = []
            self.revision[JOIN] = 0
            self.links[JOIN] = False
        if MEMBER not in self.members[JOIN]:
            self.members[JOIN].append(MEMBER)
        self.active = JOIN
        return self.directory()

    def sync(self, house, after, ops):
        if house not in self.lists or MEMBER not in self.members.get(house, []):
            return {"house": None}
        self.sync_requests += 1
        for op in ops or []:
            if not isinstance(op, dict):
                continue
            self.ops_received.append(copy.deepcopy(op))
            op_id = op.get("id")
            existing = any(change.get("payload", {}).get("id") == op_id for change in self.changes.get(house, []))
            if existing:
                continue
            seq = self.revision.get(house, 0) + 1
            self.revision[house] = seq
            self.changes.setdefault(house, []).append({
                "seq": seq, "actor": MEMBER, "at": int(time.time() * 1000),
                "payload": copy.deepcopy(op),
            })
        changes = [c for c in self.changes.get(house, []) if c["seq"] > after]
        return {"house": house, "revision": self.revision.get(house, 0), "changes": changes}

    def snapshot(self):
        return {
            "down": self.down,
            "ops_received": self.ops_received,
            "sync_requests": self.sync_requests,
            "lists": self.lists,
            "members": self.members,
            "changes": self.changes,
            "revision": self.revision,
            "links": self.links,
            "active": self.active,
        }


STATE = State()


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

    def drop(self):
        self.close_connection = True
        try:
            self.connection.shutdown(socket.SHUT_RDWR)
            self.connection.close()
        except OSError:
            pass

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0") or 0)
        raw = self.rfile.read(length) if length else b"{}"
        try:
            body = json.loads(raw.decode("utf-8") or "{}")
        except Exception:
            body = {}
        if not isinstance(body, dict):
            body = {}
        path = self.path.split("?")[0]
        if path == "/test/reset":
            STATE.reset(body)
            return self.reply({"ok": True})
        if path == "/test/down":
            STATE.down = bool(body.get("down", True))
            return self.reply({"down": STATE.down})
        if path == "/test/state":
            return self.reply(STATE.snapshot())
        if STATE.down:
            return self.drop()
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
                return self.reply(STATE.directory())
            if command == "sync":
                after = int(body.get("after_seq") or 0)
                return self.reply(STATE.sync(house, after, body.get("ops") or []))
            if command == "join":
                joined = STATE.join(body.get("arg", ""))
                if joined is None:
                    return self.reply({"error": "invite expired"}, 400)
                return self.reply(joined)
            if command == "rename":
                if house in STATE.lists and STATE.lists[house]["owner"] == MEMBER:
                    name = (body.get("options") or {}).get("name", STATE.lists[house]["name"])
                    STATE.lists[house]["name"] = name
                    STATE.active = house
                return self.reply(STATE.directory())
            if command == "create":
                option = body.get("options") or {}
                STATE.lists[CREATED] = {"id": CREATED, "name": option.get("name", "shared list"),
                                        "temporary": bool(option.get("temporary", False)), "owner": MEMBER}
                STATE.members[CREATED] = [MEMBER]
                STATE.changes[CREATED] = []
                STATE.revision[CREATED] = 0
                STATE.links[CREATED] = False
                STATE.active = CREATED
                return self.reply(STATE.directory())
            if command == "invite":
                if house in STATE.lists and STATE.lists[house]["owner"] == MEMBER:
                    STATE.links[house] = True
                out = STATE.directory()
                if out.get("owner") == MEMBER:
                    out["invite"] = JOIN
                return self.reply(out)
            if command == "uninvite":
                if house in STATE.lists and STATE.lists[house]["owner"] == MEMBER:
                    STATE.links[house] = False
                return self.reply(STATE.directory())
            if command in ("leave", "drop_list", "remove"):
                if command == "leave" and house in STATE.lists and STATE.lists[house]["owner"] != MEMBER:
                    if house in STATE.members and MEMBER in STATE.members[house]:
                        STATE.members[house].remove(MEMBER)
                    if STATE.active == house:
                        STATE.active = None
                elif command == "drop_list" and house in STATE.lists and STATE.lists[house]["owner"] == MEMBER:
                    STATE.members.pop(house, None)
                    STATE.lists.pop(house, None)
                    STATE.links.pop(house, None)
                    STATE.active = None
                elif command == "remove" and house in STATE.lists and STATE.lists[house]["owner"] == MEMBER:
                    member = body.get("arg")
                    if member in STATE.members.get(house, []):
                        STATE.members[house].remove(member)
                        STATE.links[house] = False
                return self.reply(STATE.directory())
            return self.reply(STATE.directory())
        self.reply({"error": "not found"}, 404)

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/health":
            return self.reply({"ok": True})
        if path == "/test/state":
            return self.reply(STATE.snapshot())
        if STATE.down:
            return self.drop()
        self.reply({"error": "not found"}, 404)


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8787
    HTTPServer(("127.0.0.1", port), Handler).serve_forever()
