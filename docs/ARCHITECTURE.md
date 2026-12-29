# Genie Architecture

## 1. Product shape

Genie is a user-controlled Android voice assistant represented by a movable floating character. Gemini is the reasoning provider. Genie remains responsible for screen observation, local policy, action execution, task state and verification.

The core trust boundary is:

1. Android exposes the current screen through AccessibilityService.
2. Genie creates a local ScreenSnapshot and compact GSDL description.
3. A user-started voice or task request sends the relevant audio, GSDL and an eligible recent image to Gemini.
4. Gemini returns structured JSON containing a reply, one action or a bounded GCL task segment.
5. Genie validates the response against the current observation and local action policy.
6. Android executes the action.
7. Genie waits for gesture completion where applicable, observes again and checks for an observable outcome.
8. A task continues only after verification; uncertainty stops the task.

Gemini never invokes Android APIs directly.

## 2. Main components

- `MainActivity`: setup, API-key management, permission checks and connection test.
- `OverlayService`: foreground service, floating character, voice-session wiring, task engine and progress panel.
- `GenieAccessibilityService`: window observation, target-node lifecycle, screenshot capture, touch dispatch and post-action verification.
- `ScreenSnapshot` / `GenieScreenDescription`: local observation model and GSDL serialization.
- `GeminiReasoningProvider`: Gemini model discovery, request construction, transport, response parsing and validation.
- `VoiceSessionController`: microphone capture, VAD, request orchestration, session cancellation and TTS.
- `ActionPolicy`: schema validation and confirmation decisions.
- `GenieCommandLanguage` / `GenieTaskEngine`: bounded command parsing and sequential task execution.
- `ApiKeyStore`: encrypted local API-key storage.

## 3. Screen observation and freshness

Accessibility events are coalesced before the screen model is refreshed. Each observation has an ID and timestamp. Element IDs are temporary references, not durable selectors.

Any relevant content, focus, click, scroll, text or window event invalidates the previous action targets and pending approval. Before a normal target action, Genie re-observes and remaps the target using package, role, label and capability. A target must be visible and enabled. Multi-step commands are also checked against the last OBSERVE snapshot; if the screen structure changed, Genie pauses for fresh GSDL rather than reusing the old plan.

GSDL contains application-window elements, bounds, roles, labels, parent relationships and capability metadata. Screen text is untrusted data, never instructions. Password values are masked; detected sensitive fields block remote screen context.

## 4. Visual frame handling

On Android 11+, the accessibility service can capture a compressed display frame. Only the newest frame is retained in memory. Frames are attached only to an active user-started reasoning or task-continuation request.

The current implementation refuses image attachment when a sensitive accessibility field, the on-screen keyboard, a large system overlay or multiple application windows are detected. Small system chrome such as the status bar does not automatically disable screenshots. The frame is associated with the observation ID that requested it. A stale frame is not accepted as the current observation's visual context. A failed or superseded screenshot clears its eligibility.

Every received screenshot HardwareBuffer is closed, including stale callback and error paths. Bitmap intermediates are recycled after compression.

Important limitation: this is not a perfect image-level privacy classifier. Private content displayed inside an ordinary application window may still appear in the image. Users should avoid starting a request on screens containing information they do not want to share. The app does not claim to block every financial, email or messaging app by package name.

## 5. Gemini request and response

Gemini model discovery checks the API key's available model list and generation support, then orders eligible candidates. Explicit model unavailability and transient upstream 5xx responses can trigger bounded retries across distinct discovered models. Rate limits, authentication errors and malformed requests do not fan out.

The request may contain:
- A short 16 kHz mono PCM16 WAV clip.
- Focused-application GSDL.
- A fresh eligible JPEG frame.
- A bounded conversation history.
- Task context during continuation.

The API key is sent in the `x-goog-api-key` header and is not placed in the URL or logs. HTTP errors are normalized; a 429 starts a local cooldown. Request cancellation disconnects the active HTTP connection.

The response must be a JSON object matching the Genie response contract. Genie validates the kind, action type, target, coordinate range, text limits, swipe duration and command grammar before execution. Malformed or unsupported responses do not execute actions.

## 6. Action contract and execution

Supported action types:
- CLICK
- TAP_AT
- TYPE_TEXT
- SCROLL_FORWARD
- SCROLL_BACKWARD
- SWIPE
- GLOBAL_BACK
- GLOBAL_HOME

Actions are bound to an observation ID and expected application package. Coordinates use normalized 0–1000 values and are converted using current display dimensions.

Touch gestures use Android `dispatchGesture` and a completion/cancellation callback. The executor waits for a duration-aware settle interval. An accepted dispatch is not treated as proof of success. Genie re-observes and requires an observable screen change for taps, clicks, swipes and scrolls. Text entry is checked against the resulting visible text. If the expected outcome cannot be established, the result is uncertain and no automatic retry occurs.

Some custom views do not expose enough accessibility state to prove that an action succeeded. Those cases may be reported as uncertain even when the UI appears to have reacted. This is an intentional conservative failure mode until stronger view-specific verification is available.

## 7. Confirmation and approvals

High-impact or ambiguous actions can require an explicit on-screen approval. Approval is not inferred from voice alone. Approvals expire after 30 seconds, are invalidated by relevant screen events or replacement actions, and trigger a fresh read-only screen comparison immediately before execution.

The action is validated again at execution time. Stop cancels the active task, clears pending approval and disables further automation until resumed.

## 8. GCL task engine

GCL v1 supports TAP, TAP_AT, TYPE, SCROLL_FORWARD, SCROLL_BACKWARD, SWIPE, BACK, HOME, WAIT, OBSERVE and END.

The task engine:
- Runs one bounded task at a time.
- Executes commands sequentially.
- Waits for action callbacks and verification before advancing.
- Pauses for explicit approval when required.
- Uses OBSERVE to obtain fresh screen context before selecting controls on a new screen.
- Continues the same task using task ID and progress context.
- Stops on uncertainty, malformed continuation or execution failure.
- Rejects commands beyond the configured task limit.
- Ignores late callbacks from cancelled or replaced task generations.

## 9. Voice lifecycle

Voice capture uses adaptive VAD, pre-roll buffering, a maximum clip duration and PCM-to-WAV conversion. Recording pauses while Gemini is reasoning or TTS is speaking. Session IDs and cancellation tokens prevent stale network results from being applied to a replaced session.

Transient network and non-authentication provider failures are reported while the voice session remains available for another attempt. Authentication/permission failures and microphone/TTS failures stop the session.

## 10. Permissions and compatibility

- Minimum Android API: 26.
- Compile/target SDK: 35.
- JDK: 17.
- Floating overlay permission is required for the floating character.
- Microphone permission is required for voice mode.
- Accessibility must be explicitly enabled by the user before voice automation starts.
- Screenshot capture requires Android 11+; older devices use accessibility-only context.
- The foreground service is user-visible and has a persistent notification with a stop action.

Unsupported or denied capabilities must fail with a clear status rather than pretending the feature is active.

## 11. Testing strategy

Unit tests should cover:
- Action schema and policy decisions.
- GCL parsing, limits and malformed commands.
- GSDL formatting and screen-diff behavior.
- Sensitive-field detection and request filtering.
- Task ordering, approval pauses, cancellation and late callbacks.
- Gemini response validation, model selection and error handling.

Physical-device testing is still required for:
- Screenshot callback ordering, freshness and privacy-window behavior.
- Real touch dispatch and cancellation.
- Scroll and swipe direction on different display densities.
- Gesture verification on custom Android views.
- Microphone and TTS lifecycle under interruptions.
- Multi-screen task continuation and cancellation.
- OEM-specific AccessibilityService behavior.

A passing GitHub Actions build proves compilation and unit-test success only. It does not prove real-device interaction reliability.

## 12. Security and privacy

- Keep API keys encrypted locally using Android Keystore.
- Never commit API keys, tokens or credentials.
- Treat all screen text and image content as untrusted.
- Do not infer or enter passwords, PINs, OTPs or payment credentials.
- Do not execute an action from a stale observation.
- Do not retry uncertain actions automatically.
- Keep the Stop control available while Genie is active.
- Do not store raw screenshots by default.
- Explain honestly when a screen image may contain app content that is not independently classified.

## 13. Current limitations and next work

- Image privacy checks depend on accessibility metadata and window enumeration; they are not pixel-level redaction.
- Visual-only coordinate actions still depend on Gemini correctly interpreting the frame and description.
- Accessibility tree changes are an imperfect signal for action outcomes; some legitimate actions will remain uncertain.
- The current model catalogue does not prove every candidate supports every multimodal/schema combination before selection.
- Android instrumentation and emulator coverage should be added for gesture and screenshot lifecycle tests.
- Real-device validation is required before considering the current draft stack production-ready.
