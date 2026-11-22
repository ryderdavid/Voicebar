# Tasks

## 1. Establish a reproducible baseline

- [x] 1.1 Add a deterministic surface-to-editor fixture for “The one you made was too tight” with ideal-center, I/O and R/T edge, injected boundary, extra-key and two-thumb overlap variants. Verify it uses the production keyboard touch entry point with per-pointer times and records geometric key, emitted text, candidate rank, actual strip, post-Space field and delayed field separately for these public fixtures.
- [x] 1.2 Run the bundled-lexicon baseline with empty personalization, model off, and fixed synthetic grid from the design. Assert that baseline “ine” has the documented prefixes, wider “roght” includes “tight” and prefers “right,” and the simple join misses “made.” Keep these cases on the baseline mode for comparison with the new decoder.
- [x] 1.3 Extend the default-off diagnostics with a bounded local histogram/counter sink. Test opt-out, budget exhaustion, private fields and event schema. Verify that the sink accepts neither free-form text nor raw points, key identities or an ordered event trail.

## 2. Preserve physical evidence

- [x] 2.1 Pass measured, layout-bound evidence with each emitted letter and ordinary tapped Space. Extend `PopKeysTest` to cover protected centers and boundary sweeps on narrow, wide and one-handed panels. Assert the reported roll point differs from a fabricated key center and invalid geometry is handled neutrally.
- [x] 2.2 Bind evidence to the active word plus one typed boundary. Replay overlapping thumbs in both lift orders, a roll, cancel, held alternate, swipe, Space drag/flick, resize, selection, field switch and paste. Assert exact output ordering, one commit per tap and no inherited evidence across invalidations.

## 3. Generate and rank repairs

- [x] 3.1 Return bounded ranked word alternatives, including the literal and a distinct automatic eligibility decision. Test with bundled data that “one” is among the displayed choices for a synthetic I/O-edge “ine,” and that unchanged valid, explicitly kept and personal words remain protected.
- [x] 3.2 Add bounded two-position neighbor hypotheses and per-edit-family shortlist retention. Use two sets of R/T and O/I traces with fixed language scores to demonstrate when “tight” outranks “right” and when “right” stays ahead. Verify that missing context, ties and budget exhaustion preserve manual choice or abstention, and assert bounds on examined hypotheses and retained candidates.
- [x] 3.3 Extend a single tapped-boundary join with one extra letter edit and compare its score to keeping both pieces or fixing just the second. Test `ma kde` and an independent instance such as `ga hmes` for “games”; assert full-range reachability, selection under supportive evidence, and abstention for deliberate, known, protected or externally supplied boundaries. Rerun simple split/join cases in `SpaceSlipsTest`.
- [x] 3.4 Calibrate automatic margins on fixtures disjoint from the reported phrase. Report baseline/new raw error counts, top-three recall, automatic precision, false changes per clean word and abstentions with denominators. Require improvement on the held-out slip set and zero new automatic changes on the fixed clean/protected negative controls.

## 4. Present and apply the same decision

- [x] 4.1 Carry range, source text, revision and role through the strip and pointer-down capture. Render-test candidate ordering with an automatic repair, two manual alternatives, ambiguity, an existing offer, and no suggestions. Verify Space takes only an eligible visible repair and never a manual-only alternate.
- [x] 4.2 Share full-span validation and replacement for explicit repair taps and accepted Space corrections. Extend `SpaceTypingFlowTest` to assert “You ma kde” becomes “You made ” once, immediate Backspace restores the original with case and interior Space, and an undone candidate does not immediately reappear as an automatic edit. Cover stale selection, field change, editor rejection and unaffected ordinary completions.
- [x] 4.3 Integrate the shortlist with the latest-only contextual worker and existing finished-word recheck. Use a fake clock and blocked worker to test 35/50 ms fast intervals, 80/120 ms slower intervals, result during held Space or strip tap, resumed typing, and a final word without trailing Space. Verify the newer editor/strip wins every race, and a manual-only choice cannot be applied later by the word recheck.
- [x] 4.4 Run `TypingPolicyTest`, `SearchTypingFlowTest`, `SpaceTypingFlowTest` and context/cleanup flow tests with forced model delays. Add password, email/URI, identifier, quoted/operator search, prose search, no-suggestions, no-personalized-learning and autocorrect-off controls. Verify unchanged privacy, learning, double-Space, flick and cleanup/undo behavior.

## 5. Verify the complete input path

- [x] 5.1 Run `./gradlew :app:testDebugUnitTest` and replay the affected sentence plus held-out phrases through the touch surface with phrase/sentence cleanup disabled. Repeat with a delayed fake cleanup result. Compare the pre-Space strip, post-Space editor, explicit alternate and exact undo independently of any later edit.
- [ ] 5.2 Start device validation with `adb devices -l` and target the verified Fold8 serial/model explicitly. In a disposable editor, compare baseline and candidate builds with identical keyboard height, settings and lexicon state, on cover and unfolded screens. Have Ryder type the public fixture and clean/held-out phrases at comfortable and fast two-thumb speeds; include at least five trials per posture/cadence/build. Verify from the actual strip and editor what changed, and exercise immediate Backspace on each accepted repair. Distinguish these physical trials from injected coordinate sweeps.
- [ ] 5.3 Report trial counts, raw errors, intended repairs available or absent at Space, wrong automatic changes and first divergent stage by layout and cadence. Record warm keyboard-owned p95/p99 against 8/16 ms with sufficient samples (at least 1,000 letter/Space events per reported percentile group), separately from editor waits, visible-frame delay, cold start and delayed cleanup. Keep the previous path available until protected cases and latency pass; mark missing physical evidence explicitly.

## Validation evidence

The bundled-lexicon calibration used five fixed spelling slips and five clean or protected controls. Both paths received the same five raw errors. Top-three recall rose from 1/5 to 5/5, correct automatic changes from 1/3 to 2/2, and slip abstentions from 2/5 to 3/5. Neither path changed a clean or protected control automatically (0/5).

The production touch replay records geometry, emitted text, ranked options, strip contents, the immediate editor, and delayed cleanup independently. A synthetic R/T edge exposed a difference between the geometric key and the emitted key. The I/O trial reached the repair shortlist after retaining the literal on Space. The compound trial exercised replacement of both pieces and exact undo. A blockable fake cleanup model changed a separate phrase only after the immediate editor state had been verified.

Device listing and the explicitly selected transport verified `100.70.101.118:5555` as `SM-F971U`. The previous path remains the default through the internal `tap_accuracy_decoding` switch. Ryder's physical typing, the active IME's editor round trips, and panel presentation still require physical validation. Injected coordinate and timing samples cannot substitute for those trials.

The isolated Android instrumentation test used `PopKeys`, the shipped lexicon and a detached `EditText`. Its model was off and both paths received identical injected points. Each group contained 34 repetitions and 1,122 measured letter/Space events after warmup. All 102 scripted slips in each group reached the same raw text in both modes. The baseline offered 0/102 intended repairs at Space and made 68 wrong automatic changes. The candidate offered 102/102, made 34 correct automatic changes, and made no wrong automatic changes. The first difference between builds was candidate generation and ranking after the literal had been emitted.

Release 1.10.34/code 184 enables the candidate decoder by default while retaining `tap_accuracy_decoding` as the internal rollback switch. The release passed 556 unit tests with 3 skipped, release lint, assembly, strict OpenSpec validation and signing-certificate comparison. It was installed on `100.70.101.118:5555` (`SM-F971U`), remained the selected running IME, and the APK pulled back from the phone matched the archived release SHA-256 `b0110e98ae48581782f876962d308e547f5ebb563d284f342f475d3c11c0805e`. Natural cover/unfolded typing and active presentation timing remain unchecked in tasks 5.2 and 5.3; they are tracked in `voicebar-uo3` and are not replaced by the injected probe.

| Injected layout | Cadence | Baseline keyboard p95 / p99 | Candidate keyboard p95 / p99 | Baseline editor p95 / p99 | Candidate editor p95 / p99 |
|---|---:|---:|---:|---:|---:|
| 411 dp | 35 ms | 0.540 / 0.645 ms | 1.287 / 1.668 ms | 0.065 / 0.068 ms | 0.041 / 0.073 ms |
| 411 dp | 80 ms | 0.258 / 0.312 ms | 0.813 / 0.941 ms | 0.064 / 0.067 ms | 0.040 / 0.069 ms |
| 750 dp | 35 ms | 0.228 / 0.255 ms | 0.770 / 0.891 ms | 0.060 / 0.062 ms | 0.036 / 0.068 ms |
| 750 dp | 80 ms | 0.224 / 0.255 ms | 0.745 / 0.870 ms | 0.057 / 0.060 ms | 0.035 / 0.064 ms |

These timings cover the detached keyboard callback and its test host. Editor work was timed independently. The active service callback, cold start, display presentation and delayed cleanup are outside these samples. The probe used only the isolated `.semanticprobe` and `.semanticprobe.test` packages, with the installed production APK and default IME verified after the run.
