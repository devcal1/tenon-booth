import json
import tempfile
import threading
import unittest
import urllib.error
import urllib.request

from printagent.jobs import JobQueue
from printagent.printer import FakePrinter
from printagent.server import make_server

PNG = b"\x89PNG\r\n\x1a\n" + b"0" * 100


class ServerTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.printer = FakePrinter(remaining=50)
        cls.q = JobQueue(cls.printer, tempfile.mkdtemp())
        cls.q.start()
        cls.srv = make_server(cls.q, "secret", host="127.0.0.1", port=0)
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()
        cls.base = f"http://127.0.0.1:{cls.srv.server_address[1]}"

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.q.stop()

    def call(self, method, path, body=None, token="secret"):
        req = urllib.request.Request(self.base + path, data=body, method=method)
        if token:
            req.add_header("Authorization", f"Bearer {token}")
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                return r.status, json.loads(r.read())
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read())

    def test_health_needs_no_token(self):
        self.assertEqual(200, self.call("GET", "/health", token=None)[0])

    def test_token_required(self):
        self.assertEqual(401, self.call("GET", "/v1/status", token="wrong")[0])
        self.assertEqual(401, self.call("GET", "/v1/status", token=None)[0])

    def test_status(self):
        code, s = self.call("GET", "/v1/status")
        self.assertEqual(200, code)
        self.assertIn(s["state"], ("ready", "busy"))
        self.assertEqual(4.0, s["media_width"])

    def test_submit_and_poll(self):
        code, j = self.call("PUT", "/v1/jobs/abc-1?mode=4x6-div2&copies=2", PNG)
        self.assertEqual(201, code)
        for _ in range(100):
            code, j = self.call("GET", "/v1/jobs/abc-1")
            if j["state"] == "done":
                break
            threading.Event().wait(0.02)
        self.assertEqual(("done", 2), (j["state"], j["printed"]))
        self.assertEqual(200, self.call("PUT", "/v1/jobs/abc-1?mode=4x6-div2&copies=2", PNG)[0])

    def test_rejects_non_images_and_missing_mode(self):
        self.assertEqual(415, self.call("PUT", "/v1/jobs/x1?mode=4x6", b"hello")[0])
        self.assertEqual(400, self.call("PUT", "/v1/jobs/x2", PNG)[0])
        self.assertEqual(404, self.call("PUT", "/v1/jobs/../etc?mode=4x6", PNG)[0])

    def test_unknown_job(self):
        self.assertEqual(404, self.call("GET", "/v1/jobs/nope")[0])

    def test_fake_hook_sets_out_of_paper(self):
        code, s = self.call("POST", "/v1/fake", json.dumps({"code": 1100}).encode())
        self.assertEqual(("needs_staff", "out_of_paper"), (s["state"], s["problem"]))
        self.call("POST", "/v1/fake", json.dumps({"code": 0}).encode())


if __name__ == "__main__":
    unittest.main()
