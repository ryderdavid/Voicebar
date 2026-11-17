# Implementation and release evidence

Ryder authorized implementation, signed APK delivery and Fold8 installation on 2026-11-15. The prior stop-testing instruction remains active. Beads `voicebar-0ib` and its children hold task status; this document records architecture and evidence, not a parallel task list.

## Source evidence

| Requirement | Implementation |
| --- | --- |
| Spelling validity independent of corpus frequency | `WordSuggester` takes separate `spelling` and frequency inputs. SCOWL expanded forms are bundled in `spelling_en.txt`; license and reproducible selection are in `THIRD_PARTY.md`, `Notices.kt`, and `scripts/build-spelling-lexicon.py`. |
| General adjacent-key/edit correction | `KeyGrid.neighbors` uses key centers; `WordSuggester.correct` generates one substitution, adjacent transposition, deletion or insertion by hash membership. Touch score is bounded to ±0.35 and cannot veto a neighboring key. No literal `thr` replacement is in `KeyFixes`. |
| Bounded lookup | Tokens over 48 characters bypass correction. Single-edit enumeration is bounded by token length/alphabet, with at most 64 deterministically ranked candidates and eight contextual candidates. `PrefixIndex` uses binary prefix ranges, cumulative mass and a range-maximum tree; it does not scan the corpus on key entry. |
| Intent-preserving migration | Historical counts (including separate capitalization keys) and the existing kept-word JSON field remain readable. Every personal dictionary entry participates in protection; the prior 300-entry suggestion limit does not limit explicit intent. Passive counts only influence eligible completion ranking. Valid spellings, personal terms and explicit keeps remain protected. Kept-word registration follows successful correction undo. |
| Immediate local preview | `loadLexicon` builds the indices on `voicebar-lexicon`. Until publication, input is preserved and ordinary correction abstains. Local correction has no timer/model dependency. Availability is cached outside key handling. |
| Editor/Space agreement | `EditorSnapshot` advances known typing edits; selection echoes reuse the rendered decision. Space reconciles bounded editor text and accepts only its press-time `SpaceDecision`, including session/revision/range checks. PopKeys captures after rolled-over letters; dragging Space retains cursor behavior. |
| Highlight safety | A new composing range is checked against extracted editor text. An unchanged range is not rewritten. Composing decoration finishes before surrounding-text edits. Editors rejecting decoration still have center-strip indication. |
| Bounded contextual work | `LatestContextWork` uses the existing serial model owner with one running call and one replaceable pending request. Optional refinement waits for a 150 ms typing pause; next-word requests do not. Generation/session/lexical/policy/editor checks reject obsolete publication, and Space holds suppress changes during acceptance. Closing cancels pending work. Existing sentence-level rechecks retain their own policy and undo path. |
| Successive spaces | At an empty current word, Space accepts only the displayed center prediction for the matching context. Otherwise it inserts an ordinary space. |
| Settled Gboard positioning | Mic mode holds 500 ms, then compares fresh valid IME and candidate bounds at least 100 ms apart (1 dp tolerance). An independent callback avoids content-refresh debounce. Polling ends after the initial 1.5 s window; later relevant events permit a bounded observation pair. Once anchored, geometry is fixed until hide/switch/rotation/display-size invalidation. |
| Native-mic entrance | Placement retains native versus inferred provenance. `MicSlot` radially reveals accent/backing from the native center inside a fixed window, transitions the glyph after coverage, then settles a restrained overshoot over 300 ms. Inferred/fallback placement has generic centered expansion. Detach cancels animation; Android disabled/duration settings are honored. Theme-only changes recolor without reanchoring. |
| Existing card radius | `DockView.drawPanel` continues to use `PopKeys.enterRadius` for the keyboard panel. |
| Privacy/policy | `TypingPolicy` retains its sensitive/literal/NO_SUGGESTIONS/autocorrect-off and conservative prose-search restrictions. Preview callbacks never edit a committed word. |

## Diagnostics and rollback

The internal SharedPreferences switch `fast_local_correction` defaults to true. Setting it false before service initialization selects the retained previous general candidate algorithm in `LegacyWordSuggester`; it does not restore the rejected hardcoded pair. The new default preserves persisted usage/keep data and personal dictionaries. This is an engineering rollback switch, not an extra user setting.

`typing_diagnostics` defaults to false. When explicitly enabled before service initialization, it records at most 128 local timing/category entries per service lifetime. `TypingDiagnostics` has a category allowlist and logs no words, context, candidates, or touch coordinates. It does not schedule monitoring. Timings cover local lookup/decision work, not editor IPC or display presentation; the proposed warmed Fold8 p95 ≤8 ms / p99 ≤16 ms budgets are **unmeasured**.

## Coverage boundaries

The scenarios in the three delta specs define the applicable regression coverage: adjacent-key/transposition/insertion/deletion and ambiguity; rare/explicit/passive words and migration; cold initialization; editor echoes/external edits/selection/session changes; press versus release and Space drag; field policies/undo; slow contextual work and hidden sessions; sliding/invalid Gboard bounds, missing native key, hide/reopen, rotation, theme-only updates and disabled animation.

No unit tests, benchmarks, profiling, screenshots, or phone UI checks were run for this implementation, as requested. Compilation, release packaging/lint, APK signature validation, ADB installation and read-only installed package metadata are the permitted release evidence. Build success and installation do not establish device behavior or measured latency.

Release lint also required narrow pre-existing build fixes: corrected an indentation mismatch in `DockView`, used configuration-aware resources for callback strings in `LocalCleanupRows` and `SettingsActivity`, and kept the setup error string current via Compose state in `SetupWizard`.

## Delivered release

Signed release **1.10.6 (versionCode 156)** built from `/tmp/voicebar-general-release` with `:app:assembleRelease :app:lintRelease`. Final build succeeded; lint reported **0 errors, 104 warnings, 3 hints**. APK v2 signature verified against the permanent Bubble Keyboard certificate. No test tasks were invoked.

Artifact: `releases/Voicebar-1.10.6.apk` (45,148,142 bytes).
SHA-256: `24bbc94d05b4274bfc38ffeef175f7b06534b15b83593ba087953db54907c27e`.

ADB targeted only Fold8 `100.70.101.118:5555` / `SM_F971U`. `install -r` returned `Success`; package metadata confirms versionName `1.10.6`, versionCode `156`. A copy was delivered to `/sdcard/Download/Voicebar-1.10.6.apk`, and its device-side SHA-256 matches the release artifact. Existing app data was retained. No phone UI was opened or operated to check behavior.
