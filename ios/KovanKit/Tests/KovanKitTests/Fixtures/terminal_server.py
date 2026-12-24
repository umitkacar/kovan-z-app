"""A real TLS WebSocket server for ComputerTerminalTests. It checks the signature with openssl over the raw request
line, as a host must. The `pin` in the query chooses what it does. argv: cert key port-file public-key.pem fingerprint"""
import base64, hashlib, json, os, socket, ssl, struct, subprocess, sys, tempfile, threading, time, urllib.parse
cert, key, port_file, public_pem, fingerprint = sys.argv[1:6]
device = (sys.argv[6:] + ["phone-1"])[0]   # an Android phone is called by 16 signs

def frame(op, data):
    n = len(data)
    return bytes([0x80 | op]) + (bytes([n]) if n < 126 else b"\x7e" + struct.pack(">H", n) if n < 65536 else b"\x7f" + struct.pack(">Q", n)) + data

def signed(line, head):
    method, target, _ = line.split(" ")
    path, _, query = target.partition("?")
    text = "\n".join(["kovan-app-v2", fingerprint, method, path, query, head["kovan-time"], head["kovan-nonce"], hashlib.sha256(b"").hexdigest()])
    raw = head["kovan-signature"]
    with tempfile.NamedTemporaryFile(delete=False) as f: f.write(base64.urlsafe_b64decode(raw + "=" * (-len(raw) % 4)))
    good = subprocess.run(["/usr/bin/openssl", "dgst", "-sha256", "-verify", public_pem, "-signature", f.name], input=text.encode(), capture_output=True).returncode == 0
    os.unlink(f.name)
    return good and head["kovan-device"] == device and len(head["kovan-nonce"]) == 22

def serve(c):
    r = c.makefile("rb"); line = r.readline().decode().strip(); head = {}
    while (l := r.readline().decode().strip()): k, _, v = l.partition(":"); head[k.lower()] = v.strip()
    q = dict(urllib.parse.parse_qsl(line.split(" ")[1].partition("?")[2])); do = q["pin"]
    if do == "hangs-up": c.sendall(b"HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n"); return   # without a word about it, as the host
    if not signed(line, head) or do == "stranger":
        c.sendall(b"HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); return
    if do == "old": c.sendall(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); return
    accept = base64.b64encode(hashlib.sha1((head["sec-websocket-key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
    c.sendall(f"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: {accept}\r\n\r\n".encode())
    say = lambda **w: c.sendall(frame(1, json.dumps(w).encode()))
    if do == "refused": say(t="end", why="refused", refusal="split"); r.read(1); return
    if do == "silent": threading.Event().wait(120); return
    say(t="open", columns=120, rows=40); say(t="weather", sun=True); c.sendall(frame(1, b"no json"))
    if do == "ended": c.sendall(frame(2, b"last line")); say(t="end", why="agent_ended"); r.read(1); return
    if do == "drop": c.sendall(frame(2, b"half")); c.shutdown(socket.SHUT_RDWR); return
    if do == "present":
        say(t="present", bytes=120); say(t="present"); say(t="present", bytes=-1); say(t="end", why="agent_ended"); r.read(1); return
    if do == "fits":
        say(t="open", columns=120, rows=40, fits=True); say(t="fitted"); say(t="fitted", on=True); say(t="fitted", on=False)
        say(t="fitted", on=False, why="changed"); say(t="fitted", on=False, why="unseen"); say(t="fitted", on=False, why="tomorrow")
        say(t="end", why="agent_ended"); r.read(1); return
    if do == "shell":
        say(t="open", columns=80, rows=24, fits=True, shell=True); say(t="open", shell=False); say(t="end", why="agent_ended"); r.read(1); return
    if do == "stall": time.sleep(4)   # nothing is read, so the phone gets rid of nothing
    if do == "sizes":
        say(t="pane", columns=200, rows=50); c.sendall(frame(2, b"wide")); say(t="pane", columns=0, rows=50); say(t="pane", columns=80); say(t="pane", columns=90, rows=20); say(t="end", why="agent_ended"); r.read(1); return
    c.sendall(frame(2, json.dumps(q, sort_keys=True).encode()))
    while True:
        h = r.read(2)
        if len(h) < 2: return
        op, n = h[0] & 15, h[1] & 127
        if n == 126: n = struct.unpack(">H", r.read(2))[0]
        elif n == 127: n = struct.unpack(">Q", r.read(8))[0]
        m = r.read(4); d = bytes(b ^ m[i % 4] for i, b in enumerate(r.read(n)))
        if op == 8: return
        if op == 9: c.sendall(frame(10, d)); continue
        if op == 1: c.sendall(frame(2, b"text " + d))
        if op == 2:
            age = time.time() * 1000 - struct.unpack(">Q", d[:8])[0]; d = d[8:]
            c.sendall(frame(2, b"%s %d " % (b"keys" if -1000 < age < 2000 else b"late", len(d)) + d[:64]))

s = socket.create_server(("127.0.0.1", 0)); x = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); x.load_cert_chain(cert, key)
with open(port_file + ".new", "w") as f: f.write(str(s.getsockname()[1]))
os.rename(port_file + ".new", port_file)
def one(c):
    try:
        with x.wrap_socket(c, server_side=True) as t: serve(t)
    except (OSError, ssl.SSLError): pass
while True: threading.Thread(target=one, args=(s.accept()[0],), daemon=True).start()
