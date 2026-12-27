# Genie

Genie is an Android assistant designed to help users operate their phones through a screen-aware, user-controlled automation system represented by a movable floating character.

## Project principles

1. Reliability before features.
2. User control and an always-available stop mechanism.
3. Local-first screen inspection and privacy filtering.
4. One action at a time, followed by verification.
5. AI providers are replaceable; the app must remain useful without an AI connection.
6. Support lower-memory Android devices; optional local models must not be required.

## Current implementation

The repository now contains an initial Android app project:

- Kotlin Android app, minimum Android 8.0 (API 26), compile/target SDK 35.
- Main setup screen for overlay permission and Accessibility settings.
- Movable animated vector Genie character with a compact control panel and Stop control.
- Foreground service for the visible overlay.
- Accessibility-based on-device screen observation with temporary numbered element IDs.
- Versioned action contract for click, text entry, scroll and Back.
- Local validation, stale-observation invalidation, approval gates for risky/unlabelled clicks, and delayed post-action verification.
- Initial JUnit tests for action schema validation and confirmation policy.
- GitHub Actions workflow configured for unit tests and debug compilation; execution status still needs confirmation.
- Password fields are masked in observations.
- No AI provider, network permission, screenshot capture, saved routines or APK build is included yet.

## Development stages

1. Floating character and controls — initial implementation present; device testing remains.
2. Accessibility screen observation — initial implementation present; API/device testing and screenshot capability remain.
3. Guarded execution — core implementation present; automated and real-device verification remains.
4. App-specific notes and saved routines.
5. AI provider adapters and model integrations.
6. Speech and background workflows.
7. Advanced automation and enterprise workflows.

## Build

Open this repository as an Android project in AndroidIDE or Android Studio and allow Gradle sync. Use JDK 17 and Android SDK platform 35. The repository currently does not include a generated APK or a Gradle wrapper binary.

See docs/ARCHITECTURE.md, docs/ROADMAP.md and docs/TESTING.md.

## Privacy and safety baseline

- This build has no AI provider integration and does not request Internet access.
- Screen observation stays on-device; password fields are masked.
- Confirm before clicking controls whose labels indicate send, submit, purchase, payment, deletion, transfer, confirmation or publishing. Unlabelled clickable controls also require approval.
- Stop immediately when the user activates Stop.
- Do not retry an uncertain action until the current screen has been re-observed.
- Keep API keys out of source control.

## Repository status

The existing Phone Command Player 2.1 APK is a reference point only; no code or behavior is assumed to be correct until reviewed. The current source has not yet been built or tested on a device. No APK or release build is to be produced without the user's explicit approval.
