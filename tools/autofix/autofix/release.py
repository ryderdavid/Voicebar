"""Version, build, check and publish."""
import hashlib
import pathlib
import re
import shutil

from .shell import run

GRADLE = "app/build.gradle.kts"


def version(folder):
    text = pathlib.Path(folder, GRADLE).read_text()
    code = int(re.search(r"versionCode = (\d+)", text)[1])
    name = re.search(r'versionName = "(\d+\.\d+\.\d+)"', text)[1]
    return code, name


def bump(folder, taken=()):
    """The next version, written into the build file. Skips names that are released already."""
    path = pathlib.Path(folder, GRADLE)
    code, name = version(folder)
    major, minor, patch = map(int, name.split("."))
    code, patch = code + 1, patch + 1
    while f"v{major}.{minor}.{patch}" in taken:
        code, patch = code + 1, patch + 1
    text = path.read_text()
    text = re.sub(r"versionCode = \d+", f"versionCode = {code}", text, count=1)
    text = re.sub(r'versionName = "[^"]+"', f'versionName = "{major}.{minor}.{patch}"', text, count=1)
    path.write_text(text)
    return code, f"{major}.{minor}.{patch}"


def build(config, folder, env, out):
    """A signed APK and its checksum file, checked for signature, app and version."""
    code, name = version(folder)
    run(["./gradlew", "--no-watch-fs", "--console=plain", "assembleRelease"], cwd=folder, minutes=25, env=env)
    built = pathlib.Path(folder, "app/build/outputs/apk/release/app-release.apk")
    check(config, built, code, name, env)
    apk = pathlib.Path(out, f"Voicebar-{name}.apk")
    shutil.copyfile(built, apk)
    sums = pathlib.Path(out, apk.name + ".sha256")
    sums.write_text(f"{hashlib.sha256(apk.read_bytes()).hexdigest()}  {apk.name}\n")
    return apk, sums


def check(config, apk, code, name, env):
    tools = sorted(pathlib.Path(config.android_home, "build-tools").iterdir(), key=lambda p: [int(n) for n in re.findall(r"\d+", p.name)])[-1]
    certs = run([tools / "apksigner", "verify", "--print-certs", apk], env=env)
    digests = re.findall(r"certificate SHA-256 digest: ([0-9a-f]{64})", certs)
    if digests != [config.signer_sha256]:
        raise ValueError("the APK isn't signed with the release key")
    first = run([tools / "aapt2", "dump", "badging", apk]).splitlines()[0]
    if f"name='com.ryderdavid.voicebar' versionCode='{code}' versionName='{name}'" not in first:
        raise ValueError(f"the APK isn't Voicebar {name} ({code})")
