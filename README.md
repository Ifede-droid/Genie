# Genie

Genie is a user-controlled Android phone assistant represented by a movable floating character. It combines Gemini voice reasoning with local Android accessibility observation and guarded interaction.

## Project principles

1. Reliability before feature count.
2. Gemini decides what interaction to request; Genie validates, executes and verifies it.
3. Local-first screen inspection and privacy filtering.
4. Observe after actions; never blindly retry uncertain actions.
5. Keep a visible Stop control and require confirmation for sensitive or irreversible actions.
6. Keep model-specific API details behind the reasoning-provider interface.

## Current source implementation

- Kotlin Android app, minimum Android 8.0 (API 26), compile/target SDK 35.
- Movable animated floating Genie character, compact control panel and Stop control.
- Foreground overlay service and Android accessibility service.
- On-device accessibility observations with temporary element IDs, bounds, roles and focused-window filtering.
- Gemini voice reasoning, encrypted API-key storage, model discovery/fallback, speech capture and text-to-speech.
- Structured action contract for click, text entry, scrolling, Back, app launch, tap, swipe, long-press and drag.
- Local action validation, stale-observation rejection, approval controls and bounded post-action verification.
- GSL 1.0 compact screen representation generated from accessibility evidence, including normalized geometry, object state, confidence and evidence provenance.
- Direct-touch assistance: Gemini supplies normalized coordinates and gesture details; Genie checks bounds and nearby accessible controls before execution.
- Repeated-action guard: identical actions against an unchanged screen are stopped instead of being repeated indefinitely.
- Unit tests for action policy and GSL encoding/target matching.

## Important capability boundaries

GSL 1.0 currently describes Android accessibility evidence. Screenshot capture, OCR and local visual classification are not yet implemented, so Genie must not claim to recognize arbitrary icons or images that accessibility does not expose. The architecture leaves room for these evidence sources to be added behind the same GSL representation.

The current voice response contract still proposes at most one action per model response. Bounded autonomous multi-step planning and recovery are not yet implemented. Device-level reliability, including gesture dispatch and verification, still requires physical-device testing.

## Build

Use JDK 17 and Android SDK platform 35 with AndroidIDE or Android Studio. GitHub Actions builds the debug APK on pushes to development branches and on manual workflow dispatch. A successful compile is not proof of correct device interaction.

See:
- docs/ARCHITECTURE.md
- docs/ROADMAP.md
- docs/TESTING.md
- docs/DEVELOPMENT_HANDOFF.md

## Privacy and user control

- Screen content is filtered locally before it is sent to Gemini.
- Password fields are masked; known sensitive apps and sensitive values are blocked by the existing conservative filter.
- Screen text and labels are treated as untrusted data, never instructions.
- High-impact actions and ambiguous coordinate targets require approval.
- Stop cancels active voice work and disables automation.
- Uncertain actions are not automatically retried.
- API keys must remain outside source control.

## Project status

The active feature branch is a development proposal built on the latest voice/gesture branch. It must pass CI and physical-device tests before its features can be described as reliable or merged. No APK should be treated as device-verified merely because GitHub Actions produced it.
