# Genie Development Roadmap

The project advances only when the current stage is stable and testable. No APK or release build is to be produced without the user's explicit approval.

## Stage 0 — Repository and build foundation

- [x] Create private repository.
- [x] Record initial product and architecture direction.
- [ ] Add Android Gradle project skeleton.
- [ ] Confirm AndroidIDE build compatibility.
- [ ] Add build and test instructions.

## Stage 1 — Floating character only

- [ ] Character overlay appears above other apps after permission is granted.
- [ ] Character can be dragged and its position is restored safely.
- [ ] Tap opens a compact control surface.
- [ ] States: idle, thinking, working, waiting for confirmation and stopped.
- [ ] Floating microphone and Stop controls are present as appropriate.
- [ ] No screen reading, phone actions or AI integration in this stage.
- [ ] Handle permission denial, service shutdown and process recreation.

## Stage 2 — Screen observation

- [ ] Accessibility service setup and clear user-facing explanation.
- [ ] Read visible, actionable accessibility elements.
- [ ] Assign temporary numbered IDs per observation.
- [ ] Keep bounds and coordinates on-device.
- [ ] Add Android 11+ screenshot capability with runtime/API checks.
- [ ] Explore MediaProjection only as a separately consented fallback.
- [ ] Filter sensitive content locally.

## Stage 3 — Guarded execution

- [ ] Versioned action schema and strict validation.
- [ ] Resolve targets against the current screen, not stale observations.
- [ ] Implement a small set of actions, one at a time.
- [ ] Add bounded waits and post-action verification.
- [ ] Add confirmation gates for send, buy and delete.
- [ ] Stop and recover safely after uncertain outcomes.

## Stage 4 — Routines and app knowledge

- [ ] Short, app-specific notes loaded only for the active app.
- [ ] User demonstration and explicit save of successful routines.
- [ ] Re-check current screen before replaying a routine.
- [ ] Ask the user after two or three failures.

## Stage 5 — AI integration

- [ ] Provider-neutral interface and normalized errors.
- [ ] Deterministic command path before remote AI.
- [ ] Gemini primary adapter.
- [ ] Groq adapter for suitable lightweight tasks.
- [ ] Optional fallback providers after privacy and quota review.
- [ ] Verify screen state before switching providers after an uncertain action.
- [ ] API keys stored outside the repository.

## Stage 6 — Speech and background workflows

- [ ] Speech input and text-to-speech.
- [ ] User-visible background task status and notifications.
- [ ] Stop remains available throughout background work.
- [ ] Battery, lifecycle and Android background restrictions tested.

## Stage 7 — Advanced automation

- [ ] Optional local model evaluation on 3 GB RAM devices.
- [ ] Enterprise workflow architecture and permissions.
- [ ] Audit history that avoids collecting sensitive screen content.
- [ ] Explicit user approval for high-impact workflows.

## Release gate

A stage is not complete merely because it works once. It must pass repeatable tests, permission-denial tests, Stop tests and failure-recovery tests on representative devices. APK generation requires explicit user permission.
