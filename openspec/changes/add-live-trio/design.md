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

## Risks / Trade-offs
Bound final waits and suppress late events to prevent hangs and duplicates. Verify authentication, audio format and end signals against each official reference with synthetic fixtures. Avoid credentials and transcripts in diagnostics. Live latency requires separately authorized testing.
