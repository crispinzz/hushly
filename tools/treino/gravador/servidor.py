"""Local recorder for the training phrases. Only listens on 127.0.0.1; nothing leaves the computer.

Usage: python servidor.py   → open http://localhost:8765
Each phrase goes to tools/treino/data/gravacoes/<id>.wav (16 kHz mono), with its details in gravacoes.json.
"""
import json
import os
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "data", "gravacoes")
INDEX = os.path.join(OUT, "gravacoes.json")
os.makedirs(OUT, exist_ok=True)
SAFE = re.compile(r"^[a-z0-9_-]{1,80}$")


def load():
    if os.path.exists(INDEX):
        return json.load(open(INDEX, encoding="utf-8"))
    return {"nomes": [], "falas": {}}


def save(db):
    tmp = INDEX + ".tmp"
    json.dump(db, open(tmp, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    os.replace(tmp, INDEX)


class H(BaseHTTPRequestHandler):
    def _send(self, code, body=b"", ctype="application/json"):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        self.path = self.path.split("?", 1)[0]  # "Play" requests /audio/x.wav?v=... to bypass the cache
        if self.path in ("/", "/index.html"):
            return self._send(200, open(os.path.join(HERE, "index.html"), "rb").read(), "text/html; charset=utf-8")
        if self.path == "/frases.json":
            return self._send(200, open(os.path.join(HERE, "frases.json"), "rb").read())
        if self.path == "/estado":
            return self._send(200, json.dumps(load(), ensure_ascii=False).encode())
        m = re.match(r"^/audio/([a-z0-9_-]+)\.wav$", self.path)
        if m and os.path.exists(os.path.join(OUT, m[1] + ".wav")):
            return self._send(200, open(os.path.join(OUT, m[1] + ".wav"), "rb").read(), "audio/wav")
        self._send(404)

    def do_PUT(self):
        n = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(n)
        if self.path == "/nomes":
            db = load()
            db["nomes"] = [str(x)[:40] for x in json.loads(body)][:3]
            save(db)
            return self._send(200, b"{}")
        m = re.match(r"^/fala/([a-z0-9_-]+)$", self.path)
        if not m or not SAFE.match(m[1]) or body[:4] != b"RIFF":
            return self._send(400)
        open(os.path.join(OUT, m[1] + ".wav"), "wb").write(body)
        db = load()
        db["falas"][m[1]] = {
            "texto": self.headers.get("X-Texto", ""), "grupo": self.headers.get("X-Grupo", ""),
            "como": self.headers.get("X-Como", ""), "onde": self.headers.get("X-Onde", ""),
            "nome": self.headers.get("X-Nome", ""), "segundos": round((len(body) - 44) / 32000, 2),
        }
        for k in ("texto", "como", "onde", "nome"):
            db["falas"][m[1]][k] = bytes.fromhex(db["falas"][m[1]][k]).decode("utf-8") if db["falas"][m[1]][k] else ""
        save(db)
        self._send(200, b"{}")

    def do_DELETE(self):
        m = re.match(r"^/fala/([a-z0-9_-]+)$", self.path)
        if not m:
            return self._send(400)
        p = os.path.join(OUT, m[1] + ".wav")
        if os.path.exists(p):
            os.remove(p)
        db = load()
        db["falas"].pop(m[1], None)
        save(db)
        self._send(200, b"{}")

    def log_message(self, *a):
        pass


if __name__ == "__main__":
    print("Recorder at http://localhost:8765  (Ctrl+C to quit)")
    ThreadingHTTPServer(("127.0.0.1", 8765), H).serve_forever()
