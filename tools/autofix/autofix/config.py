"""Settings of this Mac, in ~/.config/voicebar-autofix/config.json (0600, never in the repository)."""
import json
import os
import pathlib
from dataclasses import dataclass, field

HOME = pathlib.Path.home()
FILE = pathlib.Path(os.environ.get("VOICEBAR_AUTOFIX_CONFIG", HOME / ".config/voicebar-autofix/config.json"))


@dataclass
class Config:
    repo: str                       # owner/name on GitHub
    owner: str                      # whose issues count
    checkout: str                   # the main checkout; worktrees go into its .worktrees
    report_secret: str              # signs reports from the phone
    wake_secret: str                # signs the Actions job's message
    signer_sha256: str              # the release key's certificate
    service_account: str            # Firebase
    state: str = str(HOME / ".local/state/voicebar-autofix")
    port: int = 9141
    address: str = ""               # the listener's public address (Tailscale Funnel)
    scratch: str = "/Volumes/FastStore/Scratch/voicebar-autofix"   # Gradle's files for the agent, and release builds
    label: str = "autofix"
    model: str = "anthropic/claude-opus-5-6"
    thinking: str = "high"
    topic: str = "releases"
    reviewers: list = field(default_factory=lambda: ["astra", "neon"])
    remote: str = "origin"
    java_home: str = "/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    android_home: str = str(HOME / "Library/Android/sdk")
    own: dict = field(default_factory=dict)   # the owner's name, email and so on, to take out of reports

    @property
    def scratch_dir(self):
        path = pathlib.Path(self.scratch)
        path.mkdir(parents=True, exist_ok=True)
        return path

    @property
    def state_dir(self):
        path = pathlib.Path(self.state).expanduser()
        path.mkdir(parents=True, exist_ok=True, mode=0o700)
        return path


def load(path=FILE):
    if path.stat().st_mode & 0o077:
        raise PermissionError(f"{path} must be readable only by you")
    return Config(**json.loads(path.read_text()))
