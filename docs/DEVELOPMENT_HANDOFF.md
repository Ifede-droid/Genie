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
