# Genie

Genie is an Android assistant designed to help users operate their phones through a screen-aware, user-controlled automation system represented by a movable floating character.

## Project principles

1. Reliability before features.
2. User control and an always-available stop mechanism.
3. Local-first screen inspection and privacy filtering.
4. One action at a time, followed by verification.
5. AI providers are replaceable; the app must remain useful without an AI connection.
6. Support lower-memory Android devices; optional local models must not be required.

## Current technical direction

- Minimum Android version: Android 8.0 (API 26).
- Accessibility screenshot API: Android 11+ (API 30+).
- Android: Kotlin, Android Studio/AndroidIDE-compatible Gradle project.
- Overlay: `TYPE_APPLICATION_OVERLAY` with explicit user permission and a foreground service where required.
- Screen understanding: AccessibilityNodeInfo first; screenshots only when supported and permitted.
- Initial milestone: floating character only. No AI phone control in the first milestone.

## Development stages

1. Floating character, drag/tap behavior and visual states.
2. Accessibility-based screen reading.
3. Guarded actions and post-action verification.
4. App-specific notes and saved routines.
5. AI provider adapters and model integrations.
6. Advanced automation and enterprise workflows.

## Privacy and safety baseline

- Never transmit passwords, banking screens or private-message content to an AI provider.
- Apply sensitive-screen filtering on-device before any content leaves the phone.
- Confirm before sending, purchasing or deleting.
- Stop immediately when the user activates Stop.
- Do not retry an uncertain action until the current screen has been re-observed.
- Keep API keys out of source control.

## Repository status

This repository is the clean Genie project. The existing Phone Command Player 2.1 APK is a reference point only; no code or behavior is assumed to be correct until reviewed.

See [Architecture](docs/ARCHITECTURE.md) and [Roadmap](docs/ROADMAP.md).
