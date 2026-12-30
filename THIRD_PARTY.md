# Third-party components

- **sherpa-onnx 1.13.8** (k2-fsa), Apache License 2.0 — `app/libs/sherpa-onnx-1.13.8-arm64.aar`, the official
  release AAR (sha256 `633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96`) with only the
  arm64-v8a libraries kept. Includes ONNX Runtime (MIT License).
- **Silero VAD** (Silero Team), MIT License — `app/src/main/assets/vad/silero_vad.onnx`, tells speech from silence for
  the voiceprint and "Only my voice". Copyright (c) 2020-present Silero Team.
- Material Symbols glyphs (Google), Apache License 2.0.
- AndroidX and Jetpack Compose (The Android Open Source Project), OkHttp (Square), Kotlin (JetBrains), Apache License 2.0.
- Firebase Cloud Messaging and its support libraries (Google LLC), Apache License 2.0; the Google Play services client libraries it uses are under the Android SDK License. Started only when news of releases is wanted.
- Downloaded on the phone only when chosen, not shipped in the APK:
  - **Parakeet** speech model (NVIDIA NeMo Parakeet, converted to ONNX by the sherpa-onnx project:
    `csukuangfj2/sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming` on Hugging Face), under NVIDIA's license
    for the model. The converted copy doesn't state one; NVIDIA's English Parakeet models are CC BY 4.0.
  - **ERes2Net** speaker model (`3dspeaker_speech_eres2net_sv_en_voxceleb_16k.onnx`, from the
    [3D-Speaker](https://github.com/modelscope/3D-Speaker) project, Apache License 2.0; converted by the sherpa-onnx
    project, `csukuangfj/speaker-embedding-models`).
  - **SmolLM2-135M** (Hugging Face), Apache License 2.0, as exported for ExecuTorch (8-bit, XNNPACK) by Software Mansion:
    `135m/xnnpack/smollm2_135m_xnnpack_8da8w.pte` and `tokenizer.json` from
    [software-mansion/SmolLM2-ExecuTorch](https://huggingface.co/software-mansion/SmolLM2-ExecuTorch) at revision
    `f3ae600d5e957d9a7f216f6c55788315a9fe2f3c`, checked against SHA-256 sums. Autocorrect's (and swipes') word model when
    chosen. Voicebar's tokenizer for it (`voice/BpeTokenizer.kt`) is its own.

The app shows these, with the license texts the Apache and MIT licenses ask to travel with it
(`app/src/main/assets/licenses/`), under Settings › Open-source notices.
- **FUTO Swipe** models (FUTO), FUTO Model Weights License 1.0 (`app/src/main/assets/licenses/futo-model-weights-1.0.md`)
  — `app/src/main/assets/swipe/`: the encoder `honorable_sturgeon/model_fp32.pte` (as `encoder.pte`) and the English
  decoder `magic_macaw/model_fp32.pte` (as `decoder.pte`), unmodified, and `scoring.json`, from
  [futo-org/futo-swipe](https://huggingface.co/futo-org/futo-swipe) at revision `18328c3042b066952c0936b3771d492fe2ec289a`.
  The license asks for a visible "Powered by FUTO Swipe": it's on the Swipe to type setting and in the app's notices.
  Also the English context model `chosen_planarian/context_lm.pte` (as `context_lm.pte`) and its `vocab.txt` (as
  `context_vocab.txt`), unmodified, from the same repository at revision `315d42583233b71d75665d076cfa2f2c7c6f43ad`
  (where `scoring.json` also comes from, with its scoring for that model): the word model for autocorrect and swipes.
  Voicebar's code for it (`voice/FutoContextLm.kt`) is its own, written to the model's interface (its inputs, how its
  vocabulary is numbered, and how words outside it are hashed into its buckets, with wyhash, which is public domain).
  Voicebar's decoder (`swipe/SwipeDecoder.kt`) is its own, written from the FUTO Swipe technical report
  (arXiv 2606.25247), not FUTO's GPL library. Its tests use 31 swipes from FUTO's
  [swipe.futo.org](https://huggingface.co/datasets/futo-org/swipe.futo.org) test split (MIT).
- **ExecuTorch 1.5.1** (Meta Platforms, Inc. and affiliates), BSD License — runs the swipe models; with **fbjni** and
  **SoLoader** (Meta), Apache License 2.0.
- **Word list** for the keyboard's suggestions, autocorrect and swipe dictionary — `app/src/main/assets/words_en.txt`,
  about 112,000 English words (letters and apostrophes only) in order, each with how common it is (0 to 255, in
  proportion to the log of its frequency), taken from the `large` English list of
  [wordfreq](https://github.com/rspeer/wordfreq) 3.1.1 by Robyn Speer, which is licensed under
  [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/); this list is shared under the same license. Its rarer
  words are kept only where SCOWL, Wiktionary's names or our own modern list vouch for them. The derived export is
  `tools/lexicon/wordfreq_en.tsv`; rebuild with `scripts/build-lexicon.py` (see its notes).
- **Wiktionary** (Wiktionary contributors), via [kaikki.org](https://kaikki.org/dictionary/English/)'s Wiktextract
  extracts of English proper names and phrases, licensed under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/):
  how names, places, brands and abbreviations are written (`app/src/main/assets/casing_en.txt`, and the capitals in
  `words_en.txt`), shared under the same license. The derived list is `tools/lexicon/wiktionary_casing_en.tsv`; a release
  build fetches it again when it's over 90 days old (`scripts/build-lexicon.py --refresh 90`).

- **SCOWL 2020.12.07** (Kevin Atkinson and contributors), the permissive SCOWL collective license
  and source notices, reproduced in full at `app/src/main/assets/licenses/scowl.txt` and accessible
  from Settings › Open-source notices. `app/src/main/assets/spelling_en.txt` is spelling-validity
  data, separate from wordfreq ranking data. Source: the official published release at
  https://downloads.sourceforge.net/project/wordlist/SCOWL/2020.12.07/scowl-2020.12.07.tar.gz .
  Rebuild with `python3 scripts/build-spelling-lexicon.py /path/to/scowl-2020.12.07`.
  Includes size levels 10–60 from English, American, British and British -ize words/contractions.
  Forms are already expanded upstream; retains only lowercase ASCII words and internal apostrophes,
  up to 48 characters. Excludes proper-name, abbreviation, uppercase and special-purpose lists;
  makes no frequency-based exclusions. No new runtime network dependency.
  Published source archive SHA-256: `5587667caa20c4891390c2d42dbb4d5c4c3f41bee77af1457ece3ba23fb859cc`.
  Generated 104,279 forms; asset SHA-256: `b3f50b0d7ec49cc2f302ab401b4c504bcd4ed3d5946b91a2276d60d3b8d5d748`.
- **Android Open Source Project, `RippleShader`** (The Android Open Source Project), Apache License 2.0.
  The shader text and uniforms in `app/src/main/java/com/ryderdavid/voicebar/RippleSparkle.kt` are from
  `frameworks/base/graphics/java/android/graphics/drawable/RippleShader.java`, with the timing of
  `RippleAnimationSession.java`; ported to Kotlin, the mask input removed. The file carries the notice.
