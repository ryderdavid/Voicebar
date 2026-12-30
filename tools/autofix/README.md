# From a complaint to an update

Hold comma, slide up, say what's wrong. Later the phone asks whether to update.

1. **Phone** (`report/`): takes personal details out, shows what will be published, signs the report and sends it to the Mac.
2. **Mac** (`server.py`, `redact.py`): takes personal details out again, has a small model look for names, and files the GitHub
   issue with the label `autofix`. A report whose check can't run waits.
3. **GitHub Actions** (`.github/workflows/autofix.yml`): only for the owner's issues with that label, sends a signed wake-up.
4. **Mac** (`pipeline.py`): Opus in pi works in `.worktrees/issue-N` with a goal loop, OpenSpec and Beads (`brief.md`). Then plain
   code checks it: committed, nothing guarded touched, nothing private, plan archived, Beads closed, all unit tests on the
   latest main, and reviews by GPT Astra (Codex) and Gemini Neon (Antigravity). Any problem goes back to Opus. There is no last round.
5. **Release** (`release.py`): version, merge into main, signed build, GitHub release, push.
6. **Phone** (`updates/`): a notification asks; "Update" downloads the release and installs it.

An issue can also be filed on GitHub: the owner adds the label `autofix`. **Closing an issue stops its work**, reopening one
starts it again and passes on the owner's comments.

## Looking at it

```
cd ~/.local/share/voicebar-autofix && venv/bin/python -m autofix status
tail -f ~/Library/Logs/voicebar-autofix.log
```

Opus' sessions are named "Issue #N: …" and open in pi like any other. Pause everything with
`launchctl bootout gui/$(id -u)/com.ryderdavid.voicebar-autofix`; `./install.sh` starts it again and updates the installed copy.

The repository is on an external drive, which macOS keeps from background jobs. So the service has to be on Studio Launcher's list
(`~/Code/studio-launcher`); without that the first Git command fails and the log says so.

## What it trusts

- The listener is on the public internet (Tailscale Funnel). A message without a signature made within ten minutes gets a 404.
  The phone's secret can only hand in reports, the Actions secret can only wake.
- What to work on comes from GitHub: open, written by the owner, labelled. Nobody else's issue or comment reaches the agent.
- The agent and the code it writes run in a sandbox (`worker.py`): no release key, no credentials, no keychain, writing only to its worktree
  and caches of its own. It may not change this folder, the workflows, the build files or the agent rules.
- What is merged is the commit that was tested and reviewed. The release is built from a new clone of `main`.

## Settings

`~/.config/voicebar-autofix/config.json`, mode 0600; the fields are in `config.py`. The phone gets its address and secret as
`/sdcard/Android/data/com.ryderdavid.voicebar/files/connect.json`: `{"address": "https://…", "secret": "…"}`. The app takes it in
at its next start and deletes it. Firebase's values for the app are in `firebase.properties` beside the release key.

The public address is a Tailscale Funnel port: `tailscale funnel --bg --https=10000 http://127.0.0.1:9141`. The same address goes into
`address` in the settings, into the phone's file, and with the wake secret into the repository's Actions secrets `AUTOFIX_ADDRESS` and
`AUTOFIX_WAKE_SECRET`. `install.sh` checks that it answers.

Tests: `python3 -m unittest discover -s tests -t .`
