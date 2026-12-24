"""A computer that gives one answer of the contract to every call, whatever is asked, for the Android tests.

    python3 says.py CERT KEY PORT_FILE ANSWER_FILE        ANSWER_FILE holds the name of a file of tests/contract/v2, looked at for each call"""
import json, ssl, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

cert, key, port_file, answer_file = sys.argv[1:5]
CONTRACT = Path(__file__).resolve().parents[4] / "tests" / "contract" / "v2"


class Door(BaseHTTPRequestHandler):
    def do_GET(self):  # noqa: N802
        reply = json.loads((CONTRACT / (Path(answer_file).read_text() + ".json")).read_text(encoding="utf-8"))["reply"]
        body = json.dumps(reply["body"]).encode()
        self.send_response(reply["status"])
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_):
        pass


server = ThreadingHTTPServer(("127.0.0.1", 0), Door)
context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
context.load_cert_chain(cert, key)
server.socket = context.wrap_socket(server.socket, server_side=True, do_handshake_on_connect=False)
written = Path(port_file + ".new")
written.write_text(str(server.server_port))
written.rename(port_file)
server.serve_forever()
