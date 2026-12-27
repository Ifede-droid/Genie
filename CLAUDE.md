# Repository collaboration notes

Claude is used for planning, code review and debugging. Its intended repository access is read-only. It should not push commits, change repository settings or modify files through a write-enabled integration.

ChatGPT's connected GitHub integration is used for authorized repository edits.

## Review expectations

- Review the current branch and actual source before proposing changes.
- Prioritize correctness, lifecycle safety, Android API compatibility and privacy.
- Do not assume the legacy Phone Command Player implementation is correct.
- Do not add AI control before the floating-character milestone is stable.
- Do not generate or publish an APK/release without the user's explicit approval.
- Flag uncertain Android platform behavior and verify it against current official documentation.
