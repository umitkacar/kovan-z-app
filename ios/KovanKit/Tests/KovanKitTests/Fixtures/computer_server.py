"""A real TLS server that answers with the shared examples of contract 2 (tests/contract/v2) and checks every signature
with openssl over the raw request line. argv: cert key port-file public-key.pem fingerprint vectors-dir mode
mode: plain | skew (its clock is two hours ahead) | restarted (the first call is `repeated`) | old (knows only version 1) | tokenless (old, and its token is empty) | trouble (its check finds some)
| mute (it stands there and never answers a signed call) | narrow (its list of agents never arrives) | same (it says in one line when nothing is new) | wordless (it knows no word for its list) | strict (it gives a word and takes none)"""
import base64, hashlib, json, os, socket, ssl, subprocess, sys, tempfile, threading, time, urllib.parse
cert, key, port_file, public_pem, fingerprint, vectors, mode = sys.argv[1:8]
words, typed, polls, asked, lock = set(), {}, [0], [], threading.Lock()
vector = lambda name: json.load(open(os.path.join(vectors, name + ".json")))

def checked(method, target, head, body):
    path, _, query = target.partition("?")
    raw = head.get("kovan-signature", "")
    text = "\n".join(["kovan-app-v2", fingerprint, method, path, query, head.get("kovan-time", ""), head.get("kovan-nonce", ""), hashlib.sha256(body).hexdigest()])
    with tempfile.NamedTemporaryFile(delete=False) as f: f.write(base64.urlsafe_b64decode(raw + "=" * (-len(raw) % 4)))
    good = subprocess.run(["/usr/bin/openssl", "dgst", "-sha256", "-verify", public_pem, "-signature", f.name], input=text.encode(), capture_output=True).returncode == 0
    os.unlink(f.name)
    return good

def reply(method, target, head, body):
    if (mode == "mute" and "kovan-device" in head) or (mode == "narrow" and target.startswith("/v2/agents")): threading.Event().wait()
    path, _, query = target.partition("?"); q = dict(urllib.parse.parse_qsl(query, keep_blank_values=True))
    if path == "/v1/pair" and mode in ("old", "tokenless"):
        sent = json.loads(body)
        if "key" in sent: return 400, {"version": 1, "error": "bad_request"}
        if "claim" in sent: return 200, {"version": 1, "token": "T" * 43 if mode == "old" else "", "device_id": "0123456789abcdef", "server_name": "my-mac"}
        return 202, {"version": 1, "status": "waiting", "claim": "C" * 43, "confirm_code": "482913"}
    if mode in ("old", "tokenless"): return 404, {"version": 1, "error": "not_found"}
    if path == "/v2/pair":
        sent = json.loads(body)
        if "claim" in sent:
            polls[0] += 1
            if polls[0] == 1: return 202, {"version": 2, "status": "waiting"}
            r = vector("pair-paired")["reply"]; return r["status"], r["body"]
        if "kovan-device" in head or not checked(method, target, head, body) or len(sent["key"]) != 87: return 403, {"version": 2, "error": "pairing_refused"}
        r = vector("pair-claim")["reply"]; return r["status"], r["body"]
    if head.get("kovan-device") != "phone-1" or not checked(method, target, head, body): return 401, vector("unauthorized")["reply"]["body"]
    now = time.time() * 1000 + (7_200_000 if mode == "skew" else 0)
    if abs(now - int(head["kovan-time"])) > 30_000: return 401, {"version": 2, "error": "clock", "now_ms": int(now)}
    with lock:
        first = not words
        if head["kovan-nonce"] in words or (mode == "restarted" and first): words.add(head["kovan-nonce"]); return 401, {"version": 2, "error": "repeated"}
        words.add(head["kovan-nonce"])
    if path == "/v2/agents":
        asked.append(q.get("state"))
        if mode == "same" and "state" in q:   # the third call hears of something new, the fourth of a word that nobody has sent
            if len(asked) == 4: return 200, {**vector("agents")["same"]["reply"]["body"], "state": "x" * 22}
            if len(asked) != 3: return vector("agents")["same"]["reply"]["status"], vector("agents")["same"]["reply"]["body"]
        r = vector("agents")["reply"]; port = int(open(port_file).read())
        if mode == "wordless": r["body"].pop("state")
        if mode == "strict" and "state" in q: return 400, {"version": 2, "error": "bad_request"}
        return r["status"], {**r["body"], "addresses": [{"host": "192.168.0.20", "port": port}, {"host": "100.64.0.7", "port": port}, {"host": "8.8.8.8", "port": port}]}
    if path == "/v2/talk":
        if q["pin"] in ("changed", "agent-ended"): r = vector(q["pin"])["reply"]; return r["status"], r["body"]
        r = vector("talk")["reply"]; r["body"]["data"]["source"] = query; return r["status"], r["body"]
    if path == "/v2/commands":
        if q["pin"] in ("changed", "agent-ended"): r = vector(q["pin"])["reply"]; return r["status"], r["body"]
        r = vector("commands")["reply"]; return (404, {"version": 2, "error": "not_found"}) if q["pin"] == "older" else (r["status"], r["body"])
    if path == "/v2/say":
        sent = json.loads(body); name = sent["text"]
        if name == "garbage": return 200, {"version": 1, "result": "sent"}
        if name == "broken": return 500, {"version": 2, "error": "kovan_failed"}
        if name == "unknown": return 200, {"version": 2, "result": "unknown"}
        if name.startswith("not-ready "): return 409, {"version": 2, "error": "not_ready", "why": name.split(" ")[1]}
        if os.path.exists(os.path.join(vectors, name + ".json")): r = vector(name)["reply"]; return r["status"], r["body"]
        typed[sent["id"]] = sent; return 200, {"version": 2, "result": "sent"}
    if path == "/v2/happened":
        if q.get("after") == "later": return 200, {"version": 2, "captured_ms": 1797801049282, "data": vector("happened")["nothing"]["data"]}
        if query not in ("", vector("happened")["request"]["query"]): return 400, {"version": 2, "error": "bad_request"}
        r = vector("happened")["reply"]; return r["status"], r["body"]
    if path == "/v2/check": r = vector("check"); return 200, (r["trouble"] if mode == "trouble" else r["reply"])["body"]
    if path == "/v2/projects": r = vector("projects")["reply"]; return r["status"], r["body"]
    if path == "/v2/machines": r = vector("machines")["reply"]; return r["status"], r["body"]
    if path == "/v2/machines/introduce":
        sent = json.loads(body)
        r = vector("introduce" if set(sent) == {"id", "name"} and sent["name"] == vector("introduce")["request"]["body"]["name"] else "not-introduced")["reply"]; return r["status"], r["body"]
    if path == "/v2/tasks" and method == "GET": r = vector("tasks")["reply"]; return r["status"], r["body"]
    if path == "/v2/tasks":
        sent = json.loads(body)
        if set(sent) != set(vector("task-files" if "files" in sent else "task-new")["request"]["body"]) or sent["agent"] is not None: return 400, {"version": 2, "error": "bad_request"}
        if sent["project"] == "gone": r = vector("no-project")["reply"]; return r["status"], r["body"]
        if sent["project"] == "no-file": r = vector("no-file")["reply"]; return r["status"], r["body"]
        if "files" in sent and not (isinstance(sent["files"], list) and all(isinstance(f, str) for f in sent["files"])): return 400, {"version": 2, "error": "bad_request"}
        r = vector("task-files" if "files" in sent else "task-new")["reply"]; r["body"]["task"].update(id=sent["id"], text=sent["text"], project=sent["project"]); return r["status"], r["body"]
    if path in ("/v2/tasks/drop", "/v2/tasks/forget"):
        sent = json.loads(body); r = vector("task-drop")["refused" if sent["id"].endswith("0") else "reply"]; return r["status"], r["body"]
    if path == "/v2/stop":
        turn = json.loads(body)["turn"]
        if turn == "garbage": return 200, {"version": 1, "result": "stopped"}
        if turn == "older": return 200, {"version": 2, "result": "stopped"}
        if turn.startswith("not-ready "): return 409, {"version": 2, "error": "not_ready", "why": turn.split(" ")[1]}
        if os.path.exists(os.path.join(vectors, turn + ".json")): r = vector(turn)["reply"]; return r["status"], r["body"]
        return 200, {"version": 2, "result": "unknown"}
    if path in ("/v2/agents/new", "/v2/agents/close"):
        example = vector("agent-new" if path.endswith("new") else "agent-close"); sent = json.loads(body)
        if set(sent) != set(example["request"]["body"]): return 400, {"version": 2, "error": "bad_request"}
        if sent.get("project") == "gone": r = vector("no-project")["reply"]; return r["status"], r["body"]
        if "another" in sent.values(): return 409, {"version": 2, "error": "not_ready", "why": "over"}
        return example["reply"]["status"], example["reply"]["body"]
    if path == "/v2/given":
        if set(q) != {"id"} or q["id"][0] == "4": return 404, vector("given")["gone"]["body"]
        return (503, {"version": 2, "error": "busy"}) if q["id"][0] == "5" else (200, b"%PDF-1.7 " + q["id"].encode() + bytes(range(256)) * 9000)
    if path == "/v2/given/forget": sent = json.loads(body); return (200, vector("given")["forget"]["reply"]["body"]) if set(sent) == {"id"} and sent["id"][0] != "4" else (400, {"version": 2, "error": "bad_request"})
    if path == "/v2/changes": r = vector("changes")["reply"]; return r["status"], r["body"]
    if path == "/v2/change":
        r = vector("change" if set(q) == {"pin", "process", "id"} and q["id"] == vector("change")["reply"]["body"]["data"]["file"]["id"] else "no-change")["reply"]; return r["status"], r["body"]
    if path == "/asked": return 200, {"version": 2, "data": [a or "" for a in asked]}
    if path == "/typed": return 200, {"version": 2, "data": list(typed.values())}
    return 404, {"version": 2, "error": "not_found"}

def serve(c):
    r = c.makefile("rb")
    while (line := r.readline().decode().strip()):
        head = {}
        while (l := r.readline().decode().strip()): k, _, v = l.partition(":"); head[k.lower()] = v.strip()
        method, target, _ = line.split(" "); body = r.read(int(head.get("content-length", 0)))
        status, answer = reply(method, target, head, body); data = answer if isinstance(answer, bytes) else json.dumps(answer).encode()
        c.sendall(f"HTTP/1.1 {status} X\r\nContent-Type: application/json\r\nContent-Length: {len(data)}\r\n\r\n".encode() + data)

s = socket.create_server(("127.0.0.1", 0)); x = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); x.load_cert_chain(cert, key)
with open(port_file + ".new", "w") as f: f.write(str(s.getsockname()[1]))
os.rename(port_file + ".new", port_file)
def one(c):
    try:
        with x.wrap_socket(c, server_side=True) as t: serve(t)
    except (OSError, ssl.SSLError): pass
while True: threading.Thread(target=one, args=(s.accept()[0],), daemon=True).start()
