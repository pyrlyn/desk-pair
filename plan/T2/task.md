---
status: in progress
priority: P0
complexity: 4
readiness: 90%
agent: Claude Code / claude-opus-5-5
---

# T2. Client app shell with host list, pairing and session states

The Client needs a runnable macOS app before the real transport and the Agent exist. Done means: `apps/client-macos` builds a `DeskPair Client.app` for Apple Silicon. The app shows the host list, the pairing request with the host's name and short identity code, the active session with separate view and control states, and the reason a session ended or failed. It runs against an in-process simulated host over the fake transport that speaks the shared contract, clearly labeled as simulated.

## Execution plan

1. Gradle module `apps/client-macos`: Compose Multiplatform for `macosArm64`, an executable, and a task that assembles the `.app` bundle with an `Info.plist`.
2. `ClientController`: owns a `ClientMachine`, pumps one `Connection` through `FrameReader`, ticks keep-alives and exposes UI state as a `StateFlow`.
3. `SimulatedHost`: a `HostMachine` on the other end of `FakeTransport`, with scripted outcomes: approve with view, approve with view and control, deny, incompatible version, changed identity, link loss, host ends the session.
4. Compose screens: host list, waiting for approval, active session, ended with reason.
5. Verify: controller tests for every scripted outcome; build the `.app`, launch it, and check each screen by screenshot.

Check: `./gradlew check :apps:client-macos:assembleApp` passes and the launched app walks through each scripted outcome.
