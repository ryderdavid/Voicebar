"""Keeps the agent, and the code it wrote, away from what only the runner may use.

A macOS sandbox around the process and everything it starts: it can't read the release key, the runner's secrets or the
owner's GitHub and vault credentials, can't start the tools that would fetch them from the keychain, and in the home folder and on
the drives it writes only where it is told. The one login it has is pi's own, which pi has to renew: without that there is no agent.
"""
import os
import pathlib
import re
import shutil

HOME = pathlib.Path.home()
PI = HOME / ".pi/agent"
# secrets by name in the environment; the agent's own login is a file of pi's
SECRET_NAMES = ("TOKEN", "SECRET", "PASSWORD", "PASSWD", "API_KEY", "APIKEY", "CREDENTIAL", "PRIVATE_KEY")
TOOLS = ["/usr/bin/security", "/bin/launchctl", "/opt/homebrew/bin/gh", "/opt/homebrew/bin/op", "/opt/homebrew/bin/docker",
         HOME / ".local/bin/op-homeagentic", HOME / ".local/bin/connect-form-fill",
         "/Library/Developer/CommandLineTools/usr/libexec/git-core/git-credential-osxkeychain",
         "/Applications/Xcode.app/Contents/Developer/usr/libexec/git-core/git-credential-osxkeychain"]


# Robolectric takes this lock in the home folder before it looks for its files, also when they are all there
LOCK = HOME / ".robolectric-download-lock"


def signing_dir(checkout):
    local = pathlib.Path(checkout, "local.properties")
    for line in local.read_text().splitlines() if local.exists() else []:
        if line.startswith("bk.signingDir="):
            return pathlib.Path(line.split("=", 1)[1].strip()).expanduser()
    return None


def sandbox(config, folders, files=(), patterns=(), never=(), hidden=()):
    """The command that runs what follows it with writing allowed only in [folders], [files] and [patterns], and never in [never]. What is secret
    can't be read either, nor what is in [hidden]."""
    unreadable = [HOME / ".config/voicebar-autofix", HOME / ".config/gh", HOME / ".config/gcloud", HOME / ".config/hermes-push-relay", HOME / ".ssh",
                  HOME / "op-connect", HOME / "Library/Application Support/HomeAgentic", HOME / "Library/Keychains", HOME / ".git-credentials",
                  pathlib.Path(config.service_account or "/nonexistent").expanduser(), signing_dir(config.checkout),
                  config.state_dir, *hidden]

    def rule(what, kind, items):
        # the kernel compares real paths, so a link has to be followed first
        both = sorted({os.path.realpath(p) for p in items if p} | {str(p) for p in items if p})
        return f"({what}\n" + "\n".join(f'  ({kind} "{p}")' for p in both) + ")" if both else ""
    rules = ["(version 1)", "(allow default)",
             rule("deny file-write*", "subpath", [HOME, "/Volumes"]),
             rule("allow file-write*", "subpath", folders),
             rule("allow file-write*", "literal", files),
             *(f'(allow file-write* (regex #"^{p}"))' for p in patterns),
             rule("deny file-write*", "subpath", never),
             rule("deny file-read* file-write*", "subpath", unreadable),
             rule("deny process-exec", "literal", TOOLS),
             '(deny network-outbound (remote ip "localhost:8083"))']
    return ["/usr/bin/sandbox-exec", "-p", "\n".join(rules)]


def caches(config, name, new=False):
    """A folder for the caches of the agent, or of one check. What is put there never reaches the release build or another project."""
    path = config.scratch_dir / name
    if new:
        shutil.rmtree(path, ignore_errors=True)
    for part in ("gradle", "android", "cache", "tmp", "briefs", "logs"):
        (path / part).mkdir(parents=True, exist_ok=True)
    return path


def lend_gradle(folder, to):
    """Copies the Gradle this project uses from the owner's, so that a new cache needn't download it."""
    found = re.search(r"distributionUrl=.*/(gradle-[\w.-]+)\.zip", (folder / "gradle/wrapper/gradle-wrapper.properties").read_text()) \
        if (folder / "gradle/wrapper/gradle-wrapper.properties").exists() else None
    there = HOME / ".gradle/wrapper/dists" / (found[1] if found else "-")
    if there.is_dir():
        shutil.copytree(there, to / "gradle/wrapper/dists" / there.name, symlinks=True)


def agent(config, tree, argv):
    checkout, git = pathlib.Path(config.checkout), pathlib.Path(config.checkout, ".git")
    name = pathlib.Path(tree).name
    branch = f"refs/heads/fix/{name}"
    home = re.escape(str(PI))
    return [*sandbox(
        config,
        folders=[tree, caches(config, "worker"), git / "objects", git / "worktrees" / name, git / "refs/remotes" / config.remote,
                 git / "logs/refs/remotes" / config.remote, checkout / ".beads", PI / "sessions", PI / "cache", PI / "turn-locks", PI / "activity"],
        # its own branch and no other
        files=[git / branch, git / f"{branch}.lock", git / "logs" / branch, git / "FETCH_HEAD", PI / "models-store.json", LOCK],
        patterns=[rf"{home}/auth\.json", rf"{home}/[a-z-]+\.json\.lock"],
        never=[checkout / ".beads/hooks", checkout / ".beads/config.yaml"]), *argv]


def check(config, clone, cache, argv):
    """For the tests: code that nobody has reviewed yet writes only to a clone and caches that are thrown away."""
    return [*sandbox(config, folders=[clone, cache], files=[LOCK], hidden=[PI]), *argv]


def environment(config, cache, base=None):
    """The environment without anything that is named like a secret, with caches of its own and a push address that leads nowhere."""
    kept = {k: v for k, v in (base or os.environ).items() if not any(s in k.upper() for s in SECRET_NAMES) and not k.startswith(("OP_", "GH_", "GITHUB_"))}
    git = {f"remote.{config.remote}.pushurl": "no-push://the-runner-pushes", "gc.auto": "0", "maintenance.auto": "false"}
    return {**kept, "JAVA_HOME": config.java_home, "ANDROID_HOME": config.android_home,
            "GRADLE_USER_HOME": str(cache / "gradle"), "ANDROID_USER_HOME": str(cache / "android"), "XDG_CACHE_HOME": str(cache / "cache"), "TMPDIR": str(cache / "tmp"),
            # what is downloaded already is read from the owner's Gradle, which it can't change
            "GRADLE_RO_DEP_CACHE": str(HOME / ".gradle/caches"),
            # its own process: a daemon that is already running would build outside of this sandbox
            "GRADLE_OPTS": "-Dorg.gradle.daemon=false", "GIT_TERMINAL_PROMPT": "0", "GIT_CONFIG_COUNT": str(len(git)),
            **{f"GIT_CONFIG_{part}_{n}": value for n, pair in enumerate(git.items()) for part, value in zip(("KEY", "VALUE"), pair)}}
