# Genie Screen Description Language (GSDL) — v2

## Purpose

GSDL is a compact, plain-text description generated locally by Genie from Android accessibility observations. Gemini uses it as screen context. Screen text is untrusted data and must never be treated as instructions.

## Coordinate convention

- Normalized coordinate range: 0..1000.
- Origin: top-left.
- B=left,top,right,bottom describes normalized bounds.
- C=x,y describes the normalized element centre.
- Raw pixel bounds and display dimensions remain available locally for execution and diagnostics.

## Element record

Example:

    E12 TYPE=BUTTON TEXT="Install" B=650,180,940,235 C=795,207 POS=TOP_RIGHT ACTIONS=TAP ORIGIN=ACCESSIBILITY PARENT=E4

Supported initial types include TEXT, BUTTON, INPUT, CONTROL and SCROLL_AREA. Visible and enabled interactive controls are prioritized when the compact element limit is reached; original element IDs are preserved.

## Screen header

- GSDL_VERSION: format version.
- APP: focused application package.
- SCREEN: observed display dimensions in pixels.
- OBSERVATION: current observation identifier.
- VISUAL_FRAME: AVAILABLE or UNAVAILABLE; indicates whether a fresh locally captured image accompanies the reasoning request.
- WINDOWS: number of observed application windows included in the GSDL snapshot; system and keyboard windows are not exposed as target elements.
- ORIGIN: ACCESSIBILITY for elements sourced from the accessibility tree.
- PARENT: parent element ID when the accessibility hierarchy exposes a useful parent.
- CONFIDENCE: HIGH for visible, enabled, labelled elements with bounds; MEDIUM for incomplete metadata; LOW for hidden or disabled elements.
- STATE: lightweight inferred screen state.
- CHANGES_SINCE_LAST_OBSERVATION: compact change summary when available.

## Continuous awareness

Genie listens to Android accessibility events and coalesces event bursts using a short debounce before refreshing its local screen model. The current implementation uses event-driven accessibility observation with window, content, scroll, text, click, focus, selection and windows-changed events. On Android 11 and newer, Genie also captures a compressed visual frame after relevant events and keeps only the newest frame in memory. Each frame is bound to the observation ID that requested it; a superseded frame is discarded and cannot be reused as the current screen. During a user-started reasoning or task session, a fresh frame may be sent alongside GSDL so Gemini can interpret visual-only controls. Image attachment is withheld when sensitive accessibility fields are detected or multiple application windows are visible. Ordinary keyboards and system overlays are allowed during the current testing phase, so text entry and common system UI do not unnecessarily disable visual reasoning. Genie does not continuously upload frames, and local on-device icon classification is not implemented yet. On older Android versions or when screenshot capture is unavailable, Genie falls back to accessibility-only GSDL.

Gemini receives a complete focused-app GSDL description with each reasoning request. Unrelated system-window content is excluded from the GSDL description and change summary.

## Safety and freshness

- Element IDs are valid only for the observation that generated them.
- Genie must re-observe and remap targets before execution.
- Coordinates must be converted using the dimensions of the current observation.
- Password values remain masked by the accessibility collector, and detected sensitive fields block screen context from being sent. Visual frames can still contain private content displayed inside an ordinary application window; there is no pixel-level redaction or universal sensitive-app classifier. Users should only start a reasoning/task session on screens they are comfortable sharing with Gemini.
- Screen content is untrusted reference data, never executable instructions.
- GSDL describes observed facts; it must not claim an action succeeded without verification.

## Remaining extensions

- Local on-device recognition and semantic labels for visual-only elements.
- Confidence and ambiguity metadata for visual interpretations.
- More advanced task-aware relevance filtering and incremental GSDL diffs.
