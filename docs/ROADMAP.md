# Genie Development Roadmap

A stage is complete only after its source implementation and repeatable validation pass. Stages 1–3 and the initial Gemini/GSL integration have source implementations, but physical-device validation remains outstanding. CI build success does not prove reliable interaction.

## Stage 0 — Repository and build foundation

- [x] Create private repository.
- [x] Record product and architecture direction.
- [x] Add Android Gradle project skeleton.
- [ ] Confirm AndroidIDE build compatibility.
- [ ] Add/verify Gradle wrapper and build instructions.
- [ ] Run a clean debug build.

## Stage 1 — Floating character only

- [x] Character overlay implementation using TYPE_APPLICATION_OVERLAY.
- [x] Drag behavior and tap-to-open control panel.
- [x] Idle/ready presentation.
- [x] Floating Stop control.
- [x] Foreground service notification.
- [ ] Persist and restore bubble position.
- [ ] Add thinking, working and waiting-for-confirmation animation states.
- [ ] Verify permission denial, service shutdown and process recreation on-device.
- [ ] Confirm no overlay leak or crash across app switching.

## Stage 2 — Screen observation

- [x] Accessibility service setup and user-facing description.
- [x] Read visible accessibility elements on demand.
- [x] Assign temporary numbered IDs per observation.
- [x] Keep target node references and resolution on-device.
- [x] Invalidate observations when the underlying app changes.
- [x] Mask password fields in displayed observations.
- [ ] Add Android 11+ screenshot capability with runtime/API checks.
- [ ] Explore MediaProjection only as a separately consented fallback.
- [ ] Add broader sensitive-screen classification before any future remote AI integration.
- [ ] Test API 26–35 and inaccessible/custom-rendered screens.

## Stage 3 — Guarded execution

- [x] Versioned action schema and strict field validation.
- [x] Resolve targets against the latest observation and reject stale IDs.
- [x] Implement click, text entry, scroll forward/backward and global Back.
- [x] Execute one action at a time.
- [x] Require approval for send, submit, purchase, payment, delete, transfer, confirm and publish controls.
- [x] Require approval for unlabeled clickable controls.
- [x] Add bounded post-action wait and re-observation.
- [x] Report verified versus uncertain outcomes.
- [x] Never automatically retry an uncertain action.
- [x] Keep Stop available in the floating controls.
- [x] Add initial unit tests for schema validation and confirmation policy.
- [ ] Run unit and instrumentation tests in CI and on-device.
- [ ] Verify approval flow and Stop behavior on a physical device.
- [ ] Verify action behavior across supported Android versions.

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


## Current GSL and direct-touch implementation

- [x] Define a model-independent GSL 1.0 textual representation.
- [x] Include object IDs, roles, labels, normalized bounds, state, confidence and evidence provenance.
- [x] Translate GSL into Gemini request context without coupling the screen model to Gemini's JSON schema.
- [x] Have Gemini select exact normalized coordinates and gesture parameters.
- [x] Validate coordinates against screen bounds and use GSL to identify nearby interactive controls.
- [x] Prevent more than two identical actions against an unchanged screen in the bounded duplicate-action window.
- [ ] Add local screenshot capture, OCR and visual recognition for custom-rendered controls.
- [ ] Add Gemini-requested targeted observations and region-level visual descriptions.
- [ ] Implement bounded multi-step replanning with a hard action limit, progress checks and immediate Stop cancellation.
- [ ] Verify the complete voice-to-touch loop on the user's Android device.

## Release gate additions

- GSL must accurately label its evidence source; no inferred visual details may be presented as observed facts.
- Repeated actions must stop when the screen does not change.
- A changed screen is not automatically proof of semantic success.
- Multi-step execution, when implemented, must have a finite step budget, per-step observation and a user-visible cancellation path.
