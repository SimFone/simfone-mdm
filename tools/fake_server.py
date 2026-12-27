#!/usr/bin/env python3
"""Stand-in for Odoo's phone API (mdm-installer's docs/mdm-api.md), for testing the app over USB.

    python tools/fake_server.py            # listens on 127.0.0.1:8300 only
    adb reverse tcp:8300 tcp:8300
    adb shell am broadcast -n com.simfone.mdm/.receiver.JoinReceiver --es code <20+ characters>

It checks what the phone sends (signatures, sealed secret, token) with the PUBLIC test keys of
app/src/test/resources/mdm-api-vectors.json. Never use it, or those keys, for a real phone.

Tests steer it with POST /test/<what> (JSON) and read GET /test/log:
    rules     {"restrictions": [...], ...}   new rules; missing parts get defaults
              settings.debugging_until is a time: now + seconds, at most a day
    apk|file  {"path": "C:/x.apk", "tamper": false}  -> the entry for rules.apps or a push_file command
    command   {"type": "reboot", "params": {}, "expires_in": 600}
    signed    {"action": "release", "tamper": "", ...}  tamper: "", "payload", "sig"
              "wipe" is refused unless the joined phone is an emulator
    code      {"challenge": "123456", "action": "release"}   answer to an offline code
    set       {"next": 300, "fail": 0, "bad_code": false, "raw": null}
"""
import base64
import hashlib
import hmac
import json
import pathlib
import secrets
import sys
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

VECTORS = json.loads((pathlib.Path(__file__).parent.parent
                      / "app/src/test/resources/mdm-api-vectors.json").read_text(encoding="utf-8"))
MAX_JSON, MAX_UPLOAD = 256 * 1024, 10 * 1024 * 1024
LOCK = threading.RLock()
S = {"phone": None, "tokens": {}, "challenges": set(), "rules": None, "commands": {}, "files": {}, "log": [],
     "next": 300, "fail": 0, "bad_code": False, "raw": None, "uploads": {}}


def private_key(name):
    return serialization.load_der_private_key(base64.b64decode(VECTORS["private_keys_pkcs8"][name]), None)


def verify(spki, signature, text):
    try:
        serialization.load_der_public_key(base64.b64decode(spki)).verify(
            base64.b64decode(signature), text.encode(), ec.ECDSA(hashes.SHA256()))
        return True
    except (InvalidSignature, ValueError):
        return False


def open_sealed(sealed):
    box = json.loads(base64.b64decode(sealed))
    epk, iv, ct = (base64.b64decode(box[k]) for k in ("epk", "iv", "ct"))
    shared = private_key("seal").exchange(ec.ECDH(), serialization.load_der_public_key(epk))
    label = b"simfone-mdm-seal-1"
    prk = hmac.digest(epk, shared, "sha256")
    return AESGCM(hmac.digest(prk, label + b"\x01", "sha256")).decrypt(iv, ct, label)


def make_rules(new):
    rules = {"state": "active", "intentional_relax": False, "restrictions": [],
             "settings": {"lock_settings": False, "block_status_bar": False, "disable_screenshots": False,
                          "bluetooth": None, "gps": None, "wifi": None, "auto_time": True, "debugging_until": None,
                          "system_update": {"type": 0, "from": "02:00", "to": "05:00"}},
             "packages": {"hidden": [], "suspended": [], "unlocked": [], "protected": []},
             "apps": [], "app_settings": {}}
    for key, value in new.items():
        if key in ("settings", "packages"):
            rules[key].update(value)
        else:
            rules[key] = value
    text = json.dumps(rules, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    return dict(rules, version=hashlib.sha256(text.encode()).hexdigest())


def is_emulator(phone):
    """This server must never erase somebody's phone. Real ones don't have these serial numbers and models."""
    return bool(phone) and phone["serial"].upper().startswith("EMULATOR") and "SDK" in phone["model"].upper()


def sign(payload, tamper):
    raw = json.dumps(payload).encode()
    sig = private_key("command").sign(b"simfone-mdm-command-1\n" + raw, ec.ECDSA(hashes.SHA256()))
    if tamper == "payload":
        raw = raw.replace(b'"nonce": "', b'"nonce": "x')
    elif tamper == "sig":
        sig = sig[:-1] + bytes([sig[-1] ^ 1])
    return {"payload": base64.b64encode(raw).decode(), "sig": base64.b64encode(sig).decode()}


class Error(Exception):
    def __init__(self, status, code):
        super().__init__(code)
        self.status, self.code = status, code


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def reply(self, status, data, kind="application/json"):
        body = data if isinstance(data, bytes) else json.dumps(data, ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def body(self, limit):
        length = int(self.headers.get("Content-Length") or -1)
        if length < 0 or length > limit:
            self.close_connection = True
            raise Error(413 if length > limit else 400, "too_large" if length > limit else "bad_request")
        return self.rfile.read(length)

    def note(self, what, data):
        with LOCK:
            S["log"].append({"t": round(time.time(), 1), "what": what, "data": data})
        print(time.strftime("%H:%M:%S"), what, json.dumps(data)[:300], flush=True)

    def token(self):
        with LOCK:
            if S["tokens"].get((self.headers.get("Authorization") or "")[7:], 0) < time.time():
                raise Error(401, "unauthorized")

    def do_GET(self):
        self.handle_safely(self.get)

    def do_POST(self):
        self.handle_safely(self.post)

    def handle_safely(self, work):
        try:
            if S["fail"] and not self.path.startswith("/test/"):
                self.close_connection = True
                raise Error(S["fail"], "server_error")
            work()
        except Error as e:
            self.note("answer %s %s" % (e.status, e.code), self.path)
            self.reply(e.status, {"error": e.code, "message": e.code})
        except ConnectionError:
            pass

    def get(self):
        if self.path == "/test/log":
            with LOCK:
                return self.reply(200, {"log": S["log"], "uploads": S["uploads"]})
        self.token()
        data = S["files"].get(self.path)
        if data is None:
            raise Error(404, "not_found")
        self.note("download", self.path)
        self.reply(200, data, "application/octet-stream")

    def post(self):
        if self.path == "/mdm/v1/upload":
            self.token()
            raw = self.body(MAX_UPLOAD)
            command = S["commands"].get(self.headers.get("X-Command-Id"))
            if not command or command["type"] not in ("fetch_file", "fetch_logs"):
                raise Error(404, "not_found")
            if hashlib.sha256(raw).hexdigest() != self.headers.get("X-Content-Sha256"):
                raise Error(400, "bad_request")
            S["uploads"][command["id"]] = raw.decode("utf-8", "replace")
            self.note("upload", len(raw))
            return self.reply(200, {"ok": True})
        data = json.loads(self.body(MAX_JSON))
        if self.path.startswith("/test/"):
            with LOCK:
                return self.reply(200, self.control(self.path[6:], data))
        work = {"/mdm/v1/join": self.join, "/mdm/v1/session": self.session, "/mdm/v1/checkin": self.checkin,
                "/mdm/v1/result": self.result}.get(self.path)
        if not work:
            raise Error(404, "not_found")
        with LOCK:
            answer = work(data)
        self.reply(200, answer)

    # ---------------------------------------------------------------- phone API

    def join(self, d):
        text = "simfone-mdm-join-1\n%s\n%s\n%s" % (d["code"], d["public_key"], d["sealed_secret"])
        if not verify(d["public_key"], d["signature"], text):
            raise Error(400, "bad_request")
        if S["bad_code"]:
            raise Error(400, "bad_code")
        S["phone"] = {"key": d["public_key"], "id": secrets.token_hex(16), "k": open_sealed(d["sealed_secret"]),
                      "serial": str(d["device"].get("serial")), "model": str(d["device"].get("model"))}
        S["tokens"].clear()
        S["commands"].clear()
        self.note("join", dict(d["device"], secret_bytes=len(S["phone"]["k"])))
        return {"device_id": S["phone"]["id"], "number": "TEST-000001", "server_time": int(time.time())}

    def session(self, d):
        phone = S["phone"]
        if not phone or d["device_id"] != phone["id"]:
            raise Error(403, "unknown_phone")
        if "challenge" not in d:
            challenge = base64.b64encode(secrets.token_bytes(32)).decode()
            S["challenges"].add(challenge)
            return {"challenge": challenge, "expires_in": 120}
        if d["challenge"] not in S["challenges"]:
            raise Error(401, "unauthorized")
        S["challenges"].discard(d["challenge"])
        if not verify(phone["key"], d["signature"],
                      "simfone-mdm-session-1\n%s\n%s" % (d["device_id"], d["challenge"])):
            raise Error(401, "unauthorized")
        token = secrets.token_urlsafe(32)
        S["tokens"] = {token: time.time() + 3600}
        self.note("session", "signed in")
        return {"token": token, "expires_in": 3600, "server_time": int(time.time())}

    def checkin(self, d):
        self.token()
        status = dict(d["status"])
        apps = status.pop("apps", None)
        self.note("checkin", dict(status, rules_version=d["rules_version"][:8], apps=apps and len(apps)))
        S["apps"] = apps or S.get("apps")
        answer = {"server_time": int(time.time()), "next_checkin_s": S["next"],
                  "commands": [c for c in S["commands"].values()]}
        if S["rules"] and S["rules"]["version"] != d["rules_version"]:
            answer["rules"] = S["rules"]
        if S["raw"] is not None:
            answer.update(S["raw"])
        return answer

    def result(self, d):
        self.token()
        if d.get("location"):  # coordinates aren't written down, not even here
            d = dict(d, location={"accuracy_m": d["location"]["accuracy_m"], "taken_at": d["location"]["taken_at"]})
        self.note("result", d)
        command = S["commands"].get(d["id"])
        if not command:
            raise Error(404, "not_found")
        if not command.pop("keep", False):
            del S["commands"][d["id"]]
        return {"ok": True}

    # ---------------------------------------------------------------- steering

    def control(self, what, d):
        if what == "rules":
            S["rules"] = make_rules(d)
            return {"version": S["rules"]["version"]}
        if what in ("apk", "file"):
            raw = pathlib.Path(d["path"]).read_bytes()
            path = "/mdm/v1/%s/%d" % (what, len(S["files"]) + 1)
            entry = {"url": path, "size": len(raw), "sha256": hashlib.sha256(raw).hexdigest()}
            if d.get("tamper"):
                raw = raw[:-1] + bytes([raw[-1] ^ 1])
            S["files"][path] = raw
            return entry
        if what in ("command", "signed"):
            if d.get("type") == "wipe" and not is_emulator(S["phone"]):
                raise Error(403, "wipe_only_on_an_emulator")
            if what == "signed":
                now = int(time.time())
                payload = {"v": 2, "targets": [S["phone"]["id"]], "not_before": now - 3600, "expires": now + 86400,
                           "nonce": secrets.token_hex(16)}
                payload.update({k: v for k, v in d.items() if k not in ("tamper", "envelope")})
                envelope = d.get("envelope") or sign(payload, d.get("tamper"))
                d = {"type": "signed", "params": {"envelope": envelope}}
            command = {"id": str(uuid.uuid4()), "type": d["type"], "params": d.get("params", {}),
                       "expires_at": int(time.time()) + d.get("expires_in", 600)}
            if d.get("keep"):
                command["keep"] = True
            S["commands"][command["id"]] = command
            return command
        if what == "code":
            mac = hmac.digest(S["phone"]["k"], ("%s|%s" % (d["challenge"], d["action"])).encode(), "sha256")
            return {"code": "%010d" % ((int.from_bytes(mac[:8], "big") & (2**63 - 1)) % 10**10)}
        if what == "set":
            S.update({k: v for k, v in d.items() if k in ("next", "fail", "bad_code", "raw")})
            return {"ok": True}
        raise Error(404, "not_found")


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8300
    print("Fake server on http://127.0.0.1:%d - TEST KEYS, not for real phones" % port, flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
