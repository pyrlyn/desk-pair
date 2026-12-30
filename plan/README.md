# DeskPair

GitHub: https://github.com/pyrlyn/desk-pair

Control a computer from a Mac over a local network: a visible, opt-in Agent on the host (macOS, Windows or Linux) and a Client on the operator's Mac.

## Decisions

- **The Agent for Windows and Linux runs on the JVM with Compose.** Compose publishes no Kotlin/Native target for either system. One module covers both and shares the controller and the screen with the macOS Agent, which stays on Kotlin/Native.
- **Ownership of shared code.** The Client work stream owns the shared foundation: the Gradle root, the toolchain pin, `packages/protocol`, `packages/session` and the fake transport. The Agent work stream consumes them and proposes changes through PRs to those packages. There is one protocol.
- **All apps use Compose.** The Mac apps are Kotlin/Native, the Agent for Windows and Linux runs on the JVM. Shared packages stay UI-neutral.
- **Wire format v1.** Length-prefixed frames carry JSON control messages (kotlinx.serialization) and raw binary payloads for video and file chunks. See `packages/protocol/README.md`.
