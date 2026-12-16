---
status: in progress
priority: P0
complexity: 5
readiness: 90%
agent: Claude Code / claude-opus-5-5
---

# T4. Agent app and Lume VM end-to-end

DeskPair has a Client and a transport but nothing to connect to. Done means: `apps/agent-macos` hosts sessions (Bonjour publish, pairing approval, ScreenCaptureKit capture to H.264 frames, CGEvent input, files both ways); the Client shows live frames, forwards mouse and keyboard only inside the remote image and only with control, and moves files both ways; and the whole flow is proven live against a Lume macOS VM created for this task, with evidence in the PR.

## Execution plan

1. Transport fixes the stream needs: no dropped frames per read, per-direction keys, whole-frame writes, no SIGPIPE, name resolution for Bonjour hosts, frame limit that fits a full protocol frame.
2. Shared build helper for first-party Objective-C wrappers (`buildSrc`), used by transport and both apps.
3. `packages/session`: `HostMachine.sendStream`, `LinkPump` shared by both apps.
4. `packages/files`: transfer engine (prompt, progress, cancel, name conflict, low space, hash check) plus POSIX folder and CommonCrypto hashing.
5. `apps/agent-macos`: controller (testable with a fake platform), Objective-C capture/encode/input wrapper, Compose UI, unsigned ad-hoc-signed bundle.
6. Client: H.264 decode, letterboxed viewport, pointer and keyboard mapping, edge return, file send and receive, Bonjour browse.
7. Lume VM `deskpair-agent`: clone snapshot before each acceptance round, deploy Agent through a read-only shared folder, run the Client on the host.
8. Docs: ADR for the Lume setup, how-to for enable, disable, test, limitations.

Check: `./gradlew check :apps:client-macos:assembleApp :apps:agent-macos:assembleApp --no-build-cache --no-configuration-cache` passes, and the PR lists live VM evidence for each acceptance step and what was not run.
