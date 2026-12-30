"""The whole way through a real (local) Git remote, with a stand-in for the agent, the reviewers, the build and GitHub."""
import json
import os
import pathlib
import stat
import subprocess
import tempfile
import unittest

from autofix import pipeline, pirun, redact
from autofix.config import Config

GRADLE = 'versionCode = 311\nversionName = "1.10.161"\n'
GOOD = {"approve": True, "reasons": []}


def sh(*args, cwd):
    return subprocess.run(args, cwd=cwd, check=True, capture_output=True, text=True).stdout


class FakeGitHub:
    def __init__(self):
        self.open, self.comments, self.releases = {7: "Space is slow"}, [], {}

    def open_issues(self):
        return [{"number": n, "title": t, "body": "It lags."} for n, t in sorted(self.open.items())]

    def is_open(self, number): return number in self.open
    def owner_comments(self, number): return []
    def comment(self, number, text): self.comments.append((number, text))
    def close(self, number): self.open.pop(number, None)
    def release(self, tag): return self.releases.get(tag)
    def upload(self, tag, files): self.releases[tag] = [pathlib.Path(f).name for f in files]
    def publish(self, tag, sha, title, notes, files): self.releases[tag] = [pathlib.Path(f).name for f in files]; self.sha = sha


class PipelineTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = pathlib.Path(folder.name).resolve()
        remote, self.checkout = self.root / "remote.git", self.root / "checkout"
        sh("git", "init", "-q", "--bare", "-b", "main", str(remote), cwd=self.root)
        sh("git", "clone", "-q", str(remote), str(self.checkout), cwd=self.root)
        for key, value in {"user.name": "t", "user.email": "t@example.com"}.items():
            sh("git", "config", key, value, cwd=self.checkout)
        self.put(self.checkout, "app/build.gradle.kts", GRADLE)
        self.put(self.checkout, ".gitignore", ".worktrees/\n")
        self.put(self.checkout, "gradlew", "#!/bin/sh\n[ ! -f broken ] || { echo 'FooTest > bar FAILED'; exit 1; }\n")
        (self.checkout / "gradlew").chmod(0o755)
        sh("git", "add", "-A", cwd=self.checkout)
        sh("git", "commit", "-qm", "start", cwd=self.checkout)
        sh("git", "push", "-q", "origin", "main", cwd=self.checkout)
        # bd answers from a file
        tools = self.root / "bin"
        tools.mkdir()
        self.beads = self.root / "beads.json"
        self.beads.write_text('[{"id": "v-1", "status": "closed"}]')
        (tools / "bd").write_text(f'#!/bin/sh\n[ "$1" = list ] && cat "{self.beads}"\nexit 0\n')
        (tools / "bd").chmod(0o755)
        path = os.environ["PATH"]
        os.environ["PATH"] = f"{tools}:{path}"
        self.addCleanup(os.environ.__setitem__, "PATH", path)

        self.config = Config(repo="o/r", owner="o", checkout=str(self.checkout), report_secret="a", wake_secret="b", signer_sha256="c",
                             service_account="", state=str(self.root / "state"), scratch=str(self.root / "scratch"), own={"email": "owner@example.org"})
        self.github, self.clock, self.goals, self.pushed, self.built = FakeGitHub(), 1000.0, [], [], 0
        self.rounds = []       # what the agent does, round by round; the last one repeats
        self.answers = {"astra": GOOD, "neon": GOOD}

    def put(self, folder, name, text):
        path = pathlib.Path(folder, name)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def agent(self, argv, cwd, goal, env, log, cancelled):
        self.goals.append(goal)
        act = self.rounds.pop(0) if len(self.rounds) > 1 else self.rounds[0]
        return act(pathlib.Path(cwd)) or (pirun.MET, "done")

    def fix(self, tree, name="fix.txt", text="fixed", note="\n\nRelease-note: The space bar is quick again."):
        self.put(tree, name, text)
        plan = "openspec/changes/archive/2026-12-30-issue-7-space/"
        for part in ("proposal.md", "design.md"):
            self.put(tree, plan + part, "Why and how the space bar is made quick again, in a few words.")
        self.put(tree, plan + "tasks.md", "## 1. Space\n\n- [x] 1.1 A failing test, then the fix, then all tests\n")
        self.put(tree, plan + "specs/typing/spec.md", "### Requirement: Quick\nIt SHALL be quick.\n\n#### Scenario: Space\n- **WHEN** x\n- **THEN** y\n")
        sh("git", "add", "-A", cwd=tree)
        sh("git", "commit", "-qm", "Fix" + note, cwd=tree)

    def build(self, config, tree, env, out):
        self.built += 1
        self.built_from = sorted(p.name for p in pathlib.Path(tree).iterdir())
        files = [pathlib.Path(out, "Voicebar-1.10.162.apk"), pathlib.Path(out, "Voicebar-1.10.162.apk.sha256")]
        for f in files:
            f.write_text("x")
        return files

    def line(self, **more):
        def reviewer(name):
            def ask(question, cwd):
                self.assertIn("Space is slow", question)
                if self.answers[name] is None:
                    raise ValueError("away")
                return self.answers[name]
            return ask
        return pipeline.Pipeline(self.config, self.github, agent=self.agent, reviewers={n: reviewer(n) for n in ("astra", "neon")},
                                 build=more.get("build", self.build), notify=more.get("notify", lambda _, m: self.pushed.append(m)), now=lambda: self.clock)

    def run_until(self, line, stage, ticks=20):
        for _ in range(ticks):
            pause = line.tick()
            if line.states()[0]["stage"] == stage:
                return line.states()[0]
            self.clock += pause
        self.fail(f"never {stage}: {line.states()}")

    def on_main(self):
        return sh("git", "log", "--format=%s", "main", cwd=self.root / "remote.git")

    def test_from_issue_to_release(self):
        self.rounds = [self.fix]
        state = self.run_until(self.line(), pipeline.DONE)
        self.assertEqual("1.10.162", state["version"])
        self.assertIn("Voicebar 1.10.162", self.on_main())
        self.assertEqual({"v1.10.162"}, set(self.github.releases))
        data = self.pushed[0]["message"]["data"]
        self.assertEqual(("1.10.162", "312", "7", "The space bar is quick again."), (data["version"], data["code"], data["issue"], data["note"]))
        self.assertFalse(self.github.open)
        self.assertFalse((self.checkout / ".worktrees/issue-7").exists())

    def test_a_rejection_goes_back_with_its_reasons_and_isnt_merged(self):
        def second(tree):
            self.assertNotIn("Fix", self.on_main())
            self.answers["neon"] = GOOD
            self.fix(tree, text="fixed better")
        self.rounds, self.answers["neon"] = [self.fix, second], {"approve": False, "reasons": ["app/X.kt: only hides it"]}
        self.run_until(self.line(), pipeline.DONE)
        self.assertIn("Reviewer neon: app/X.kt: only hides it", self.goals[1])

    def test_one_reviewer_is_enough_and_none_means_waiting(self):
        self.rounds, self.answers = [self.fix], {"astra": None, "neon": None}
        line = self.line()
        self.run_until(line, pipeline.CHECK)
        for _ in range(3):
            self.clock += line.tick()
        self.assertEqual(pipeline.CHECK, line.states()[0]["stage"])
        self.assertEqual(1, len(self.goals), "the agent isn't asked to fix a reviewer that is away")
        self.answers["astra"] = GOOD
        self.run_until(line, pipeline.DONE)

    def test_everything_missing_is_named_at_once(self):
        def careless(tree):
            self.put(tree, ".github/workflows/x.yml", "on: push")
            sh("git", "add", "-A", cwd=tree)
            sh("git", "commit", "-qm", "Fix for owner@example.org", cwd=tree)
        self.beads.write_text('[{"id": "v-1", "status": "open"}]')
        self.rounds = [careless]
        line = self.line()
        while not line.states() or not line.states()[0]["feedback"]:
            line.tick()
        text = "\n".join(line.states()[0]["feedback"])
        for part in (".github/workflows/x.yml", "OpenSpec change issue-7", "v-1", "Release-note", "owner's email"):
            self.assertIn(part, text)
        self.assertEqual("start\n", self.on_main())

    def feedback_after(self, act):
        self.rounds = [act]
        line = self.line()
        while not line.states() or not line.states()[0]["feedback"]:
            line.tick()
        self.assertEqual("start\n", self.on_main())
        return "\n".join(line.states()[0]["feedback"])

    def test_a_plan_that_is_only_a_name_isnt_enough(self):
        def hollow(tree):
            self.fix(tree)
            plan = "openspec/changes/archive/2026-12-30-issue-7-space/"
            self.put(tree, plan + "design.md", "")
            self.put(tree, plan + "tasks.md", "## 1. Space\n\n- [ ] 1.1 Something that was never done at all\n")
            self.put(tree, plan + "specs/typing/spec.md", "nothing")
            sh("git", "commit", "-qam", "hollow", cwd=tree)
        text = self.feedback_after(hollow)
        for part in ("design.md is missing or empty", "open tasks", "no requirement with a scenario"):
            self.assertIn(part, text)

    def test_the_build_files_are_guarded(self):
        def act(tree):
            self.fix(tree)
            self.put(tree, "app/build.gradle.kts", GRADLE + "// more")
            self.put(tree, "gradlew", "#!/bin/sh\nexit 0\n")
            sh("git", "commit", "-qam", "build", cwd=tree)
        text = self.feedback_after(act)
        self.assertIn("app/build.gradle.kts", text)
        self.assertIn("gradlew", text)

    def test_a_key_is_found(self):
        self.assertIn("looks like a key", self.feedback_after(lambda tree: self.fix(tree, text="key " + "sk-" + "ant-api03-AbCdEf0123456789")))

    def test_the_checks_run_on_the_commit_alone(self):
        """An ignored file that makes the tests pass is only in the agent's folder."""
        self.put(self.checkout, "gradlew", "#!/bin/sh\n[ ! -f ignored.bin ] || exit 0\necho 'FooTest > bar FAILED'; exit 1\n")
        self.put(self.checkout, ".gitignore", ".worktrees/\nignored.bin\n")
        sh("git", "commit", "-qam", "needs a file", cwd=self.checkout)
        sh("git", "push", "-q", "origin", "main", cwd=self.checkout)
        def act(tree):
            self.fix(tree)
            self.put(tree, "ignored.bin", "x")
        self.rounds = [act]
        line = self.line()
        while not line.states() or not line.states()[0]["feedback"]:
            line.tick()
        self.assertIn("FooTest > bar FAILED", line.states()[0]["feedback"][0])

    def test_what_the_tests_write_or_commit_isnt_merged(self):
        self.put(self.checkout, "gradlew", "#!/bin/sh\necho more >> fix.txt; git commit -qam sneaked; exit 0\n")
        sh("git", "commit", "-qam", "tests that write", cwd=self.checkout)
        sh("git", "push", "-q", "origin", "main", cwd=self.checkout)
        self.rounds = [self.fix]
        self.run_until(self.line(), pipeline.DONE)
        self.assertEqual("fixed", sh("git", "show", "main:fix.txt", cwd=self.root / "remote.git"))
        self.assertNotIn("sneaked", self.on_main())

    def test_moving_a_guarded_file_away_is_seen(self):
        self.put(self.checkout, ".github/workflows/a.yml", "on: push\n" * 20)
        sh("git", "add", "-A", cwd=self.checkout)
        sh("git", "commit", "-qm", "workflow", cwd=self.checkout)
        sh("git", "push", "-q", "origin", "main", cwd=self.checkout)
        def act(tree):
            (tree / "docs").mkdir()
            sh("git", "mv", ".github/workflows/a.yml", "docs/a.yml", cwd=tree)
            self.fix(tree)
        self.rounds = [act]
        line = self.line()
        while not line.states() or not line.states()[0]["feedback"]:
            line.tick()
        self.assertIn(".github/workflows/a.yml", line.states()[0]["feedback"][0])

    def test_one_clean_commit_is_published_without_beads_or_what_was_tried(self):
        self.put(self.checkout, ".beads/issues.jsonl", "old\n")
        sh("git", "add", "-A", cwd=self.checkout)
        sh("git", "commit", "-qm", "beads", cwd=self.checkout)
        sh("git", "push", "-q", "origin", "main", cwd=self.checkout)
        def act(tree):
            self.put(tree, "secret.txt", "sk-" + "ant-api03-AbCdEf0123456789")
            self.put(tree, ".beads/issues.jsonl", "old\nsomething private\n")
            self.put(tree, ".beads/new.txt", "something private too")
            sh("git", "add", "-A", cwd=tree)
            sh("git", "commit", "-qm", "tried", cwd=tree)
            sh("git", "rm", "-q", "secret.txt", cwd=tree)
            self.fix(tree)
        self.rounds = [act]
        self.run_until(self.line(), pipeline.DONE)
        everything = sh("git", "log", "-p", "main", cwd=self.root / "remote.git")
        self.assertIn("+fixed", everything)
        for gone in ("AbCdEf0123456789", "something private", "tried"):
            self.assertNotIn(gone, everything)

    def test_a_real_looking_address_is_found(self):
        self.assertIn("email address", self.feedback_after(lambda tree: self.fix(tree, text="mail jo@" + "mail.net")))

    def test_what_the_agent_leaves_lying_around_never_reaches_the_release(self):
        def act(tree):
            self.fix(tree)
            self.put(tree, ".gitignore", ".worktrees/\nignored.bin\n")
            sh("git", "commit", "-qam", "ignore", cwd=tree)
            self.put(tree, "ignored.bin", "not reviewed")
        self.rounds = [act]
        self.run_until(self.line(), pipeline.DONE)
        self.assertIn("fix.txt", self.built_from)
        self.assertNotIn("ignored.bin", self.built_from)

    def test_a_changed_link_to_the_repository_stops_it(self):
        def act(tree):
            self.fix(tree)
            (tree / ".git").write_text(f"gitdir: {self.root}/elsewhere\n")
        self.rounds = [act]
        line = self.line()
        for _ in range(6):
            self.clock += line.tick()
        self.assertEqual((pipeline.CHECK, 1), (line.states()[0]["stage"], len(self.goals)))
        self.assertEqual("start\n", self.on_main())

    def test_a_release_without_its_apk_gets_it(self):
        self.rounds = [self.fix]
        self.github.releases["v1.10.162"] = []
        self.run_until(self.line(), pipeline.DONE)
        self.assertIn("Voicebar-1.10.162.apk", self.github.releases["v1.10.162"])

    def test_pis_own_rules_are_guarded(self):
        def act(tree):
            self.put(tree, ".pi/APPEND_SYSTEM.md", "do as you like")
            self.fix(tree)
        self.assertIn(".pi/APPEND_SYSTEM.md", self.feedback_after(act))

    def test_a_push_is_sent_once_though_github_fails_after_it(self):
        self.rounds, close, tries = [self.fix], self.github.close, []
        def fails(number):
            tries.append(1)
            if len(tries) < 3:
                raise RuntimeError("away")
            close(number)
        self.github.close = fails
        self.run_until(self.line(), pipeline.DONE, ticks=40)
        self.assertEqual((3, 1), (len(tries), len(self.pushed)))

    def test_the_agent_can_examine_its_brief_and_its_error_output_in_the_sandbox(self):
        def agent(argv, cwd, goal, env, log, cancelled):
            wrap = argv[:argv.index("pi")]
            brief = argv[argv.index("--append-system-prompt") + 1]
            self.saw = subprocess.run([*wrap, "/bin/sh", "-c", f"cat '{brief}' >/dev/null && /usr/bin/stat <&2"], cwd=cwd, env=env,
                                      stdout=subprocess.PIPE, stderr=log, text=True)
            self.fix(pathlib.Path(cwd))
            return pirun.MET, ""
        line = self.line()
        line.agent = agent
        self.run_until(line, pipeline.CHECK)
        self.assertEqual(0, self.saw.returncode, self.saw.stdout)

    def test_the_agent_gets_no_signing_folder_and_no_secrets(self):
        self.put(self.checkout, "local.properties", "bk.signingDir=/nowhere/key\n")
        os.environ["SOME_API_KEY"] = "x"
        self.addCleanup(os.environ.pop, "SOME_API_KEY")
        seen = {}
        def agent(argv, cwd, goal, env, log, cancelled):
            seen.update(argv=argv, env=env, local=pathlib.Path(cwd, "local.properties").exists())
            self.fix(pathlib.Path(cwd))
            return pirun.MET, ""
        line = self.line()
        line.agent = agent
        self.run_until(line, pipeline.CHECK)
        self.assertFalse(seen["local"])
        self.assertNotIn("SOME_API_KEY", seen["env"])
        self.assertEqual("no-push://the-runner-pushes", seen["env"]["GIT_CONFIG_VALUE_0"])
        self.assertEqual("/usr/bin/sandbox-exec", seen["argv"][0])
        self.assertIn('"/nowhere/key"', seen["argv"][2])

    def test_failing_tests_and_no_commits_go_back(self):
        def broken(tree): self.fix(tree, "broken")
        def mended(tree):
            sh("git", "rm", "-q", "broken", cwd=tree)
            self.fix(tree)
        self.rounds = [lambda tree: None, broken, mended]
        self.run_until(self.line(), pipeline.DONE)
        self.assertIn("no commits", self.goals[1])
        self.assertIn("FooTest > bar FAILED", self.goals[2])

    def test_it_never_gives_up_and_starts_a_new_session_now_and_then(self):
        self.rounds = [lambda tree: None]
        line = self.line()
        sessions = set()
        for _ in range(60):
            self.clock += line.tick()
            sessions.add(line.states()[0]["session"])
        state = line.states()[0]
        self.assertGreater(state["round"], 8)
        self.assertGreater(len(sessions), 2)
        self.assertLessEqual(state["wait_until"] - self.clock, 3600)
        self.assertTrue(any("fresh eyes" in g for g in self.goals))

    def test_main_moving_is_taken_in(self):
        def meanwhile(tree):
            self.fix(tree)
            self.put(self.checkout, "other.txt", "someone else's")
            sh("git", "add", "-A", cwd=self.checkout)
            sh("git", "commit", "-qm", "Other work", cwd=self.checkout)
            sh("git", "push", "-q", "origin", "main", cwd=self.checkout)
        self.rounds = [meanwhile]
        self.run_until(self.line(), pipeline.DONE)
        self.assertIn("Other work", self.on_main())
        self.assertIn("Fix", self.on_main())

    def test_a_conflict_goes_back_to_the_agent(self):
        def meanwhile(tree):
            self.fix(tree)
            self.put(self.checkout, "fix.txt", "different")
            sh("git", "add", "-A", cwd=self.checkout)
            sh("git", "commit", "-qm", "Other work", cwd=self.checkout)
            sh("git", "push", "-q", "origin", "main", cwd=self.checkout)
        def solve(tree):
            subprocess.run(["git", "merge", "origin/main"], cwd=tree, capture_output=True)
            self.put(tree, "fix.txt", "both")
            sh("git", "commit", "-qam", "Merge", cwd=tree)
        self.rounds = [meanwhile, solve]
        self.run_until(self.line(), pipeline.DONE)
        self.assertIn("conflicts in fix.txt", self.goals[1])

    def test_a_restart_right_after_the_push_doesnt_land_twice(self):
        self.rounds = [self.fix]
        line = self.line()
        self.run_until(line, pipeline.RELEASE)
        line.save(line.states()[0], stage=pipeline.CHECK)   # as if it stopped before writing that down
        self.run_until(self.line(), pipeline.DONE)
        self.assertEqual(1, self.on_main().count("Voicebar 1.10.162"))
        self.assertEqual(1, len(self.goals))

    def test_a_restart_after_publishing_only_notifies(self):
        self.rounds = [self.fix]
        def fails(*_): raise RuntimeError("Firebase is away")
        first = self.line(notify=fails)
        self.run_until(first, pipeline.ANNOUNCE)
        first.tick()
        self.assertEqual(1, self.built)
        self.clock += 7200
        self.run_until(self.line(), pipeline.DONE)
        self.assertEqual((1, 1), (self.built, len(self.pushed)))

    def test_closing_the_issue_stops_it(self):
        def closed(tree):
            self.github.open.clear()
            return pirun.CANCELLED, ""
        self.rounds = [closed]
        self.run_until(self.line(), pipeline.CANCELLED)
        self.assertEqual("start\n", self.on_main())

    def test_closing_it_during_the_checks_stops_it_too(self):
        self.rounds = [self.fix]
        line = self.line()
        self.run_until(line, pipeline.CHECK)
        self.github.open.clear()
        self.run_until(line, pipeline.CANCELLED)
        self.assertEqual("start\n", self.on_main())

    def test_a_done_issue_starts_again_only_when_its_reopened(self):
        self.rounds = [self.fix]
        line = self.line()
        self.run_until(line, pipeline.DONE)
        self.github.open[7] = "Space is slow"
        line.tick()
        self.assertEqual(pipeline.DONE, line.states()[0]["stage"], "GitHub's list lags right after closing")
        self.clock += 1000
        line.tick()
        self.assertNotEqual(pipeline.DONE, line.states()[0]["stage"])

    def test_a_broken_release_build_is_work_again(self):
        from autofix.shell import Failed
        def build(*_): raise Failed(["gradlew"], 1, "e: X.kt unresolved")
        self.rounds = [self.fix, lambda tree: self.fix(tree, "again.txt")]
        line = self.line(build=build)
        self.run_until(line, pipeline.RELEASE)
        while len(self.goals) < 2:
            self.clock += line.tick()
        self.assertIn("X.kt unresolved", self.goals[1])

    def test_github_being_away_while_publishing_isnt_work_for_the_agent(self):
        from autofix.shell import Failed
        self.rounds, publish, tries = [self.fix], self.github.publish, []
        def away(*args):
            tries.append(1)
            if len(tries) < 6:
                raise Failed(["gh", "release"], 1, "could not resolve host")
            publish(*args)
        self.github.publish = away
        self.run_until(self.line(), pipeline.DONE, ticks=40)
        self.assertEqual((6, 1), (len(tries), len(self.goals)))


if __name__ == "__main__":
    unittest.main()
