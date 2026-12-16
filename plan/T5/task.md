---
status: in progress
priority: P1
complexity: 3
readiness: 80%
agent: Claude Code / claude-opus-5-5
---

# T5. Guided permissions onboarding for the Agent

macOS gives no app Accessibility or Screen Recording at install, and on macOS 27 the panes changed and a rebuilt app silently loses its grants (see `docs/adr/0001-lume-vm-acceptance.md`). Two status lines with an "Open settings" button were not enough to get a person through it. Done means the Agent walks its user through every permission it needs, one step at a time, as specified in `docs/agent-permissions.md`.

## Execution plan

1. Spec: `docs/agent-permissions.md` (steps, texts, detection, relaunch, when the flow shows).
2. `apps/agent-macos` commonMain: a UI-free `PermissionGuide` model (which step, when to show, when to suggest a relaunch), unit-tested with fake statuses.
3. Native calls in Kotlin through the Kotlin/Native `platform.*` bindings (AppKit, CoreGraphics, ApplicationServices), which is what Natigen macOS reuses for these frameworks; the Objective-C permission methods go away.
4. Compose: one step card at the top of the window, the rest of the window unchanged.
5. Live check in the Lume VM `deskpair-agent`: reset the grants with `tccutil`, follow the flow, record what was seen.

Check: `./gradlew check :apps:agent-macos:assembleApp` passes, and the PR lists the live VM steps and what was not run.
