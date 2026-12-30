#!/bin/zsh
# Installs or updates the service on this Mac. The service runs from its own copy, so what is being worked on in
# the repository never changes a running fix. Settings and secrets: ~/.config/voicebar-autofix/config.json.
set -euo pipefail
here=${0:a:h}
app="$HOME/.local/share/voicebar-autofix"
label=com.ryderdavid.voicebar-autofix
plist="$HOME/Library/LaunchAgents/$label.plist"
[[ -f "$HOME/.config/voicebar-autofix/config.json" ]] || { print -u2 "No settings yet: see README.md"; exit 1; }
mkdir -p "$app"
[[ -x "$app/venv/bin/python" ]] || /opt/homebrew/bin/python3 -m venv "$app/venv"
"$app/venv/bin/pip" install -q "google-auth>=2.30" "requests>=2.31"
rm -rf "$app/new"; mkdir "$app/new"
cp -R "$here/autofix" "$app/new/"
rm -rf "$app/autofix"; mv "$app/new/autofix" "$app/autofix"; rmdir "$app/new"
cat > "$plist" <<P
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$label</string>
  <key>ProgramArguments</key><array><string>$app/venv/bin/python</string><string>-m</string><string>autofix</string><string>serve</string></array>
  <key>WorkingDirectory</key><string>$app</string>
  <key>EnvironmentVariables</key><dict>
    <key>PATH</key><string>$HOME/.local/bin:$HOME/.pi/agent/bin:/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin</string>
    <key>LANG</key><string>en_US.UTF-8</string>
    <key>PYTHONUNBUFFERED</key><string>1</string>
  </dict>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>ThrottleInterval</key><integer>15</integer>
  <key>ExitTimeOut</key><integer>40</integer>
  <key>StandardOutPath</key><string>$HOME/Library/Logs/voicebar-autofix.log</string>
  <key>StandardErrorPath</key><string>$HOME/Library/Logs/voicebar-autofix.log</string>
</dict></plist>
P
# macOS keeps background jobs off external drives, where the repository is; Studio Launcher has that access.
# It leaves the job alone (and says so) until the job is on its list.
[[ -x "$HOME/.local/bin/studio-adopt" ]] && "$HOME/.local/bin/studio-adopt" "$plist"
launchctl bootout "gui/$(id -u)/$label" 2>/dev/null || true
for i in 1 2 3 4 5 6; do launchctl bootstrap "gui/$(id -u)" "$plist" 2>/dev/null && break; sleep 5; done
sleep 2
address=$("$app/venv/bin/python" -c 'import json,pathlib; print(json.loads((pathlib.Path.home()/".config/voicebar-autofix/config.json").read_text()).get("address",""))')
if [[ -n "$address" ]]; then
  curl -sf --max-time 20 -o /dev/null "$address/health" && print "reachable at $address" || print -u2 "not reachable at $address: is the Funnel on? (README.md)"
fi
curl -sf -o /dev/null "http://127.0.0.1:9141/health" && print "running" || { print -u2 "not answering; see ~/Library/Logs/voicebar-autofix.log"; exit 1; }
