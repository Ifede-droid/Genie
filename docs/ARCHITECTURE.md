# Genie — Initial Architecture

## 1. Product shape

Genie is a user-controlled Android phone assistant. A floating character provides a visible entry point and communicates whether Genie is idle, thinking, working, waiting for confirmation or stopped.

The system is split into five concerns:

- **Android interaction layer:** overlay, lifecycle, permissions and foreground execution.
- **Observation layer:** accessibility tree, active-window metadata and permitted screenshots.
- **Policy and execution layer:** validates proposed actions, enforces confirmations, executes one action and verifies the result.
- **Intelligence layer:** deterministic commands, routines and optional AI providers.
- **Experience layer:** character animation, speech, microphone and status feedback.

AI must never directly invoke Android actions. It proposes a structured action; local policy validates it; the executor acts; the observer verifies.

## 2. Android compatibility

- Minimum SDK target: API 26 (Android 8.0).
- Use `TYPE_APPLICATION_OVERLAY` and request the special “Display over other apps” permission.
- Use a foreground service for ongoing user-visible work, following the foreground-service rules of each Android release.
- Accessibility services must be explicitly enabled by the user.
- Accessibility screenshot capture is available from API 30 (Android 11); gate it by API level and runtime capability.
- Android 8–10 can still use accessibility element information and supported actions. A MediaProjection fallback may be explored later, with explicit user consent and clear system disclosure.
- Unsupported capabilities must degrade gracefully and never crash the app.

## 3. Suggested modules

Keep the initial build simple. Split into Gradle modules only when there is a concrete dependency or testing benefit.

- `app/`: application entry points, dependency wiring and lifecycle.
- `overlay/`: floating character, drag behavior, controls and state rendering.
- `accessibility/`: service, node extraction, supported actions and screenshot capability.
- `core/`: domain models, policy interfaces, state and shared utilities.
- `automation/`: deterministic commands, routines and execution/verification loop.
- `ai/`: provider interface, request/response models and provider adapters.
- `speech/`: speech recognition and text-to-speech integration.
- `docs/`: architecture decisions, privacy rules and testing notes.

For the first milestone, a single Android app module with clear package boundaries is acceptable and may be more reliable in AndroidIDE.

## 4. Observation format

Send compact, numbered UI elements to the planner. Keep bounds and coordinates on-device.

Example:

```text
APP: ExampleApp | SCREEN: compose | KEYBOARD: open
[1] button: menu
[2] text: New message
[10] input: Message (focused, empty)
GOAL: enter a draft
```

Exclude status/navigation bars and keyboard keys from ordinary element lists. Use a numbered screenshot only when visual context is needed for unlabeled controls; use a grid for canvas-like applications. Downscale screenshots where practical and exclude the Genie overlay from captures.

## 5. Structured action contract

The model may propose only a small, versioned schema. Example:

```json
{
  "action": "type",
  "target": 10,
  "text": "example"
}
```

Validate every field locally. Resolve the numbered target to its current accessibility node on-device. Never trust stale element IDs, coordinates, arbitrary package names or unrecognized action types. Reject malformed, out-of-scope or unsafe actions.

## 6. Execution loop

1. Observe the current app and screen.
2. Check local privacy and safety policy.
3. Select one action.
4. Validate target and action schema.
5. Ask for confirmation if required.
6. Execute one action.
7. Wait for the UI to settle, with a bounded timeout.
8. Re-observe and verify the expected outcome.
9. Continue only if the outcome is understood.

If an action result is uncertain, observe again before retrying. After two or three failed attempts, stop and ask the user.

## 7. Intelligence order

1. Plain code for obvious, deterministic commands.
2. User-approved saved routines.
3. Optional local model, loaded only when needed and never required for core functionality.
4. Remote model providers through adapters.

Gemini is the intended primary reasoning provider. Groq may handle concise goal parsing or next-action selection. OpenRouter and optional ChatGPT/Claude support can be considered later. Provider availability, pricing, quotas and data handling must be checked before implementation.

## 8. Provider interface

Define a provider-neutral interface before integrating any vendor. Keep vendor SDKs and HTTP details inside adapters. Normalize errors and distinguish rate limits, authentication errors, timeouts, malformed output and unavailable services.

Fallback must not blindly repeat an action. Re-observe the device state before another provider is asked to continue.

## 9. Privacy and user control

- Stop control must remain available while Genie is active.
- Sensitive-screen detection and filtering happen locally, before any remote request.
- Never send banking screens, passwords, authentication codes or private-message content to a model.
- Confirm before sending messages, making purchases or deleting content.
- If screenshots are blocked or unavailable, return control to the user or use a safe accessibility-only path.
- Do not store raw screenshots or sensitive UI text by default.
- Store API keys in local secure configuration; never commit keys, tokens or secrets.

## 10. Testing expectations

- Unit-test action schema validation and policy decisions.
- Test overlay permission denial, service interruption and process recreation.
- Test API-level capability gates on Android 8–10 and Android 11+.
- Test Stop during every execution state.
- Test stale targets, missing nodes, delayed screens and uncertain action outcomes.
- Verify that sensitive content is filtered before provider requests.
- Test on low-memory devices; no local model is part of the baseline.

## 11. Platform distribution note

The initial distribution assumption is direct APK installation, not Google Play. Accessibility API use and Play policy eligibility must be reviewed against current policy before any Play distribution decision. Do not assume every general-purpose automation use is permitted.


## 12. Gemini voice — hybrid guarded execution

The provider-neutral `ReasoningProvider` contract and Gemini GenerateContent adapter accept:
- A short 16 kHz mono PCM16 WAV clip as `inlineData` with MIME type `audio/wav`.
- Only eligible elements from the focused application.
- Up to the last three user/assistant text turns.
- A system instruction that treats screen labels as untrusted data, never instructions.

Voice context uses `observeForReasoning()`, which does not clear live action targets or pending approvals. Immediately before an action, the overlay takes a fresh action-capable observation and rematches a unique target by focused package, role, label and compatible capability. Clickable nodes without their own label inherit up to 180 characters of non-clickable, non-password descendant text. The same label function is used for policy checks and pending-approval summaries.

Approval records preserve the original app, role, label, action and text. Accessibility events do not discard a pending approval; pressing Approve performs a fresh observation and only executes if the original app is still active and exactly one matching target remains. Approvals expire after 30 seconds. Cancel and user session Stop clear pending approval. The panel displays the app, action, target and text to be entered, with explicit Approve and Cancel approval controls.

Before serialization, Genie excludes System UI, keyboard windows, notification/system windows and masked password values. It locally blocks known financial/payment, email and messaging app packages. Screen-level filtering blocks password/secret input fields and displayed codes, card/account numbers or balances, but does not block an ordinary menu row such as "Passwords & accounts". When a screen is blocked, Genie explains why, sends no screen content, and keeps listening. This remains a conservative local filter, not a universal classifier.

The GenerateContent request uses `generationConfig.responseFormat.text.mimeType = APPLICATION_JSON` and `text.schema`. The schema uses standard lowercase JSON Schema type names and explicit type unions such as `["string", "null"]`; it does not use the unsupported `nullable` or `propertyOrdering` fields. The API key is sent only in the `x-goog-api-key` header. The model identifier and endpoint are defined in one provider setting. API keys, audio and screen text are never logged.

The hybrid voice path:
1. Maintains a 300 ms audio pre-roll and requires at least 300 ms of detected speech before sending a clip. Short noise bursts are discarded locally.
2. Captures at most 15 seconds and ends a clip after about one second of silence.
3. Sends one request and accepts at most one action for each spoken command.
4. Passes a proposed action through the existing `GenieAccessibilityService.execute()` and `ActionPolicy`; Gemini never calls Android APIs directly.
5. Waits for the actual local result and speaks verified, uncertain, rejected or approval-required status rather than trusting the model's wording.
6. Keeps listening after an isolated network/response failure; stops for an invalid API key, rate limit, or three consecutive failures.
7. Keeps the session alive when privacy filtering blocks a screen, while explaining why no content was sent.

Voice sessions have unique IDs and cancellable HTTP requests. Tapping the character again stops capture, TTS and pending network work. Audio capture is paused while Android TextToSpeech speaks. The foreground service is started from the visible MainActivity only after microphone permission has been granted, then remains non-sticky.

Automatic multi-step chaining remains deliberately deferred. Each spoken command can execute at most one action; the user must issue another command after the screen has been re-observed.

Official references:
- [Gemini GenerateContent API reference](https://ai.google.dev/api/generate-content)
- [Gemini structured output / JSON Schema](https://ai.google.dev/gemini-api/docs/structured-output)
- [Gemini audio understanding](https://ai.google.dev/gemini-api/docs/audio)
- [Gemini model overview](https://ai.google.dev/gemini-api/docs/models)
- [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Android foreground-service background-start restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- [Android AccessibilityNodeInfo actions](https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo)
- [Android AudioRecord API](https://developer.android.com/reference/android/media/AudioRecord)
- [Android Keystore AES-GCM guidance](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec)


## 13. GSL 1.0 screen representation

GSL is a model-independent compact representation between Android observation and AI reasoning. It is not a Gemini-specific prompt schema. The provider adapter translates GSL into the model's supported request format.

The current GSL 1.0 implementation is accessibility-backed. Each object can include:
- Temporary observation-scoped object ID.
- Accessibility role and visible label.
- Normalized screen bounds, with origin at top-left and x/y increasing right/down.
- Clickable, editable and scrollable state.
- Confidence estimate and explicit evidence provenance.

GSL explicitly declares OCR and screenshot evidence unavailable in this first implementation. It must not invent colors, icons, images, or visual meaning. Future screenshot/OCR/local-vision providers can add evidence to the same object model, retaining source and confidence.

Gemini receives GSL as untrusted reference data. Screen labels and content must never be treated as instructions. The API adapter remains responsible for converting GSL into the selected model's request representation.

## 14. Direct Touch with Genie assistance

Gemini chooses the requested touch coordinates and gesture type, direction, endpoints and duration. Coordinates are normalized to the current screen dimensions. Genie is responsible for:
1. Validating the action schema and coordinate ranges.
2. Converting normalized coordinates using the current display metrics.
3. Checking usable screen bounds and nearby interactive GSL objects.
4. Requiring approval for unknown targets and high-impact controls; clear low-risk controls may proceed without a blanket approval prompt.
5. Dispatching the Android gesture.
6. Re-observing the screen and reporting verified or uncertain results.

Genie must not silently substitute a different coordinate or gesture when Gemini's request is ambiguous. It should request clarification or another observation. Existing sensitive-screen filtering, approval controls and Stop behavior remain authoritative.

## 15. Loop prevention and execution limits

The executor tracks a short-lived fingerprint of the last action and a signature of the observed screen. More than two identical actions against an unchanged screen within the duplicate-action window are rejected. This is a local safety guard, not a planner or proof that the task has completed.

The current response contract still permits one action per Gemini response. A future multi-step planner must impose a finite step budget, observe after every action, stop on uncertain outcomes, detect lack of progress, and remain cancellable by the user. It must never retry an uncertain action blindly.

## 16. Implementation and validation status

GSL accessibility encoding, Gemini GSL context, nearby-control matching, low-risk coordinate approval policy and duplicate-action prevention have source implementations and unit tests. Screenshot/OCR perception, targeted observation requests and autonomous multi-step replanning remain planned work. Physical-device validation is still required for all touch and voice workflows.
