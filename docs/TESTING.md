# Genie testing checklist

## Before testing

- Use JDK 17 and Android SDK platform 35.
- Open the repository in AndroidIDE or Android Studio and run Gradle sync.
- Install only a debug build after the user explicitly approves APK generation.
- Test on a spare device or a non-sensitive app first. Do not test against banking, payment or private-message screens.

## Stage 1 — Floating overlay

1. Launch Genie and deny overlay permission. Confirm the app explains that permission is needed and does not crash.
2. Grant overlay permission and start Genie.
3. Confirm the floating bubble appears above another app.
4. Drag the bubble around the screen and tap it.
5. Open and close the control panel.
6. Tap Stop and confirm automation stops and the foreground notification is removed.
7. Repeat after rotating the device and after returning to Genie from another app.

## Stage 2 — Observation

1. Enable Genie screen observation in Android Accessibility settings.
2. Open a simple settings or demo screen.
3. With that screen still open, tap the Genie bubble and choose Observe current screen.
4. Confirm visible elements receive temporary numbered IDs.
5. Confirm password fields display only a mask.
6. Change the underlying app or screen, then verify old numbered targets are rejected.
7. Check behavior on Android 8–10 (accessibility elements only) and Android 11+.

## Stage 3 — Guarded actions

1. Unit-test schema version, missing target, invalid text and unsupported input.
2. Confirm an action with an old observation ID is rejected.
3. Confirm an action targeting a missing node is rejected.
4. Confirm click actions on labels such as Send, Buy, Delete or Publish require approval.
5. Confirm an unlabeled clickable control also requires approval.
6. Confirm Stop clears pending approval and prevents further execution.
7. Confirm text entry only targets an enabled editable field.
8. Confirm the executor waits a bounded interval, re-observes and reports verified or uncertain.
9. Confirm uncertain outcomes never trigger automatic retries.
10. Confirm the user can always stop the overlay from its floating controls.

## Hybrid — Gemini voice and guarded one-step actions

**Status:** Fixes are on `fixes/claude-review-screen-approval-speech`, based on the latest `feature/gemini-voice-stage-a` head. Source has not been compiled or device-tested. No APK or release is part of this work.

Before testing:
- Save a Google AI Studio API key in Genie. Confirm the field is password-style and the key status reports **Saved securely**.
- Grant overlay permission, screen observation and microphone permission. Genie must request microphone permission in MainActivity before starting its foreground service.
- Use a non-sensitive demo app or the home screen. Do not test against banking, payment, authentication or private-message screens.

Manual tests:
1. Tap the floating character. Confirm the badge says **Listening**. Switch to another app, speak a short request, pause, and confirm Genie replies aloud.
2. Without tapping again, speak a second request after the first reply. Confirm the same session listens and responds again.
3. Start a request and tap the character while Genie says **Thinking**. Confirm recording stops, the request is cancelled, and no stale reply is spoken afterwards.
4. From the home screen, say **“open Settings”**. Confirm Genie identifies the Settings target and opens it through the existing accessibility executor. Confirm the screen is re-observed after execution.
5. Delete the saved key and tap the character. Confirm a clear missing-key message is shown/spoken and no microphone session starts.
6. With the key saved but internet unavailable, speak a request. Confirm one concise connection error is spoken and the session keeps listening. Repeat until three consecutive failures, then confirm the session stops.
7. Confirm an invalid key and a rate limit each produce a concise message and stop the session without retrying.
8. Confirm the microphone is paused while Android TextToSpeech speaks, then resumes listening after speech completes.
9. Confirm no request contains keyboard/system windows, System UI, notifications or password fields. Confirm known financial/payment, email and messaging apps are refused locally. Confirm a Settings menu row named **Passwords & accounts** is allowed, while password/secret input fields and screens showing codes, card/account numbers or balances are blocked. Confirm the session stays alive after a privacy block.
10. Leave the session silent for 60 seconds. Confirm the session ends and the badge returns to **Idle**.
11. Long-press the character and confirm the current panel opens. Tap again and confirm recording, speech, pending network work and pending approval stop.

Hybrid acceptance:
- Audio clips are 16 kHz, mono, PCM16 WAV. A clip ends after about one second of silence or at 15 seconds; at least 300 ms of detected speech is required and 300 ms of pre-roll is retained. Noise-only clips are discarded locally.
- Every voice session has a unique ID. Responses from an ended session are discarded.
- Gemini actions are validated against the focused app's current eligible element IDs and the existing action-type set.
- Gemini never calls Android APIs directly; the overlay converts a validated proposal into the existing `GenieAction` contract and passes it through `execute()` and `ActionPolicy`. The actual action result is returned to the voice controller and spoken; action outcomes are added to conversation history.
- API key material is never logged or committed. Encrypted key storage uses Android Keystore AES-GCM.
- Foreground service startup is non-sticky.

Additional regression tests:
12. Open Settings and verify the clickable row **Display** is named from its non-clickable child text, then issue the command to open it.
13. Trigger an action requiring approval. Make unrelated noise / generate unrelated accessibility events, then approve. Confirm the approval remains pending and the original target is re-observed and uniquely matched.
14. Change to a different app or make the original target ambiguous before approving. Confirm Genie refuses to act.
15. Confirm the panel shows app, action, target and exact text to be entered. Confirm Approve and Cancel approval are visible.
16. Confirm approval expires after 30 seconds and tapping the character to stop the session cancels it.
17. Cause a rejected action. Confirm Genie speaks the rejection rather than the model's proposed success wording.
18. Confirm a successful action is spoken as verified only after the local verification callback; an uncertain result must be spoken as uncertain, with no retry.

## Current limitations

- Hybrid Gemini voice, approval preservation and one-action-per-utterance execution are source changes only; they remain uncompiled and untested on a physical device.
- Automatic multi-step chaining is deliberately deferred; the user must issue another voice command after each action.
- Screenshot observation, gesture-based coordinates and saved routines are not implemented.
- A changed screen is a conservative verification signal, not proof that every intended semantic outcome occurred.
- Speech detection uses a simple RMS threshold; it is not a full speech recognizer and may need device-specific tuning.


### Multi-window screen observation
1. Open an app and tap the Genie bubble, then choose **Observe current screen**. Confirm the focused application is listed and Genie is not.
2. Open the keyboard in an editable field and observe again. Confirm a keyboard window is listed when Android exposes it to accessibility.
3. Use split screen with two apps visible. Observe and confirm both application windows are listed when both are reported by Android.
4. Confirm password fields remain masked in every observed window.
5. Repeat with a modal/system surface. Note that Android only exposes windows considered interactive to the accessibility service; some visual content may not have readable accessibility nodes.


## Latest observation and character regression checks
1. Observe a browser with the keyboard open. Confirm each window has its own stable ID and per-window count.
2. Add the displayed per-window counts manually; confirm they equal the total captured element count exactly.
3. Confirm duplicate windows from the same package remain separate entries.
4. Use **Copy all** and **Copy window**. Paste into a safe notes field and verify the complete expected text is present.
5. Long-press/select text in the result area. Confirm Android selection handles and the Copy action are available.
6. Scroll the results without moving the header or action controls. Confirm the panel remains compact and the header does not clip.
7. Confirm Genie remains visible above another app and the character has clear breathing, head/eye movement, blinking and arm/leg motion while idle.
8. Watch an automatic traversal and manually drag during/after it. Confirm traversal stops immediately for manual movement, movement stays within screen bounds, and taps still open the panel.
9. Confirm opening the panel pauses automatic traversal and closing it allows traversal to resume.
10. Repeat portrait and landscape. Split-screen remains untestable on devices without split-screen support.
