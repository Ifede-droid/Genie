# Repository collaboration notes

Claude is used for planning, code review and debugging. Its intended repository access is read-only. It should not push commits, change repository settings or modify files through a write-enabled integration.

ChatGPT's connected GitHub integration is used for authorized repository edits.

## Shared development context

Before reviewing or proposing work, read [docs/DEVELOPMENT_HANDOFF.md](docs/DEVELOPMENT_HANDOFF.md) for meaningful decisions and developments discussed with the user outside the repository.

The handoff is context, not an app specification:
- Distinguish user-confirmed requirements from ideas merely discussed.
- Treat source code as the authority for implementation status.
- Do not infer approval, implementation or technical decisions that are not recorded.
- Keep the handoff concise and update it when meaningful new decisions are made.

## Review expectations

- Review the current branch and actual source before proposing changes.
- Prioritize correctness, lifecycle safety, Android API compatibility and privacy.
- Do not assume the legacy Phone Command Player implementation is correct.
- Do not add AI control before the floating-character milestone is stable.
- Do not generate or publish an APK/release without the user's explicit approval.
- Flag uncertain Android platform behavior and verify it against current official documentation.
