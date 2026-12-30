---
status: in progress
priority: P1
complexity: 5
readiness: 90%
agent: Claude Code / claude-opus-5-6
---

# T6. DeskPair Agent for Windows and Linux

The Agent runs only on macOS, so a Mac operator cannot help someone on a Windows or Linux
computer. Done means: the same DeskPair Client connects to an Agent on Windows (x64) and on Linux
(x64 and arm64, X11 and Wayland), with the same approval, capabilities, screen, input and file
transfer as the macOS Agent, and with no change to the wire protocol.

Decisions by the creator: the JVM with Compose, one module for both systems and the Agent screen
shared with macOS; X11 and Wayland in the first version; Windows is only built and tested for now,
without a live check.

Execution plan:

1. Add a `jvm` target to `protocol`, `session`, `files` (with JVM disk access), `transport-macos`
   (TCP, JmDNS, `java.security`), `shared-macos` and `agent-macos` (common code only). Move the
   handshake over a socket and the encrypted connection to common code instead of copying them.
   The module directories keep their names here so that open pull requests still merge.
2. Add `apps/agent-desktop`: capture, H.264, input, and the Windows, X11 and Wayland adapters.
3. Make the Agent and Client wording neutral where the host may not be a Mac.
4. Verify: `./gradlew check`; the Client's macOS transport against the JVM one; a new Lima VM for
   Linux. Report what did not run.

Left: a live check on Windows and of the installers.

Check: `./gradlew check` passes, and an Agent on Linux shows its screen, takes input and exchanges
a file with a DeskPair Client on a Mac.
