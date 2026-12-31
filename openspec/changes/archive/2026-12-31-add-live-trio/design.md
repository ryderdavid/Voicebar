# Design

## Context
VoicebarService currently branches on Gemini vs ElevenLabs. CloudStream wraps Transcriber and DictationController joins commits and previews.

## Goals / Non-Goals
Support three independent choices. No concurrent cloud comparison, default migration, recording replay or changes to optional speaker verification.

## Decisions
Extend EngineRows and existing Secrets, key checks and setup hints together. Route by explicit engine ID rather than another Boolean. Use separate protocol parsers for Soniox confirmed tokens, Fish drafts and AirCaps turn messages. Keep the existing microphone and CloudStream. Account for actual provider usage rather than applying ElevenLabs prices. Reuse optional local Parakeet fallback.

## Startup failures
For Soniox validation, end a no-audio stream and wait for the provider response. Classify upgrade and post-upgrade errors using status codes only, never raw messages. Surface the reason during local fallback.

## Optimized Android builds
MessagePack resolves MessageBufferU and its byte array and ByteBuffer constructors by reflection on Android. Keep the class and both constructors in R8 and verify DEX definitions rather than the class name string, which survives even when the class is missing.

## Single-user Fish output
Keep results.diarize enabled and set results.primary_speaker for Stream 2 to filter quieter background speakers on final turns. Drafts remain unfiltered. Discard numeric speaker markers at the Fish decoder without treating any speaker number as identity. Preserve ordinary mentions of speakers and leave other providers alone.

## Listening marks
Use local vector paths based on the providers’ site icons, without backgrounds. Fit the existing 16 dp slot, preserve tint and fallback behavior, and retain Fish’s secondary bars at reduced opacity. Record the source on each drawable.

## Listening mark sizing
Use listening-mark-size revision 3, scale/cover, scale/light and scale/compact, second row (new-mark). Crop to viewBox 10 34 76 28; place the 30 × 13 dp mark 13 dp from the pill edge. Reserve 10 dp before the wave or live text. Preserve the other engines, center alignment and hint fade. The comparison page labels and controls are not app UI.

## Risks / Trade-offs
Bound final waits and suppress late events to prevent hangs and duplicates. Verify authentication, audio format and end signals against each official reference with synthetic fixtures. Avoid credentials and transcripts in diagnostics. Live latency requires separately authorized testing.
