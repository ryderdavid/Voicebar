import json
import pathlib
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request

from autofix import server
from autofix.__main__ import Filer, missing
from autofix.config import Config

ID = "0f0e0d0c-0b0a-4908-8706-050403020100"


class ServerTest(unittest.TestCase):
    def setUp(self):
        config = Config(repo="o/r", owner="o", checkout="", report_secret="phone", wake_secret="actions", signer_sha256="", service_account="", port=0)
        self.reports, self.wakes = [], []
        self.server = server.Server(config, self.reports.append, lambda: self.wakes.append(1))
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def post(self, path, body, secret, stamp=None, sign=None):
        stamp = stamp or str(int(time.time()))
        headers = {"X-Voicebar-Time": stamp, "X-Voicebar-Signature": sign or server.signature(secret, stamp, body)}
        request = urllib.request.Request(f"http://127.0.0.1:{self.server.server_port}{path}", data=body, headers=headers)
        try:
            return urllib.request.urlopen(request, timeout=5).status
        except urllib.error.HTTPError as error:
            return error.code

    def test_a_signed_report_is_taken(self):
        body = json.dumps({"id": ID, "text": "Space lags", "facts": {"Android": "17"}}).encode()
        self.assertEqual(202, self.post("/report", body, "phone"))
        self.assertEqual("Space lags", self.reports[0]["text"])

    def test_everything_else_is_refused_and_does_nothing(self):
        body = json.dumps({"id": ID, "text": "Space lags"}).encode()
        old = str(int(time.time()) - 3600)
        self.assertEqual(404, self.post("/report", body, "wrong"))
        self.assertEqual(404, self.post("/report", body, "actions"), "the Actions secret can't file")
        self.assertEqual(404, self.post("/wake", b"{}", "phone"))
        self.assertEqual(404, self.post("/report", body, "phone", stamp=old), "a copy of an old message")
        self.assertEqual(404, self.post("/report", body, "phone", sign="0"))
        self.assertEqual(404, self.post("/other", body, "phone"))
        self.assertEqual(404, self.post("/report", b"x" * 70000, "phone"))
        self.assertEqual(400, self.post("/report", b'{"id": "../../x", "text": "abc"}', "phone"))
        self.assertEqual(([], []), (self.reports, self.wakes))

    def test_a_signed_wake_wakes(self):
        self.assertEqual(204, self.post("/wake", b'{"issue":7}', "actions"))
        self.assertEqual([1], self.wakes)

    def test_an_example_signature_the_phone_checks_too(self):
        self.assertEqual("efcabe126158887775caa64ceba35b9734f7839cae75b3517440dc283bee13a4", server.signature("secret", "1700000000", b'{"a":1}'))


class ReachTest(unittest.TestCase):
    def test_names_what_is_out_of_reach(self):
        with tempfile.TemporaryDirectory() as folder:
            config = Config(repo="o/r", owner="o", checkout=folder, report_secret="", wake_secret="", signer_sha256="", service_account="",
                            state=folder + "/state", scratch=folder + "/scratch")

            def look(command, cwd, minutes):
                if command[0] == "bd":
                    raise RuntimeError("no answer in 1 minutes")
            self.assertEqual(["Beads (no answer in 1 minutes)"], missing(config, look))
            self.assertEqual([], missing(config, lambda *a, **k: ""))


class FilerTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        config = Config(repo="o/r", owner="o", checkout="", report_secret="", wake_secret="", signer_sha256="", service_account="",
                        state=str(pathlib.Path(folder.name) / "state"))
        self.issues, self.answer = [], '{"title": "Space lags", "personal": ["Morgan"]}'
        github = type("G", (), {"file": lambda _, *a: self.issues.append(a) or 7})()
        self.filer = Filer(config, github, lambda: None, ask=lambda _: self.answer)
        self.report = {"id": ID, "text": "Space lags when I write Morgan at m@example.com", "facts": {"Android": "17"}}

    def test_filed_once_without_personal_details(self):
        self.filer.add(self.report)
        self.assertTrue(self.filer.file_all())
        self.filer.add(self.report)
        self.assertTrue(self.filer.file_all())
        [(report_id, title, body)] = self.issues
        self.assertEqual((ID, "Space lags"), (report_id, title))
        self.assertIn("I write [removed] at [email]", body)
        self.assertIn("- Android: 17", body)

    def test_waits_unpublished_while_the_second_check_cant_run(self):
        good, self.answer = self.answer, ""
        self.filer.add(self.report)
        self.assertFalse(self.filer.file_all())
        self.assertEqual([], self.issues)
        self.answer = good
        self.assertTrue(self.filer.file_all())
        self.assertEqual(1, len(self.issues))


if __name__ == "__main__":
    unittest.main()
