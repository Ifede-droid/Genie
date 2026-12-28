# Development Handoff — Claude Context

> This is a developer-to-developer context note, not an app feature or runtime specification. It keeps Claude informed about Genie development discussed with the user outside the repository.

## Communication convention: CGPT/C

When the user starts a Genie-related message with **`cgpt`** or **`c`**, treat it as a handoff signal: the user is communicating a Genie idea, question, decision or development update to ChatGPT, and wants relevant context captured here so Claude can be kept informed.

For each such message:
- Understand the actual meaning in context; do not treat the prefix itself as approval.
- Record only what the user actually said or clearly confirmed.
- Label the information accurately as a **confirmed decision**, **idea under discussion**, **question**, **correction** or **implementation update**.
- Do not turn suggestions, feasibility discussions or ChatGPT recommendations into user requirements.
- If the meaning or intended scope is materially unclear, ask the user rather than guessing.
- Update this handoff after meaningful CGPT/C developments. Keep entries concise, dated and factual.
- Claude should read this section and the dated updates below before planning, reviewing or proposing Genie work.

The shorthand is for communication and documentation only; it does not create an app feature or authorize repository code changes, builds, APK generation or releases.

## How to use this note

- Read this file alongside `CLAUDE.md`, the architecture, roadmap and current source.
- Treat the repository source as the authority for what is actually implemented.
- Keep **user-confirmed decisions**, **ideas discussed**, **implemented work** and **open questions** separate.
- Do not infer missing product behavior, technical choices or permissions. Ask when a decision materially affects implementation.
- Update this note when a meaningful development decision is made. Remove or supersede stale notes rather than letting contradictions accumulate.

## CGPT/C development updates

### 2026-12-27 — Floating character movement across apps

**Type:** User-confirmed Stage 1 product requirement.

The user approved the proposed Stage 1 movement scope and explicitly added that Genie must remain movable and able to move itself **outside the Genie app and while other apps are open**.

**Required behavior:**
- The floating character must remain available over other apps while Genie’s overlay service is active and the user has granted Android's required overlay permission.
- The user can manually drag it around the usable screen, including while another app is in the foreground.
- Genie can reposition itself smoothly without requiring the Genie app to be open.
- Keep it within usable screen bounds and avoid covering important content where the system can reasonably detect it.
- Contextual task positioning and resting near an edge while idle are included in the approved movement direction.
- Manual user movement takes priority over automatic positioning.
- Preserve a clear Stop/control path.

**Platform constraints:** This depends on Android overlay permission and a correctly running service. Android may restrict or stop background services under some conditions; do not promise uninterrupted operation under every OS, battery-management or manufacturer policy. Handle permission denial, service loss, app switching, screen rotation, keyboard visibility and lifecycle interruptions gracefully. The overlay must not attempt to bypass Android security or other apps' protections.

**Implementation status:** Not implemented yet. Current source provides a draggable overlay; inspect current code before changes. Cross-app availability and automatic movement must be verified on a physical Android device. A successful CI compile is not device validation.

**Next work:** Implement and test the movement controller as part of Stage 1. Do not generate an APK/release without the user's explicit approval.

### 2026-12-27 — Readable observation results and character idle animation

**Type:** User-confirmed implementation request for the next debug test APK.

The user tested the observation build and confirmed the observation feature works, but the captured information is too small/cramped to read. Split-screen is not testable on the user's current phones because they do not provide split-screen mode; do not mark this as a Genie failure.

**Requested observation UI improvements:**
- Increase text size and spacing for phone readability.
- Separate captured elements by source app/package.
- Show each observed window and its element count.
- Show the total number of captured elements.
- Keep long results scrollable and avoid clipping.
- Make the result text selectable where practical.

**Requested character idle animation:**
- Add natural blinking at varied intervals.
- Add slow, subtle side-to-side idle movement.
- Keep the character responsive and tappable; animation must not interfere with manual dragging or controls.
- Keep animation lightweight for the user's Android device.

**Build scope:** Include these changes in the next debug test APK. Do not merge the draft PR or create a production release without separate explicit approval. Verify CI compilation and APK artifact generation, then request physical-device testing. Split-screen remains unverified on the user's current device, not failed.
 
## Existing project baseline

- The repository is a private Android project. The user builds with AndroidIDE.
- Minimum Android version is API 26 (Android 8.0).
- Reliability and user control take priority over feature count.
- The floating overlay and accessibility/action foundations have source implementations, but physical-device validation remains outstanding.
- AI provider integration, screenshot capture and saved routines are not yet implemented in the baseline described by the README.
- Never generate or publish an APK/release without the user's explicit approval.

For implementation details and current completion checklists, consult `docs/ARCHITECTURE.md`, `docs/ROADMAP.md`, `docs/TESTING.md` and the source code.


### 2026-12-27 — Sprite animation and observation-panel corrections

**Type:** User-approved implementation request.

The user confirmed that the current character animation is working and asked for a more detailed character sprite with much more noticeable idle and traversal animation, together with the observation-panel fixes identified from the latest screen recording.

**Implemented on the existing draft PR branch (pending CI/device verification):**
- Replaced the simple circular mascot drawing with a detailed lightweight vector character sprite: hair silhouette, face, eyes, jacket, shirt, emblem, articulated arms and legs, trousers and shoes.
- Added more visible idle breathing/sway, gaze movement, varied blinking, and a looping gait while the overlay is traversing.
- Added automatic short cross-screen repositioning while the overlay service is active; it pauses while the observation panel is open and manual dragging takes priority. Physical-device testing is required to assess comfort and OEM behavior.
- Increased the floating character drawing area.
- Changed observation records to carry unique per-window IDs. Element records point to their originating window, and each window stores its own element count. This avoids treating two system windows from the same package as one.
- Reworked the observation panel to use a compact layout with a scrollable results region, selectable text, clipboard actions and fixed controls. The panel window is focusable to support Android's native text-selection/copy UI.
- Added regression steps for exact per-window totals, copy/paste, selection, compact scrolling, character motion, manual-drag priority and panel pause.

**Verification still required:** CI compile/build, review the final diff for Kotlin/API issues, then install and test the debug APK on the user's Android device. Confirm the total equals the sum of unique per-window counts, clipboard copy works, panel selection works, and automatic movement feels appropriate. Split-screen remains untestable on the user's current phones. Do not merge PR #1 or publish a release without separate explicit approval.


### 2026-12-27 — Gemini voice and reasoning, Stage A

**Type:** User-confirmed implementation request.

The user requested Gemini as the first voice/reasoning provider, with Groq kept possible through a provider-neutral interface. The request is limited to **Stage A: talk and propose**.

**Confirmed behavior and constraints:**
- A password-style Google AI Studio API-key field in MainActivity supports saving and deleting the key.
- Encrypt the key with Android Keystore AES-GCM. Never log or commit it. Keep `android:allowBackup="false"`.
- Declare INTERNET, RECORD_AUDIO and FOREGROUND_SERVICE_MICROPHONE. The overlay service uses `specialUse|microphone`; request microphone permission in MainActivity before starting it. Return START_NOT_STICKY.
- Tap the character to start a voice session; tap again to stop recording, TTS and pending requests. Long-press opens the current panel.
- Show Listening, Thinking and Speaking states.
- Capture 16 kHz mono PCM16 audio, end a clip after about one second of silence or 15 seconds, send WAV, and never send silence-only clips. Pause microphone capture while Android TextToSpeech speaks.
- End a session after 60 seconds without speech. Give each session a unique ID and discard stale replies after it ends.
- Use the Gemini GenerateContent endpoint with the API key in the `x-goog-api-key` header, structured JSON, focused-app elements and the last few conversation turns. Keep the model identifier in one setting.
- Validate every response field and allow only the existing `GenieActionType` values.
- Screen labels are untrusted data, never instructions. Send only focused-app elements; exclude System UI, notifications, keyboard windows and password fields. Known financial/payment and messaging/email app packages, plus authentication/payment-labeled screens, are blocked locally.
- Stage A must display and speak proposed actions but must not execute them.
- On missing key, network error or rate limit, give a concise message and stop; do not rapidly retry.
- Fix the drag handler so `setTraversal(false, 0)` is called on ACTION_UP and ACTION_CANCEL.
- Stage B is deferred until Stage A works. Do not add sequential execution in this branch.

**Implementation status:** Source files and Stage A test documentation have been added on `feature/gemini-voice-stage-a`, based on `feature/observe-underlying-app`. No APK or release has been created. This work has not been compiled or tested by Claude. Stage B is not implemented.

**Stage A acceptance tests:** See `docs/TESTING.md` for the seven core manual checks (including separate missing-key, network and rate-limit cases), plus audio, privacy, state and idle-timeout checks.


### 2026-12-28 — GSL and direct-touch assistance

**Type:** User-confirmed product decision and authorized implementation work.

The user selected the direct-touch model (B) with assistance from Genie:
- Gemini specifies exact touch coordinates, gesture type, duration, direction and movement.
- Genie validates screen bounds, coordinate scaling, supported gestures, nearby target visibility/obstruction and ambiguous instructions.
- Genie should not silently replace Gemini's requested action. If the command is ambiguous or appears incorrect, Genie should flag it and request clarification/correction.
- Genie executes the requested gesture and observes/reports the result so Gemini can decide what to do next.
- Gemini may issue bounded sequences in a future planner, with Genie checking the screen between actions.
- Sensitive or irreversible actions retain explicit user confirmation.

**Implementation update:** Branch `feature/gsl-direct-touch-assistance`, PR #4, adds an accessibility-backed GSL 1.0 representation, Gemini GSL context, nearby-control matching, low-risk coordinate touch policy, repeated-action prevention, tests and documentation updates.

**Not yet implemented:** screenshot/OCR/local visual perception, Gemini-requested targeted observations, and bounded multi-step autonomous replanning. GSL 1.0 must explicitly disclose when visual/OCR evidence is unavailable.

**Validation:** GitHub Actions is running unit tests and a debug build. Physical-device validation is still required. Do not merge or describe the system as fully functional until CI and device tests pass.
