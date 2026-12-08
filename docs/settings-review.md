# Settings review (2026-12-07, VoiceBar 1.10.88)

Read from the code (`SettingsActivity.kt`, `SettingsUi.kt` and the row files) and from screenshots of Home, Bar and Gboard, and Voice typing on the Fold8. Pages not screenshotted were judged from the code only.

## The short version

The building blocks are good: Android 16-style grouped rows, wallpaper colours, switches with icons, live bar previews. The problem is how much sits on each page. Bar and Gboard runs to seven screens and about 30 controls. Voice typing runs to six. Many rows explain themselves in five to seven lines. Fixing that comes down to three things: split the two big pages, fold a dozen rarely-changed controls into sensible defaults, and cut every summary to one line.

## 1. Proposed structure

| Home row | What goes on it |
|---|---|
| **Bar** | Docked or floating, the bar's own keys, the shortcut row, where the buttons sit on wide screens, match the app's colour |
| **Typing** (new) | Tap ABC for VoiceBar's keyboard or Gboard, swipe, autocorrect, how corrections happen (one choice, see below), language model, millennial mode |
| **Gboard** | One status card (Gboard on, way back on, keeps running) with fix buttons, and how to get back |
| **Voice typing** | Engine, auto-listen, type as you speak, stop after silence, voiceprint and other voices, spoken commands |
| **Cleanup** | On or off, model, Gemma on this phone |
| Apps, API keys, Dictionary, Extensions | As now |
| **Help and about** | Help, try it, tips, setup again, logs, crash report, open-source notices, version |
| **Your data** | Export, import, cost tracking |

Moves this implies:

- "Text and language" holds a single setting (millennial mode), so it goes into Typing.
- "Hold to send", "Check before sending" and "Find the send button" sit on Cleanup but are about sending. They go to Voice typing.
- AssemblyAI is speech recognition, so it goes beside the engine choice, not on Cleanup.
- Apps appears both on Home and inside Voice typing. Keep it on Home only.
- "Try it" appears twice on Home (the hero card's button and a row). Keep the button.

## 2. Settings to take away (always on, or decided for you)

Each of these is something you'd almost never change, or that the app can decide better itself.

| Setting | Proposal |
|---|---|
| Keyboard height, upright and sideways, plus Reset | Remove. The keyboard's handle already sets it, and that's where people look. |
| "Correct only as you type" and "Clean up typing" | These two switches lock each other out. Replace them with one choice: *As you type* / *As you type, then tidy with the cloud*. Or drop "Clean up typing" if you don't use it. |
| Read the words around | Always on. Keep only the language model's download and remove link. |
| Parakeet when the connection is slow | Always on whenever Parakeet is downloaded. |
| Use what's on screen | Always on (password fields are never read). Mention it once in the Voice footnote. |
| How high counts as a child (slider) | Remove the slider, keep Balanced. The switch stays. |
| Voiceprint strength (slider) | Remove the slider, keep Balanced. |
| Learn from corrections, Send dictionary words to speech recognition | Always on. The dictionary page becomes just the word list. |
| Show tips and Show tips again | One row: "Show tips again" (it turns tips back on). |
| Find the send button | Always on when a cleanup key exists. Keep "Check before sending" as the only switch. |
| Voice experiments (VoxLock, save my dictation audio, delete recordings, speaker check, phone call processing) | Move to an **Experiments** page at the bottom of Voice typing. You have 531 recordings, about 13 minutes, saved. |

That takes Bar and Gboard plus Voice typing from about 50 controls to about 30.

## 3. Interface problems

1. **Summaries are too long.** "Correct only as you type", the shortcut row, "Stop listening after silence", "Ignore children's voices", "Speaker check" and others run five to seven lines. Android's own settings use one line, two at most. Keep the what, and move the how to the page's footnote.
2. **Footnotes float away from their group.** `group()` in `SettingsUi.kt` adds a 24 dp gap after every group, and the footnote comes after that gap, so it sits nearer the next heading than its own rows. Fix: let `group()` take an optional footnote and draw it before the gap.
3. **Four ways to pick one thing.** Two choices use radio rows (Docked or Floating, Tap ABC), others use dropdowns (Instant Listen, the bar's own keys, cleanup model), wide screens uses a segmented button, and millennial mode uses checkboxes. Material 3 Expressive's answer for two to four options is a connected button group (segmented); use it for Docked or Floating, Tap ABC, Instant Listen and the way back from Gboard. Keep dropdowns for long lists.
4. **Millennial mode uses checkboxes for a choice**, including a "Nowhere" checkbox that clears the others. Make it three switches (searches, chats, everywhere), or one segmented choice: *Off / Searches / Chats / Everywhere*.
5. **Reordering the shortcut row** uses checkboxes plus a "move left" arrow on each row (nine rows, about two screens). Use drag handles, as Android's Quick Settings editor does, with a switch or checkbox to include each key.
6. **The setup card never goes away** unless every step is done, including "Turn on the way back from Gboard". If you choose not to turn on that accessibility service, you never see the hero card. Make steps 3 and 4 skippable, or move them to the Gboard page.
7. **Status shown as settings.** The Gboard, Way back from Gboard and Keep running rows look like settings but are status plus a link. Show them as one status card with buttons, the way the setup card works.
8. **Inconsistent capitals**: "Cost Tracking", "Instant Listen", "Left of Cursor", "Right of Voice". Everything else uses sentence case.
9. **Spoken commands list** is drawn as a disabled-looking row holding nine lines. Put it behind an expandable row, or in the footnote.
10. **Disabled rows** fade to 45% and lose their explanation (for example "Clean up typing" while "Correct only as you type" is on). This goes away with the merged choice in section 2.

## 4. Material 3 Expressive gaps

The pages use plain Material 3: `MaterialTheme`, `LargeTopAppBar`, standard list rows. To feel Expressive:

- `MaterialExpressiveTheme` with the expressive motion scheme (springy page transitions; today it's a 300 ms slide and fade).
- Connected button groups for short choices (above).
- Rows whose shape changes when pressed. Expressive list items round their corners further under the finger.
- A `LargeFlexibleTopAppBar` with a subtitle, such as the page's one-line summary.

Guess: compose BOM 2026.09.00 includes these Expressive APIs, but I haven't checked which ones are still experimental.

## 5. Dead code

| What | Where |
|---|---|
| `ModelDialog`, never called | `SettingsActivity.kt:1024` |
| Key dialog, `editing` and `keysVersion` on the Voice page. Nothing sets `editing`, because keys moved to the API keys page. | `SettingsActivity.kt:675-676`, `686`, `728-740` |
| The same leftover key dialog on the Cleanup page | `SettingsActivity.kt:774-778`, `840-852` |
| Comments left behind with no code under them: "What the seven-button bar's own keys can be", "The folded bubble and the open ring side by side" | `SettingsActivity.kt:529`, `:660` |
| Cleanup page comment describes an OpenAI key and an "auto-listen check" that aren't on the page | `SettingsActivity.kt:759-763` |
| `Prefs.BAR_COLORS` ("classic" or "tiered"): the bar reads it, but no setting changes it, so it's always classic | `Prefs.kt:213`, `DockView.kt:352` |
| 15 unused strings: `voice_elevenlabs_summary`, `group_cleanup`, `voice_key_saved_summary`, `voice_anthropic_summary`, `wiz_sw_choose`, `usage_export_group`, `voice_openai_summary`, `voice_assemblyai_summary`, `model_sonnet`, `model_sonnet_detail`, `model_custom_detail`, `log_group`, `log_copy_summary`, `log_empty`, `ext_none_installed` | `res/values/strings.xml` |

No settings key is unused. The millennial keys that look unused are read inside `Prefs.kt` to carry old settings over.

## Suggested order

1. Dead code and capitals (no visible change, safe).
2. Footnote placement and one-line summaries.
3. The always-on list in section 2 (needs your yes on each).
4. Split Bar and Gboard into Bar, Typing and Gboard; Help and about; Your data.
5. Expressive theme, motion and connected button groups.
