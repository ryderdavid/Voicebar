"""voicebar-autofix serve | status | push-test"""
import json
import sys
import threading
import time

from . import config as settings
from . import push, redact, worker
from .github import GitHub
from .pipeline import Pipeline, log, write
from .server import Server
from .shell import run


class Filer:
    """Turns stored reports into issues, one at a time. A report leaves the inbox only when its issue exists."""

    def __init__(self, config, github, filed, ask=redact.ask_pi):
        self.config, self.github, self.filed, self.ask = config, github, filed, ask
        self.inbox, self.event = config.state_dir / "inbox", threading.Event()

    def add(self, report):
        # nothing is kept of a report that was filed before, so one sent twice stays one
        if not (self.config.state_dir / "filed" / f"{report['id']}.json").exists():
            write(self.inbox / f"{report['id']}.json", report)
        self.event.set()

    def file_all(self):
        """False when something has to be tried again."""
        good = True
        for path in sorted(self.inbox.glob("*.json"), key=lambda p: p.stat().st_mtime):
            try:
                report = json.loads(path.read_text())
                title, text = redact.publishable(report["text"], self.config.own, self.ask)
                facts = "\n".join(f"- {k}: {redact.rules(v, self.config.own)}" for k, v in report["facts"].items())
                number = self.github.file(report["id"], title, f"{text}\n\n**Phone**\n{facts}")
                write(self.config.state_dir / "filed" / path.name, {"issue": number})
                path.unlink()
                log(f"report filed as #{number}")
                self.filed()
            except Exception as error:  # the other reports still get their turn
                good = False
                log(f"a report waits: {type(error).__name__}: {error}")
        return good

    def loop(self):
        while True:
            self.event.clear()
            self.event.wait(600 if self.file_all() else 60)


def missing(config, look=run):
    """What the service can't reach or start from where it runs. macOS keeps background jobs off external drives, which shows as a hang."""
    checkout, cache = config.checkout, worker.caches(config, "worker")
    tries = {"the repository": ["git", "-C", checkout, "rev-parse", "HEAD"], "Beads": ["bd", "list", "--limit", "1", "--json"], "GitHub": ["gh", "api", "user"],
             "pi in the sandbox": worker.agent(config, checkout, ["pi", "--version"]), "Codex": ["codex", "--version"], "Antigravity": ["agy", "--version"]}
    found = []
    for name, command in tries.items():
        try:
            look(command, cwd=checkout if name != "GitHub" else None, minutes=1)
        except Exception as error:
            found.append(f"{name} ({error})"[:200])
    return found


def serve():
    config = settings.load()
    github = GitHub(config)
    pipeline = Pipeline(config, github)
    wake = threading.Event()
    # the Actions job is the usual way to be woken; filing also wakes, so a failed job costs nothing
    filer = Filer(config, github, wake.set)
    server = Server(config, filer.add, wake.set)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    threading.Thread(target=filer.loop, daemon=True).start()
    log(f"listening on 127.0.0.1:{config.port} for {config.repo}")
    problems = missing(config)
    log("everything it needs is in reach" if not problems else "NOT IN REACH: " + "; ".join(problems))
    while True:
        try:
            pause = pipeline.tick()
        except Exception as error:
            log(f"looking for issues didn't work: {type(error).__name__}: {error}")
            pause = 60
        if pause:
            wake.wait(pause)
        wake.clear()


def status():
    config = settings.load()
    waiting = len(list((config.state_dir / "inbox").glob("*.json")))
    print(f"{waiting} report(s) waiting to be filed")
    for s in Pipeline(config, GitHub(config)).states():
        wait = max(0, int(s["wait_until"] - time.time()))
        print(f"#{s['number']}: {s['stage']}, round {s['round'] + 1}" + (f", waits {wait // 60 + 1} min" if wait else "") +
              (f", {s['version']}" if s.get("version") else ""))


def main():
    command = sys.argv[1] if len(sys.argv) > 1 else ""
    if command == "serve":
        serve()
    elif command == "status":
        status()
    elif command == "push-test":
        # asks Firebase whether it would accept the message; no phone gets it
        config = settings.load()
        print(push.send(config.service_account, push.message(config.topic, "0.0.1", 1, 0, "Test"), validate_only=True))
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
