# DeskPair: implementation plan

## Product and first release

DeskPair lets an operator use another computer on the same local network. **DeskPair Agent** runs on the computer being controlled: a Mac, or a Windows or Linux computer. **DeskPair Client** runs on the operator’s Mac. The first complete workflow is: start Agent → find it in Client → approve pairing on Agent → view the desktop → control the desktop → drag a file each way → end the session. The Client is macOS only. All runtime traffic stays on the local network; no account, relay or Internet connection is required.

Both applications live in this repository and share one versioned protocol. The Agent must be visible and opt-in; there is no unattended access in this scope. A connected local person can stop the session immediately. Use only the permissions granted by macOS. No background elevation, shell execution endpoint, arbitrary file browser, or silent clipboard sharing is needed.

## Package boundaries

| Package | Responsibility |
| --- | --- |
| `apps/agent-macos` | Local approval, visible session status, macOS permissions, desktop capture, authorized input and file destination selection. |
| `apps/agent-desktop` | The same Agent for Windows and Linux on the JVM: capture, input and packaging for those systems. The controller and the screen come from `apps/agent-macos`. |
| `apps/client-macos` | Discovery, pairing, remote viewport, local input mapping, file-transfer UI, session state and disconnect. |
| `packages/protocol` | Shared Kotlin wire models, version and capability negotiation, explicit bounds, error codes and golden fixtures. |
| `packages/session` | Shared Kotlin session state machine, identity and capability rules, flow control and fake transport interfaces. No AppKit dependencies. |
| `packages/transport-macos` | Local discovery and authenticated encrypted transport using platform facilities. Both apps consume a small documented API. |
| `packages/files` | Shared transfer metadata, chunk validation, integrity and cancellation; native file access stays in the Agent and Client boundaries. |
| `native/zig/<package>` | Optional first-party packages for measured pixel processing, rendering calculations or similar hotspots. Not needed to start. |

Keep UI, macOS adapters and shared Kotlin separate. Use Kotlin Multiplatform for shared logic and Kotlin/Native for macOS binaries and platform adapters. Pick and pin one reproducible Gradle/Kotlin/Xcode setup; begin on real Apple Silicon Macs. Document the deployment target actually verified, rather than claiming broad compatibility. Use a small platform bridge only when an API cannot be called cleanly from Kotlin/Native.

Every library owns a public API, build instructions and tests. Dependencies must be explicit, with no relative imports into another package's internals. Keep a Zig package separately buildable and testable; expose a narrow versioned C ABI with documented buffer ownership and errors. Prove output parity and a measurable gain before replacing a Kotlin/native path. Reserve `third_party/` for external vendored dependencies.

## Build and verification order

### M0 · Reproducible workspace

Create both runnable macOS app shells, shared packages and a fake transport. Pin the toolchain and put local commands for build, test, package and log collection in the README. Use explicit test data directories and synthetic display/file fixtures. The milestone passes when a clean checkout builds both app bundles and tests run without privacy dialogs, a second Mac or live discovery.

### M1 · Local discovery, pairing and session lifecycle

Agent advertises only when the local user enables it. Client lists nearby hosts; optionally allow manual local-address entry when discovery is blocked. Discovery names and addresses are hints, not identity. Use a vetted encrypted transport, authenticated by explicit local pairing; never trust the LAN or accept a certificate/identity change silently. Support pairing rejection, expiry, revoked trust, app restart, network interruption and local disconnect. Start with one controlling Client. Never automatically re-enable control after a broken or revoked session.

User-facing states: not advertising, searching/no hosts, waiting for approval, paired, active, disconnected, denied and incompatible. Report failure without logging secrets. Verify with two Macs on an isolated LAN with Internet access off: approved peers connect, an unpaired peer cannot obtain any capability, spoofed discovery data does not change the trusted identity, and revocation/disconnect stops access.

### M2 · Read-only remote viewport

Use the documented macOS screen-capture APIs and normal permission UI. Start with one selected display; show current host/display and session status in both apps. Pick a platform-supported video encode/decode path; apply bounded buffering and drop stale frames instead of building an unbounded queue. Render the correct aspect ratio and make scale explicit. Handle denied/revoked capture permission, display change, lock, interruption and reconnect without showing stale frames as live. Establish a baseline before tuning: time to first frame, frame rate, latency, CPU, memory and bandwidth for an idle desktop and a repeatable moving workload. Keep measurements and their conditions, not invented targets.

### M3 · Mouse and keyboard

Treat control as a separate capability from viewing. Require explicit host approval and the standard macOS permissions. Handle pointer move, click, drag, scroll, modifier combinations, keyboard transitions and non-US layouts. Map coordinates through scaling, letterboxing, Retina and display bounds; actions outside the displayed region must not reach the host. On lost focus, disconnect, permission loss, pause or revocation, release held keys/buttons and ignore queued input from the old session. The local operator can end the session without the remote Client’s cooperation.

Acceptance: on a disposable target app, use mouse and keyboard to select, type, scroll, drag and use representative shortcuts. Verify permission-denied and view-only behavior, then disconnect mid-drag and mid-modifier to prove no input remains stuck.

### M4 · File drag-and-drop in both directions

Start with user-selected regular files. Client to Agent: drop a local file into the session; Agent identifies the sender and shows the offer, lets the host choose or confirm a destination, reports progress and allows cancellation. Agent to Client: the Agent user explicitly selects or drags the files to send; Client accepts to a local destination. Do not imply transparent dragging from arbitrary remote Finder windows unless that exact interaction is implemented and verified. Stage partial data in the receiving app’s temporary area; verify content and size before publishing a completed file. Never overwrite without a clear conflict choice. Refuse unsafe names/paths, symlinks and unexpected types; do not let remote data choose a destination. Cap file size, count and storage use.

Acceptance: transfer empty, small, large and Unicode-named files both ways; compare hashes; verify cancellation, disconnect, invalid names, collisions and insufficient disk. Originals remain unchanged, and incomplete files do not appear as completed.

### M5 · Stabilization and release readiness

Run the full workflow twice across two authorized Macs, swap host/client roles, and repeat with the Internet disabled. Test permission recovery, network changes, sleep/wake, denied pairing, mismatched protocol version, hung peer, slow receiver and app restart. Run the automated protocol/session/transfer suites with synthetic data, plus app-level checks and a two-Mac acceptance checklist. Record exact commit, macOS version, machine, commands and results; clearly separate simulation, local test and physical two-Mac evidence. Document limitations and recovery steps. No release publication or deployment is implied by the plan.

## References

- [Apple: Capturing screen content in macOS](https://developer.apple.com/documentation/screencapturekit/capturing-screen-content-in-macos)
- [Kotlin: Interoperability with C](https://kotlinlang.org/docs/native-c-interop.html)
