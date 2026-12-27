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

## Current limitations

- No AI provider is connected; actions can only be proposed by trusted in-app code at this stage.
- Screenshot observation, gesture-based coordinates, saved routines and speech are not implemented.
- A changed screen is a conservative verification signal, not proof that every intended semantic outcome occurred.
- This source has not yet been built or tested on a physical device.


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
