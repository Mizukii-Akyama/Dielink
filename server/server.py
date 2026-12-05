#!/usr/bin/env python3
"""Сервер магазина приложений Dielink. Только стандартная библиотека Python 3.9+."""
import hmac
import json
import os
import secrets
import sqlite3
import zipfile
from contextlib import closing
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

MAX_SIZE = 8 * 1024 * 1024 * 1024  # 8 ГБ
LIMITS = {"name": 80, "version": 30, "author": 80, "description": 2000}


class Store:
    def __init__(self, root):
        self.files = Path(root) / "apks"
        self.files.mkdir(parents=True, exist_ok=True)
        self.db_path = Path(root) / "dielink.db"
        with closing(self.connect()) as db, db:
            db.execute("""CREATE TABLE IF NOT EXISTS apps(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL, version TEXT NOT NULL,
                author TEXT NOT NULL, description TEXT NOT NULL,
                file TEXT NOT NULL, size INTEGER NOT NULL,
                downloads INTEGER NOT NULL DEFAULT 0,
                created TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP)""")

    def connect(self):
        db = sqlite3.connect(self.db_path, timeout=10)
        db.row_factory = sqlite3.Row
        return db

    def search(self, query):
        with closing(self.connect()) as db:
            rows = db.execute(
                "SELECT id,name,version,author,description,size,downloads,created "
                "FROM apps ORDER BY id DESC").fetchall()
        # Фильтруем в Python: LIKE в SQLite не различает регистр только для латиницы.
        q = query.strip().casefold()
        return [dict(r) for r in rows
                if q in f"{r['name']} {r['author']} {r['description']}".casefold()]

    def add(self, meta, file, size):
        with closing(self.connect()) as db, db:
            return db.execute(
                "INSERT INTO apps(name,version,author,description,file,size) VALUES(?,?,?,?,?,?)",
                (meta["name"], meta["version"], meta["author"], meta["description"], file, size),
            ).lastrowid

    def delete(self, app_id):
        with closing(self.connect()) as db, db:
            row = db.execute("SELECT file FROM apps WHERE id=?", (app_id,)).fetchone()
            if not row:
                return False
            (self.files / row["file"]).unlink(missing_ok=True)
            db.execute("DELETE FROM apps WHERE id=?", (app_id,))
            return True

    def take_download(self, app_id):
        with closing(self.connect()) as db, db:
            row = db.execute("SELECT file,size FROM apps WHERE id=?", (app_id,)).fetchone()
            if row:
                db.execute("UPDATE apps SET downloads=downloads+1 WHERE id=?", (app_id,))
            return row


def is_apk(path):
    try:
        with zipfile.ZipFile(path) as z:
            return "AndroidManifest.xml" in z.namelist()
    except (zipfile.BadZipFile, OSError):
        return False


def make_handler(store, token):
    class Handler(BaseHTTPRequestHandler):
        timeout = 60

        def reply(self, code, data):
            body = json.dumps(data, ensure_ascii=False).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def authorized(self):
            sent = self.headers.get("X-Token", "")
            return hmac.compare_digest(sent.encode(), token.encode())

        def reject(self, code, message):
            """Дочитывает тело запроса и отвечает ошибкой, иначе клиент увидит Broken pipe."""
            try:
                left = min(int(self.headers.get("Content-Length", "0")), MAX_SIZE)
            except ValueError:
                left = 0
            while left > 0:
                chunk = self.rfile.read(min(left, 65536))
                if not chunk:
                    break
                left -= len(chunk)
            self.reply(code, {"error": message})

        def do_DELETE(self):
            parts = urlparse(self.path).path.strip("/").split("/")
            if not self.authorized():
                return self.reply(401, {"error": "Неверный ключ владельца"})
            if len(parts) == 3 and parts[:2] == ["api", "apps"] \
                    and parts[2].isascii() and parts[2].isdigit() and len(parts[2]) < 10 \
                    and store.delete(int(parts[2])):
                return self.reply(200, {"deleted": int(parts[2])})
            self.reply(404, {"error": "Не найдено"})

        def do_GET(self):
            url = urlparse(self.path)
            parts = url.path.strip("/").split("/")
            if parts == ["api", "apps"]:
                return self.reply(200, store.search(parse_qs(url.query).get("q", [""])[0]))
            if len(parts) == 4 and parts[:2] == ["api", "apps"] and parts[3] == "download" \
                    and parts[2].isascii() and parts[2].isdigit() and len(parts[2]) < 10:
                row = store.take_download(int(parts[2]))
                if row and (store.files / row["file"]).is_file():
                    self.send_response(200)
                    self.send_header("Content-Type", "application/vnd.android.package-archive")
                    self.send_header("Content-Length", str(row["size"]))
                    self.end_headers()
                    with open(store.files / row["file"], "rb") as f:
                        while chunk := f.read(65536):
                            self.wfile.write(chunk)
                    return
            self.reply(404, {"error": "Не найдено"})

        def do_POST(self):
            url = urlparse(self.path)
            if url.path != "/api/apps":
                return self.reply(404, {"error": "Не найдено"})
            if not self.authorized():
                return self.reject(401, "Публиковать может только владелец: нужен ключ")
            query = parse_qs(url.query)
            meta = {k: query.get(k, [""])[0].strip()[:n] for k, n in LIMITS.items()}
            if not meta["name"] or not meta["version"]:
                return self.reject(400, "Укажите название и версию")
            try:
                size = int(self.headers.get("Content-Length", "0"))
            except ValueError:
                size = 0
            if not 0 < size <= MAX_SIZE:
                return self.reply(413, {"error": "Файл пустой или больше 8 ГБ"})
            file = secrets.token_hex(16) + ".apk"
            path = store.files / file
            saved = False
            try:
                left = size
                with open(path, "wb") as out:
                    while left:
                        chunk = self.rfile.read(min(left, 65536))
                        if not chunk:
                            break
                        out.write(chunk)
                        left -= len(chunk)
                if left or not is_apk(path):
                    return self.reply(400, {"error": "Это не APK-файл"})
                app_id = store.add(meta, file, size)
                saved = True
                self.reply(201, {"id": app_id})
            finally:
                if not saved:
                    path.unlink(missing_ok=True)

    return Handler


def main():
    root = Path(os.environ.get("DIELINK_DATA", Path(__file__).parent / "data"))
    store = Store(root)
    token = os.environ.get("DIELINK_TOKEN")
    if not token:
        token_file = root / "token.txt"
        if not token_file.exists():
            token_file.write_text(secrets.token_urlsafe(12))
        token = token_file.read_text().strip()
    port = int(os.environ.get("PORT", "8000"))
    print(f"Dielink: http://0.0.0.0:{port}\nКлюч загрузки: {token}", flush=True)
    ThreadingHTTPServer(("0.0.0.0", port), make_handler(store, token)).serve_forever()


if __name__ == "__main__":
    main()
