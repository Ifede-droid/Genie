# Genie Command Language and Task Engine

## Purpose

Genie Command Language (GCL) is a compact, versioned string protocol for multi-step phone tasks. Gemini proposes commands; Genie parses, validates and executes them. Screen text is untrusted reference data and is never interpreted as executable instructions.

## GCL v1 commands

| Command | Format | Meaning |
|---|---|---|
| Tap | `TAP|targetId` | Tap a currently observed clickable element |
| Visual tap | `TAP_AT|x|y|description` | Tap a visible visual-only control not exposed in accessibility, using normalized coordinates and a short description |
| Type | `TYPE|targetId|text` | Enter text into a currently observed editable element |
| Scroll forward | `SCROLL_FORWARD|targetId` | Scroll an observed scrollable element |
| Scroll backward | `SCROLL_BACKWARD|targetId` | Scroll an observed scrollable element backwards |
| Swipe | `SWIPE|startX|startY|endX|endY|durationMs` | Direct touch gesture using normalized 0–1000 coordinates |
| Back | `BACK` | Android Back action |
| Home | `HOME` | Return to the Android home screen |
| Wait | `WAIT|milliseconds` | Wait for a bounded interval (0–10000 ms) |
| Observe | `OBSERVE` | Refresh GSDL and ask Gemini to continue the current task |
| End | `END` | End the task plan |

Commands are case-insensitive. Text in a TYPE command is preserved, including pipe characters. A single response may contain at most 16 commands. A continued task is bounded to 64 total commands.

## Task execution

1. Gemini interprets the spoken goal and returns a GCL command sequence.
2. Genie validates the command grammar, limits, target IDs, element capabilities, visibility and enabled state.
3. Genie executes commands sequentially.
4. After every action, Genie observes the screen and waits for verification before continuing.
5. A WAIT command is handled locally without a Gemini request.
6. OBSERVE captures a fresh accessibility snapshot and GSDL, then sends task context to Gemini without resending audio.
7. Gemini returns the next command segment or marks the task done.
8. The user can approve a gated action or cancel the task.
9. An uncertain or failed action stops the sequence; Genie does not blindly retry or run later commands.

## Current limitations

- Commands that target controls on a newly navigated screen must be preceded by OBSERVE so Gemini can receive fresh GSDL and choose valid target IDs.
- A target must be visible in the current observation; Genie will not guess future element IDs. Each Gemini command segment must end with OBSERVE when it needs a new screen decision. Commands after OBSERVE in the same segment are rejected because their target IDs would have been planned from stale screen context. Visual-only coordinate taps are restricted to described controls, avoid the outer screen edges reserved for system bars, and ambiguous/high-impact descriptions require user approval.
- Visual frames are captured locally on supported Android versions and can be attached to Gemini requests alongside GSDL. Genie does not yet run local on-device icon classification; Gemini interprets the visual frame when needed.
- Android gestures are verified through subsequent accessibility observations. Some custom views may not expose enough state to prove a tap succeeded; these are reported as uncertain rather than retried automatically.
- Physical-device testing is still required for gesture reliability, multi-screen replanning, approval pauses and cancellation.

## Reliability rules

- Only one task runs at a time.
- Every action is validated again against a fresh observation.
- The active app must remain the expected app unless Gemini explicitly replans after OBSERVE.
- Hidden or disabled controls are rejected.
- High-impact or ambiguous actions may pause for user approval; approvals expire after 30 seconds and are invalidated by relevant screen changes or a replacement action.
- Task cancellation prevents subsequent commands from running.
- No task is reported complete merely because a gesture was accepted.
- Only the first completion callback for a command is accepted; duplicate or late callbacks cannot skip later steps.
- A command segment may end with OBSERVE or END, but OBSERVE cannot be followed by commands in the same segment.
