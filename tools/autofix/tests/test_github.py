import json
import unittest

from autofix.config import Config
from autofix.github import MARK, GitHub


class FileOnce(unittest.TestCase):
    def setUp(self):
        self.hub = GitHub(Config(repo="o/r", owner="o", checkout="", report_secret="", wake_secret="", signer_sha256="", service_account=""))
        self.there, self.created = [], 0

        def gh(*args):
            if args[0] == "api":
                self.assertIn("creator=o&state=all", args[2])
                return "\n".join(json.dumps(i) for i in self.there) + "\n"
            self.created += 1
            return "https://github.com/o/r/issues/300\n"
        self.hub._gh = gh

    def test_an_issue_filed_before_the_answer_got_lost_is_found_however_old_and_whatever_its_label(self):
        self.there = [[n, None] for n in range(299, 100, -1)] + [[7, "text\n\n" + MARK % "abc"]]
        self.assertEqual(7, self.hub.file("abc", "t", "b"))
        self.assertEqual(0, self.created)

    def test_a_new_one_is_created(self):
        self.there = [[7, MARK % "other"]]
        self.assertEqual(300, self.hub.file("abc", "t", "b"))
        self.assertEqual(1, self.created)

    def test_a_release_that_was_held_up_isnt_the_latest(self):
        seen = []
        def gh(*args):
            seen.append(args)
            return json.dumps([{"tagName": "v1.10.170"}, {"tagName": "v1.9.300"}])
        self.hub._gh = gh
        self.hub.publish("v1.10.169", "sha", "t", "n", [])
        self.assertIn("--latest=false", seen[-1])
        self.hub.publish("v1.10.171", "sha", "t", "n", [])
        self.assertIn("--latest=true", seen[-1])


if __name__ == "__main__":
    unittest.main()
