## The path

phone sheet → Mac listener → GitHub issue → GitHub Actions → Mac listener → fix, review, merge, release →
Firebase push → phone asks.

## Decisions

**The Mac files the issue, not the phone.** Filing from the phone would need a GitHub token on it. Instead the
phone signs the report with a secret of its own that can do nothing but hand in reports. The Mac uses the
GitHub login it already has. A phone without that connection (anyone else's) opens GitHub's own new-issue
page with the redacted text.

**Redacted twice, and never published unredacted.** The phone replaces what has a recognisable form (email
addresses, phone numbers, street addresses, card and account numbers, keys, links with a query, coordinates)
and the owner's own contact details, and shows the result. The Mac does the same again and asks a small model
for names and other details that only a reader notices. If that check can't run, the report waits.

**Funnel and a signature, not a self-hosted runner.** The repository is public, and a self-hosted runner there
could be reached from a pull request. The Actions job only sends a signed "look at issue N". The Mac believes
nothing in it: it reads the issue from GitHub and checks the author and the label.

**A missed message costs minutes, not the fix.** The Mac also looks for open issues every ten minutes and
after a restart.

**The runner decides, Opus works.** Opus runs in its own worktree and can't push. The runner, plain code, runs the
tests, asks both reviewers, pushes, builds, publishes and notifies. So a finished-sounding answer is never
enough. A failure is handed back to the same session; after four failed rounds a new session starts with
what was learned. There is no last round. A round that failed for outside reasons (network, limits) waits
longer each time, up to an hour, and another issue can go first.

**A sandbox around the agent.** It runs as the owner's user, so a rule in its brief would only be a request. macOS' sandbox
denies it the release key, credentials and the keychain tools, and lets it write only to its worktree, Git's objects, Beads and caches of
its own. The release is built from a new clone with other caches. The sandbox still lets it read other files and use the network, which it
needs for its work.

**Reviews.** Astra through Codex and Neon through Antigravity, both read-only. One approval is needed and any
rejection sends it back. If one can't answer, the other is enough; if neither can, it waits.

**What a fix may not touch.** `tools/autofix/`, `.github/`, `mainline.json`, signing and the agent rules. Otherwise a report could
loosen the checks that guard it.

**Closing an issue stops its work.**

**The app asks before updating.** The push goes to a Firebase topic, so no phone token is stored. It carries only
a version, and the app builds the download address itself. Android refuses an APK with another signature.

## Risks

- An issue that can't be fixed is worked on for as long as it is open. Closing it is the way out.
- Installing an update can make Android switch to another keyboard and turn the accessibility service off. After an update the app
  looks and, if so, shows a notification that leads back.
