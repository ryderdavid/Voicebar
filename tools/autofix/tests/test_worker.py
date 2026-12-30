"""The sandbox itself: what is denied is really denied. (Runs macOS' own sandbox.)"""
import os
import pathlib
import subprocess
import tempfile
import unittest

from autofix import worker
from autofix.config import Config


class Sandbox(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(dir=pathlib.Path.home())   # in the home folder, where writing is denied
        self.addCleanup(folder.cleanup)
        self.root = pathlib.Path(folder.name).resolve()
        self.config = Config(repo="o/r", owner="o", checkout=str(self.root / "checkout"), report_secret="", wake_secret="", signer_sha256="",
                             service_account=str(self.root / "account.json"), state=str(self.root / "state"), scratch=str(self.root / "scratch"))
        self.clone = self.root / "checkout/.worktrees/issue-7"
        for path in (self.clone, self.root / "key", self.config.state_dir / "inbox", self.root / "other"):
            path.mkdir(parents=True)
        (self.root / "checkout/local.properties").write_text(f"bk.signingDir={self.root}/key\n")
        for path in ("key/a.jks", "account.json", "state/inbox/report.json", "other/readable"):
            (self.root / path).write_text("content")
        self.cache = worker.caches(self.config, "check")

    def may(self, command, wrap):
        return subprocess.run(wrap(["/bin/sh", "-c", command]), cwd=self.clone, capture_output=True).returncode == 0

    def test_agent_and_tests(self):
        for wrap in (lambda a: worker.agent(self.config, self.clone, a), lambda a: worker.check(self.config, self.clone, self.cache, a)):
            for path in ("key/a.jks", "account.json", "state/inbox/report.json"):
                self.assertFalse(self.may(f"cat {self.root}/{path}", wrap), path)
            self.assertTrue(self.may(f"cat {self.root}/other/readable", wrap))
            self.assertFalse(self.may(f"touch {self.root}/other/x", wrap))
            self.assertFalse(self.may("/usr/bin/security list-keychains", wrap))
            self.assertTrue(self.may("touch here", wrap))

    def test_the_tests_cant_read_pis_login(self):
        if (worker.PI / "auth.json").exists():
            self.assertFalse(self.may(f"head -c 1 {worker.PI}/auth.json", lambda a: worker.check(self.config, self.clone, self.cache, a)))

    def test_no_secrets_in_the_environment(self):
        env = worker.environment(self.config, self.cache, {"PATH": "/bin", "MY_TOKEN": "x", "GH_HOST": "x", "SOME_API_KEY": "x"})
        self.assertEqual("/bin", env["PATH"])
        for name in ("MY_TOKEN", "GH_HOST", "SOME_API_KEY"):
            self.assertNotIn(name, env)


if __name__ == "__main__":
    unittest.main()
