"""A real TLS server that answers with the shared examples of contract 2 (tests/contract/v2) and checks every signature
with openssl over the raw request line. argv: cert key port-file public-key.pem fingerprint vectors-dir mode
mode: plain | skew (its clock is two hours ahead) | restarted (the first call is `repeated`) | old (knows only version 1) | tokenless (old, and its token is empty)"""
import base64, hashlib, json, os, socket, ssl, subprocess, sys, tempfile, threading, time, urllib.parse
cert, key, port_file, public_pem, fingerprint, vectors, mode = sys.argv[1:8]
words, typed, polls, lock = set(), {}, [0], threading.Lock()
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
        r = vector("agents")["reply"]; port = int(open(port_file).read())
        return r["status"], {**r["body"], "addresses": [{"host": "192.168.0.20", "port": port}, {"host": "100.64.0.7", "port": port}, {"host": "8.8.8.8", "port": port}]}
    if path == "/v2/talk":
        if q["pin"] in ("changed", "agent-ended"): r = vector(q["pin"])["reply"]; return r["status"], r["body"]
        r = vector("talk")["reply"]; r["body"]["data"]["source"] = query; return r["status"], r["body"]
    if path == "/v2/say":
        sent = json.loads(body); name = sent["text"]
        if name == "garbage": return 200, {"version": 1, "result": "sent"}
        if name == "broken": return 500, {"version": 2, "error": "kovan_failed"}
        if name == "unknown": return 200, {"version": 2, "result": "unknown"}
        if name.startswith("not-ready "): return 409, {"version": 2, "error": "not_ready", "why": name.split(" ")[1]}
        if os.path.exists(os.path.join(vectors, name + ".json")): r = vector(name)["reply"]; return r["status"], r["body"]
        typed[sent["id"]] = sent; return 200, {"version": 2, "result": "sent"}
    if path == "/v2/projects": r = vector("projects")["reply"]; return r["status"], r["body"]
    if path == "/v2/tasks" and method == "GET": r = vector("tasks")["reply"]; return r["status"], r["body"]
    if path == "/v2/tasks":
        sent = json.loads(body)
        if set(sent) != set(vector("task-new")["request"]["body"]) or sent["agent"] is not None: return 400, {"version": 2, "error": "bad_request"}
        if sent["project"] == "gone": r = vector("no-project")["reply"]; return r["status"], r["body"]
        r = vector("task-new")["reply"]; r["body"]["task"].update(id=sent["id"], text=sent["text"], project=sent["project"]); return r["status"], r["body"]
    if path in ("/v2/tasks/drop", "/v2/tasks/forget"):
        sent = json.loads(body); r = vector("task-drop")["refused" if sent["id"].endswith("0") else "reply"]; return r["status"], r["body"]
    if path == "/v2/stop":
        turn = json.loads(body)["turn"]
        if turn == "garbage": return 200, {"version": 1, "result": "stopped"}
        if turn.startswith("not-ready "): return 409, {"version": 2, "error": "not_ready", "why": turn.split(" ")[1]}
        if os.path.exists(os.path.join(vectors, turn + ".json")): r = vector(turn)["reply"]; return r["status"], r["body"]
        return 200, {"version": 2, "result": "unknown"}
    if path == "/typed": return 200, {"version": 2, "data": list(typed.values())}
    return 404, {"version": 2, "error": "not_found"}

def serve(c):
    r = c.makefile("rb")
    while (line := r.readline().decode().strip()):
        head = {}
        while (l := r.readline().decode().strip()): k, _, v = l.partition(":"); head[k.lower()] = v.strip()
        method, target, _ = line.split(" "); body = r.read(int(head.get("content-length", 0)))
        status, answer = reply(method, target, head, body); data = json.dumps(answer).encode()
        c.sendall(f"HTTP/1.1 {status} X\r\nContent-Type: application/json\r\nContent-Length: {len(data)}\r\n\r\n".encode() + data)

s = socket.create_server(("127.0.0.1", 0)); x = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); x.load_cert_chain(cert, key)
with open(port_file + ".new", "w") as f: f.write(str(s.getsockname()[1]))
os.rename(port_file + ".new", port_file)
def one(c):
    try:
        with x.wrap_socket(c, server_side=True) as t: serve(t)
    except (OSError, ssl.SSLError): pass
while True: threading.Thread(target=one, args=(s.accept()[0],), daemon=True).start()
