# DeskPair

GitHub: https://github.com/pyrlyn/desk-pair

Control one Mac from another over a local network: a visible, opt-in Agent on the host Mac and a Client on the operator's Mac.

## Decisions

- **Ownership of shared code.** The Client work stream owns the shared foundation: the Gradle root, the toolchain pin, `packages/protocol`, `packages/session` and the fake transport. The Agent work stream consumes them and proposes changes through PRs to those packages. There is one protocol.
- **UI framework is open.** The apps may use Compose, whose desktop target runs on the JVM, while `PLAN.md` asks for Kotlin/Native binaries. Until the creator decides, shared packages stay UI-neutral and no UI framework is pinned.
- **Wire format v1.** Length-prefixed frames carry JSON control messages (kotlinx.serialization) and raw binary payloads for video and file chunks. See `packages/protocol/README.md`.
