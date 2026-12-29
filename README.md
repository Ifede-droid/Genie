# Genie

Genie is an Android voice assistant with a movable floating character. Gemini interprets spoken requests and screen context; Genie builds screen observations locally, validates proposed actions, executes Android interactions through AccessibilityService, and checks the result.

## Current implementation

- Kotlin Android app, minimum API 26, compile/target SDK 35.
- Encrypted Gemini API-key storage using Android Keystore.
- Voice capture with adaptive voice activity detection, WAV conversion, Gemini requests and text-to-speech.
- Dynamic Gemini model discovery with bounded fallback for unavailable models and transient upstream 5xx errors; quota/authentication errors do not fan out.
- Event-driven accessibility observation and compact GSDL v2 descriptions.
- Android 11+ screenshot capture for visual context during user-started reasoning/task requests.
- GCL v1 commands: TAP, TAP_AT, TYPE, SCROLL_FORWARD, SCROLL_BACKWARD, SWIPE, BACK, HOME, WAIT, OBSERVE and END.
- Bounded sequential task engine with progress, cancellation, approval pauses, fresh-screen continuation and stop-on-uncertainty behavior.
- Local action validation, stale-target rejection and an always-available Stop control.
- Unit tests and GitHub Actions build/test workflow.

## Architecture principles

1. Reliability before feature count.
2. Gemini proposes; local Genie policy validates; Android executes.
3. Bind every action to a current screen observation.
4. Do not repeat an uncertain action automatically.
5. Verify the action outcome before continuing a task.
6. Keep API keys and screen processing local until a user-started request requires remote reasoning.
7. Preserve a visible Stop control.

## Screen privacy

Genie builds its accessibility description from application windows and excludes non-application windows from the model's ordinary GSDL context. Screenshot attachment is withheld when sensitive accessibility fields are detected or more than one application window is visible. Ordinary keyboards and system overlays are allowed during the current testing phase. A screenshot can still contain private content visible inside the application itself; users should avoid starting a request on screens containing information they do not want to share. Password values are masked and detected sensitive fields block the screen context from being sent.

The Gemini API key is encrypted using Android Keystore and is not logged. Genie does not store screenshot history; it retains only the newest compressed frame in memory for a short-lived observation.

## Setup

1. Install the debug build.
2. Open Genie and save a Google AI Studio API key.
3. Grant floating-window permission.
4. Enable Genie under Android Accessibility settings.
5. Return to Genie and start the floating assistant.
6. Keep the Stop control available while testing.

The voice automation start flow checks that Accessibility is enabled before starting. Screenshot capture requires Android 11 or newer; older versions use accessibility-only screen context.

## Build and validation

Open the repository in Android Studio or AndroidIDE with JDK 17 and Android SDK platform 35. GitHub Actions runs unit tests, Kotlin/resource compilation and a debug APK build on pushes.

A passing CI build does not prove device-specific screenshot capture, touch injection, voice latency or multi-screen task behavior. Those still require physical-device tests.

## Project status

The current implementation is developed in stacked draft pull requests. PR #9 contains the multi-step task engine and GSDL v2 layer. Do not merge the draft stack or treat CI success as physical-device validation without explicit review and testing.

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/GCL_TASK_ENGINE.md](docs/GCL_TASK_ENGINE.md) and [docs/GSDL_SPEC.md](docs/GSDL_SPEC.md).
