import os
import signal
import subprocess


class Failed(Exception):
    def __init__(self, command, code, output):
        super().__init__(f"{' '.join(map(str, command[:4]))} ended with {code}")
        self.code, self.output = code, output


def run(command, cwd=None, minutes=5, env=None, stdin=None, check=True, only_env=None):
    """Output of [command], stdout and stderr together. Its whole process group ends at the limit."""
    process = subprocess.Popen(list(map(str, command)), cwd=cwd, env=only_env or {**os.environ, **(env or {})}, text=True, errors="replace",
                               stdin=subprocess.PIPE if stdin is not None else subprocess.DEVNULL,
                               stdout=subprocess.PIPE, stderr=subprocess.STDOUT, start_new_session=True)
    try:
        output, _ = process.communicate(stdin, timeout=minutes * 60)
    except subprocess.TimeoutExpired:
        os.killpg(process.pid, signal.SIGKILL)
        output, _ = process.communicate()
        raise Failed(command, f"no answer in {minutes} minutes", output) from None
    if check and process.returncode:
        raise Failed(command, process.returncode, output)
    return output


def stdout(command, cwd=None, minutes=3):
    """Only stdout, for output that is parsed."""
    try:
        done = subprocess.run(list(map(str, command)), cwd=cwd, capture_output=True, text=True, timeout=minutes * 60, stdin=subprocess.DEVNULL)
    except subprocess.TimeoutExpired:
        raise Failed(command, "no answer", "") from None
    if done.returncode:
        raise Failed(command, done.returncode, done.stderr)
    return done.stdout
