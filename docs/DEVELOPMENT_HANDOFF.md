# Development Handoff — Claude Context

> This is a developer-to-developer context note, not an app feature or runtime specification. Its purpose is to keep Claude informed about decisions and development discussed with the user outside the repository.

## How to use this note

- Read this file alongside `CLAUDE.md`, the architecture, roadmap and current source.
- Treat the repository source as the authority for what is actually implemented.
- Keep **user-confirmed decisions**, **ideas discussed**, **implemented work** and **open questions** separate.
- Do not turn an assistant suggestion into a user requirement unless the user clearly approves it.
- Do not infer missing product behavior, technical choices or permissions. Ask when a decision materially affects implementation.
- Update this note when a meaningful development decision is made in conversation. Keep entries concise, dated and factual; remove or supersede stale notes rather than letting contradictions accumulate.

## Current discussion — 2026-12-27

### Floating character movement

**User's product direction:** Genie is intended to feel like a personal Android assistant represented by a floating character. The user asked whether the character could move around the screen, rather than remain in one fixed position.

**Technical feasibility:** Yes. Android's overlay window can be repositioned through `WindowManager`; smooth movement can be implemented by updating its layout position over time.

**Behaviors discussed as possible design directions (not all approved as final requirements):**
- Allow the user to drag the character around the usable screen.
- Let Genie reposition itself when useful, while avoiding important screen content.
- Consider moving near a relevant area during a task and resting near an edge when idle.
- Keep the character within usable screen bounds and avoid obstructing controls, text or the keyboard.

**Implementation status:** These intelligent movement behaviors are not yet implemented or device-tested. The current repository has a draggable overlay; inspect the current overlay source before making changes. Do not describe contextual positioning, automatic avoidance or remembered positioning as existing functionality.

**Next decision/work:** Refine the movement behavior into a small, testable Stage 1 scope before implementing it. Preserve manual user control and the existing Stop mechanism. Test overlay bounds, keyboard interaction, app switching, lifecycle interruptions and low-memory behavior.

## Existing project baseline

- The repository is a private Android project. The user builds with AndroidIDE.
- Minimum Android version is API 26 (Android 8.0).
- Reliability and user control take priority over feature count.
- The floating overlay and accessibility/action foundations have source implementations, but physical-device validation remains outstanding.
- AI provider integration, screenshot capture and saved routines are not yet implemented in the baseline described by the README.
- Never generate or publish an APK/release without the user's explicit approval.

For implementation details and current completion checklists, consult `docs/ARCHITECTURE.md`, `docs/ROADMAP.md`, `docs/TESTING.md` and the source code.
