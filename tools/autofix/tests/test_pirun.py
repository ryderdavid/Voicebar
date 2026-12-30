"""The loop around pi, with a small script in its place that speaks the same protocol."""
import json
import os
import pathlib
import sys
import tempfile
import unittest

from autofix import pirun

GOAL = {"type": "message_end", "message": {"role": "custom", "customType": "goal", "content": "Goal met: yes", "details": {"kind": "met"}}}


class Work(unittest.TestCase):
    def run_pi(self, script, **more):
        with tempfile.TemporaryDirectory() as folder, open(os.devnull, "w") as log:
            path = pathlib.Path(folder, "pi.py")
            path.write_text("import json, sys, time\nfirst = json.loads(sys.stdin.readline())\ndef say(o): print(json.dumps(o), flush=True)\n" + script)
            return pirun.work([sys.executable, str(path)], folder, "/goal x", dict(os.environ), log, look=0.2, **more)

    def test_met(self):
        self.assertEqual(("met", "Goal met: yes"), self.run_pi(f"assert first['message'] == '/goal x'\nsay({GOAL!r})\nsys.stdin.read()\n"))

    def test_ended_early(self):
        self.assertEqual("broken", self.run_pi("sys.exit(1)\n")[0])

    def test_a_hiccup_while_asking_whether_the_issue_is_open_doesnt_stop_it(self):
        asked = []

        def away():
            asked.append(1)
            raise RuntimeError("no network")
        self.assertEqual("met", self.run_pi(f"time.sleep(1.5)\nsay({GOAL!r})\nsys.stdin.read()\n", cancelled=away)[0])
        self.assertGreater(len(asked), 1)

    def test_a_closed_issue_stops_it(self):
        self.assertEqual("cancelled", self.run_pi("sys.stdin.read()\n", cancelled=lambda: True)[0])

    def test_one_that_says_nothing_is_stopped(self):
        self.assertEqual("broken", self.run_pi("sys.stdin.read()\n", silent_minutes=0.01)[0])


if __name__ == "__main__":
    unittest.main()
