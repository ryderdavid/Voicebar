"""One stretch of work by Opus: pi in RPC mode with a /goal, until the goal loop ends."""
import json
import os
import queue
import signal
import subprocess
import threading
import time

GOAL_LOOP = os.path.expanduser("~/.pi/agent/npm/node_modules/pi-goal-loop")
MET, STOPPED, CANCELLED, BROKEN = "met", "stopped", "cancelled", "broken"


def command(model, thinking, session, name, brief):
    # goal loop only: no extension that lands, installs or asks the owner
    return ["pi", "--mode", "rpc", "-a", "-ne", "-e", GOAL_LOOP, "--no-mcp", "--model", model, "--thinking", thinking,
            "--session-id", session, "--name", name, "--append-system-prompt", str(brief)]


def work(argv, cwd, goal, env, log, cancelled=lambda: False, hours=6, silent_minutes=75, look=120):
    """(how it ended, the last thing said). [env] is all the environment it gets. A silent or endless pi is stopped, and the round counts as broken or stopped."""
    process = subprocess.Popen(argv, cwd=cwd, env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                               stderr=log, start_new_session=True)
    lines = queue.Queue()

    def read():
        for line in process.stdout:
            lines.put(line)
        lines.put(None)
    threading.Thread(target=read, daemon=True).start()

    def send(record):
        process.stdin.write(json.dumps(record).encode() + b"\n")
        process.stdin.flush()

    said, end, heard = "", None, time.monotonic()
    looked = heard
    deadline = heard + hours * 3600
    try:
        send({"id": "goal", "type": "prompt", "message": goal})
        while end is None:
            try:
                line = lines.get(timeout=look)
            except queue.Empty:
                line = b""
            now = time.monotonic()
            if line is None:
                end = BROKEN
            elif line:
                heard = now
                end, said = heed(json.loads(line), said)
            if end is None and now > deadline:
                end = STOPPED
            if end is None and now - heard > silent_minutes * 60:
                end = BROKEN
            if end is None and now - looked > look:
                looked = now
                try:
                    if cancelled():
                        end = CANCELLED
                except Exception:  # GitHub is away for a moment: no reason to stop; it's asked again
                    pass
    except (BrokenPipeError, ValueError):
        end = BROKEN
    finally:
        stop(process)
    return end, said


def heed(record, said):
    """(how the loop ended or None, the last thing said) after one record."""
    if record.get("type") == "response" and record.get("success") is False:
        return BROKEN, str(record.get("error", ""))[:500]
    if record.get("type") != "message_end":
        return None, said
    message = record.get("message") or {}
    if message.get("customType") == "goal":
        kind = (message.get("details") or {}).get("kind")
        if kind in ("met", "stopped"):
            return (MET if kind == "met" else STOPPED), str(message.get("content", ""))
    if message.get("role") == "assistant":
        text = " ".join(p.get("text", "") for p in message.get("content", []) if p.get("type") == "text").strip()
        return None, text or said
    return None, said


def stop(process):
    try:
        process.stdin.close()
        process.wait(20)
    except (OSError, subprocess.TimeoutExpired):
        pass
    # also what it left running, such as a Gradle build
    for sign in (signal.SIGTERM, signal.SIGKILL):
        try:
            os.killpg(process.pid, sign)
            process.wait(10)
            time.sleep(1)
        except (ProcessLookupError, PermissionError):
            return
        except subprocess.TimeoutExpired:
            continue
