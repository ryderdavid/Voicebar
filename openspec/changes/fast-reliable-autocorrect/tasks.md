# Implementation References

Beads is the sole source of task status, dependencies, and acceptance criteria, as required by this repository's AGENTS.md. This file is the OpenSpec navigation artifact, not a second Markdown task tracker. Do not infer completion from its presence or from OpenSpec's artifact-ready status, and do not use a checkbox-based apply workflow to bypass the Beads work.

The proposal is tracked by `voicebar-0ib.1` and its Gboard amendments by `voicebar-0ib.8` and `voicebar-0ib.9`; the actual fix remains under `voicebar-0ib`. Read each issue with `bd show <id>` and update progress there when implementation is authorized.

| Order | Beads issue | Scope | Completion evidence defined in Beads |
| --- | --- | --- | --- |
| 1 | `voicebar-0ib.2` | Spelling validity and explicit-intent migration | Licensed lexical data and attribution, preserved user choices, migration coverage definitions |
| 2 | `voicebar-0ib.3` | Indexed local candidate generation and prefix lookup | Bounded general algorithm, no typo-specific pair, edit-shape and ambiguity coverage definitions |
| 3 | `voicebar-0ib.4` | Shared editor snapshot, preview and Space decision | Source evidence for immediate local decisions, press-time acceptance, no duplicate refresh, field-policy and undo coverage definitions |
| 4 | `voicebar-0ib.5` | Latest-request contextual scheduler | Bounded work, serialized model ownership, no typing waits, stale-result and close-session coverage definitions |
| Independent | `voicebar-0ib.7` | Settled Gboard anchoring and expressive entrance | Appearance lifecycle, stable-geometry gate, native-mic-origin pulse with fallback, fixed animation bounds, reduced-motion behavior, coverage definitions |
| 5 | `voicebar-0ib.6` | Integration, diagnostics and handoff | Content-free diagnostics, documented rollout/rollback, no workaround in deliverable, honest requirement-to-evidence report |
| Amendment | `voicebar-u77` | NO_SUGGESTIONS fields (Gemini's composer, web forms with spellcheck off) show the strip; no automatic replacement, learning or double-space period there | `TypingPolicyTest.noSuggestionsFlagShowsTheStripButNeverCorrectsOrLearns` and `SearchTypingFlowTest.noSuggestionsChatFieldShowsTheStripWithoutCorrectingOrLearning` pass on branch `fix/suggestions-missing`; Fold8 check in Gemini pending |

The dependency chain is stored in Beads; integration also explicitly depends on the editor/Space work and the independently implementable Gboard return-button work. Each component owns its documentation and applicable regression-coverage definitions rather than deferring them to the final issue.

## Execution boundary

Ryder authorized implementation, a signed APK build, delivery and installation on 2026-11-15. Ryder's stop-testing instruction remains active. Acceptance scenarios and coverage definitions do not authorize running tests, benchmarks, profiling, screenshots, or phone UI checks. Any unperformed empirical validation must remain labeled unperformed; proposed latency targets are not measured results.

## Workflow follow-up

Archive the OpenSpec change only after implementation is complete and its remaining verification limitations have been explicitly accounted for. Artifact completion alone does not close the parent fix.
