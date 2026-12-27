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

Stage A adds a provider-neutral `ReasoningProvider` contract and a Gemini GenerateContent adapter. The model identifier is kept in one setting (`GeminiReasoningProvider.MODEL`). Requests contain:
- A short 16 kHz mono PCM16 WAV clip as `inlineData` with MIME type `audio/wav`.
- The focused application's eligible accessibility elements only.
- Up to the last three user/assistant text turns.
- A system instruction that treats all screen labels as untrusted data, never instructions.

Before serialization, the app excludes System UI, keyboard windows, notification/system windows, and masked password fields. It also blocks known financial/payment, email and messaging app packages, plus screens whose eligible labels indicate authentication or payment details. This is a conservative local denylist, not a universal classifier; unknown apps still require careful testing. It does not send screenshots or raw accessibility trees from other windows. Screen element IDs remain local references; the model cannot supply arbitrary coordinates or package names. Voice requests run from the background worker and obtain a fresh action-capable observation on the main thread. Immediately before acting, the overlay observes again and only remaps a unique target with the same package, role, label and compatible capability.

The GenerateContent request uses `generationConfig.responseFormat.text.mimeType = APPLICATION_JSON` and a typed schema. The API key is sent only in the `x-goog-api-key` header. The model identifier and endpoint are defined in one provider setting.

The hybrid voice path combines Stage A reasoning with a limited first slice of Stage B:
1. Capture a non-silent voice clip.
2. Ask the provider for `heard`, `kind`, `say` and one optional proposed action.
3. Validate the complete response, supported action type, current target ID and target capability.
4. Pass the action to the existing `GenieAccessibilityService.execute()` and `ActionPolicy`; Gemini never calls Android APIs directly.
5. Require on-screen approval for high-impact or unlabeled clicks and sensitive or unlabeled text-entry targets. Voice alone cannot approve them.
6. Execute at most one action per spoken turn. The user can issue another command after Genie re-observes the result; automatic multi-step chaining is deferred until the one-action path is device-tested.

Voice sessions have unique IDs and cancellable HTTP requests. Tapping the character again stops capture, TTS and pending network work. Audio capture is paused while Android TextToSpeech is speaking. The foreground service is started from the visible MainActivity only after microphone permission has been granted, then remains non-sticky.

Automatic multi-step chaining is not part of this first hybrid pass. The existing executor performs the single validated action, waits for its verification callback, and the next voice turn starts with a fresh observation.

Official references checked for this implementation:
- [Gemini GenerateContent API reference](https://ai.google.dev/api/generate-content)
- [Gemini audio understanding](https://ai.google.dev/gemini-api/docs/audio)
- [Gemini model overview](https://ai.google.dev/gemini-api/docs/models)
- [Android foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Android foreground-service background-start restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
- [Android AccessibilityNodeInfo actions](https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo)
- [Android AudioRecord API](https://developer.android.com/reference/android/media/AudioRecord)
- [Android Keystore AES-GCM guidance](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec)
