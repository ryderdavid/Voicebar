package com.ryderdavid.voicebar

/**
 * What Voicebar is built with that others made, for Settings › Open-source notices (and
 * THIRD_PARTY.md, which says the same). [licenseAsset] is the full text in assets/licenses/, when
 * the license asks for its text to travel with the app; otherwise [licenseUrl] points to it.
 */
object Notices {
    data class Notice(
        val name: String,
        /** What it does in Voicebar. */
        val role: String,
        val license: String,
        val copyright: String,
        val source: String,
        val licenseAsset: String? = null,
        val licenseUrl: String? = null,
    )

    val all = listOf(
        Notice("sherpa-onnx 2.0.1", "Speech recognition on the phone (Parakeet), the voiceprint and VoxLock",
            "Apache License 2.0", "k2-fsa", "https://github.com/k2-fsa/sherpa-onnx", licenseAsset = "apache-2.0.txt"),
        Notice("VoxLock", "Keeps your voice and removes other voices (Voice experiments)",
            "Apache License 2.0", "Arbaz Siddiqui", "https://github.com/arbazsiddiqui/voxlock", licenseAsset = "apache-2.0.txt"),
        Notice("ONNX Runtime", "Runs the speech models (inside sherpa-onnx)",
            "MIT License", "Copyright (c) Microsoft Corporation", "https://github.com/microsoft/onnxruntime", licenseAsset = "mit-onnxruntime.txt"),
        Notice("Silero VAD", "Tells speech from silence (the voiceprint and \"Only my voice\")",
            "MIT License", "Copyright (c) 2020-present Silero Team", "https://github.com/snakers4/silero-vad", licenseAsset = "mit-silero-vad.txt"),
        Notice("FUTO Swipe models (Powered by FUTO Swipe)", "Swipe typing: the encoder (honorable_sturgeon) and English decoder (magic_macaw), with their tuned scoring. Voicebar's own decoder runs them. And the English context model (chosen_planarian), which weighs the words before for autocorrect and swipes",
            "FUTO Model Weights License 1.0", "FUTO", "https://huggingface.co/futo-org/futo-swipe", licenseAsset = "futo-model-weights-1.0.md"),
        Notice("ExecuTorch 1.5.1", "Runs the swipe models and the word models", "BSD License", "Meta Platforms, Inc. and affiliates, and contributors",
            "https://github.com/pytorch/executorch", licenseAsset = "bsd-executorch.txt"),
        Notice("fbjni and SoLoader", "ExecuTorch's bridge to Android", "Apache License 2.0", "Meta Platforms, Inc. and affiliates",
            "https://github.com/facebookincubator/fbjni", licenseAsset = "apache-2.0.txt"),
        Notice("SCOWL 2020.12.07", "English spelling validity for local typo correction (expanded US and UK forms, size 60)",
            "SCOWL permissive license and included source notices", "Kevin Atkinson and contributors",
            "https://wordlist.aspell.net/", licenseAsset = "scowl.txt"),
        Notice("Word list from wordfreq 3.1.1", "The keyboard's suggestions, autocorrect and swipe dictionary: about 112,000 English words with how common each is (its rarer words only where a spelling list or Wiktionary vouches for them)",
            "CC BY-SA 4.0 (this list is shared under the same license)", "Robyn Speer", "https://github.com/rspeer/wordfreq",
            licenseUrl = "https://creativecommons.org/licenses/by-sa/4.0/"),
        Notice("Wiktionary, via kaikki.org", "How names, places, brands and abbreviations are written (English, FYI, iPhone): from Wiktionary's English proper names and phrases, as extracted by kaikki.org (Wiktextract), refreshed with builds every three months",
            "CC BY-SA 4.0 (this list is shared under the same license)", "Wiktionary contributors; extraction by Tatu Ylonen (Wiktextract)", "https://kaikki.org/dictionary/English/",
            licenseUrl = "https://creativecommons.org/licenses/by-sa/4.0/"),
        Notice("Material Symbols", "Icons on the bar", "Apache License 2.0", "Google",
            "https://github.com/google/material-design-icons", licenseAsset = "apache-2.0.txt"),
        Notice("AndroidX and Jetpack Compose", "The settings screens and Android support libraries", "Apache License 2.0",
            "The Android Open Source Project", "https://developer.android.com/jetpack/androidx", licenseAsset = "apache-2.0.txt"),
        Notice("Firebase Cloud Messaging", "Hears about new versions, only while that's switched on", "Apache License 2.0; the Google Play services libraries it uses, the Android SDK License",
            "Google LLC", "https://github.com/firebase/firebase-android-sdk", licenseAsset = "apache-2.0.txt"),
        Notice("MessagePack for Java", "Streaming Fish Audio speech messages", "Apache License 2.0", "MessagePack contributors",
            "https://github.com/msgpack/msgpack-java", licenseAsset = "apache-2.0.txt"),
        Notice("OkHttp", "Talking to speech and cleanup services", "Apache License 2.0", "Square, Inc.",
            "https://github.com/square/okhttp", licenseAsset = "apache-2.0.txt"),
        Notice("Kotlin", "The language and its standard library", "Apache License 2.0", "JetBrains s.r.o. and Kotlin contributors",
            "https://github.com/JetBrains/kotlin", licenseAsset = "apache-2.0.txt"),
        Notice("Parakeet speech model (downloaded when you choose it)", "Speech recognition on the phone: NVIDIA's NeMo Parakeet, converted to ONNX by the sherpa-onnx project",
            "NVIDIA's license for the model", "NVIDIA", "https://huggingface.co/csukuangfj2/sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming",
            licenseUrl = "https://huggingface.co/nvidia"),
        Notice("SmolLM2-135M (downloaded when you choose it)", "Weighs the words before for autocorrect and swipes: Hugging Face's SmolLM2, exported for ExecuTorch by Software Mansion",
            "Apache License 2.0", "Hugging Face; the export, Software Mansion", "https://huggingface.co/software-mansion/SmolLM2-ExecuTorch",
            licenseAsset = "apache-2.0.txt"),
        Notice("ERes2Net speaker model (downloaded when you set up your voiceprint)", "Recognizes your voice for \"Only my voice\": from the 3D-Speaker project, converted to ONNX by the sherpa-onnx project",
            "Apache License 2.0 (the 3D-Speaker project)", "The 3D-Speaker authors (Alibaba Tongyi Lab)", "https://github.com/modelscope/3D-Speaker",
            licenseAsset = "apache-2.0.txt"),
    )
}
