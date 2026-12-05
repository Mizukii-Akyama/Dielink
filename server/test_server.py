import io
import json
import tempfile
import threading
import unittest
import zipfile
from http.server import ThreadingHTTPServer
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

import server


class ServerTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.store = server.Store(self.tmp.name)
        handler = server.make_handler(self.store, "secret")
        handler.log_message = lambda *a: None
        self.http = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=self.http.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.http.server_port}/api/apps"
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as z:
            z.writestr("AndroidManifest.xml", "x")
        self.apk = buf.getvalue()

    def tearDown(self):
        self.http.shutdown()
        self.http.server_close()
        self.tmp.cleanup()

    def upload(self, body, token="secret", name="Калькулятор"):
        url = self.base + "?" + urlencode({"name": name, "version": "1.0"})
        return urlopen(Request(url, data=body, headers={"X-Token": token}))

    def search(self, q):
        return json.load(urlopen(self.base + "?" + urlencode({"q": q})))

    def test_upload_search_download(self):
        app_id = json.load(self.upload(self.apk))["id"]
        self.assertEqual(self.search("КАЛЬК")[0]["id"], app_id)
        self.assertEqual(self.search("нет такого"), [])
        self.assertEqual(urlopen(f"{self.base}/{app_id}/download").read(), self.apk)
        self.assertEqual(self.search("")[0]["downloads"], 1)

    def test_rejects_bad_requests(self):
        for kwargs, code in (({"body": self.apk, "token": "bad"}, 401),
                             ({"body": b"not an apk"}, 400),
                             ({"body": self.apk, "name": ""}, 400)):
            with self.assertRaises(HTTPError) as err:
                self.upload(**kwargs)
            self.assertEqual(err.exception.code, code)
        self.assertEqual(self.search(""), [])
        self.assertEqual(list(self.store.files.iterdir()), [])

    def test_large_upload_without_key_gets_clear_error(self):
        with self.assertRaises(HTTPError) as err:
            self.upload(b"x" * (30 * 1024 * 1024), token="")
        self.assertEqual(err.exception.code, 401)
        self.assertIn("ключ", json.load(err.exception)["error"])

    def delete(self, app_id, token):
        return urlopen(Request(f"{self.base}/{app_id}", method="DELETE", headers={"X-Token": token}))

    def test_delete(self):
        first = json.load(self.upload(self.apk))["id"]
        second = json.load(self.upload(self.apk))["id"]
        for app_id, token, code in ((first, "bad", 401), (999, "secret", 404)):
            with self.assertRaises(HTTPError) as err:
                self.delete(app_id, token)
            self.assertEqual(err.exception.code, code)
        self.delete(first, "secret")
        self.assertEqual([a["id"] for a in self.search("")], [second])
        self.assertEqual(len(list(self.store.files.iterdir())), 1)

    def test_missing_app(self):
        with self.assertRaises(HTTPError) as err:
            urlopen(f"{self.base}/999/download")
        self.assertEqual(err.exception.code, 404)


if __name__ == "__main__":
    unittest.main()
