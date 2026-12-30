> [!WARNING]
> **In development.** This project has no stable release yet.

<h1><picture><source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg"><img src="assets/logo.svg" width="32" height="32" align="absmiddle" alt=""></picture> DeskPair</h1>

DeskPair is an open-source project for controlling a computer from a Mac over a local network.

## First milestone

- An agent runs on the computer being controlled (macOS, Windows or Linux); a macOS client connects to it.
- View the remote desktop and interact using the mouse and keyboard.
- Transfer files by dragging them between the client and remote session.
- Keep connections on the local network. Internet access, cloud relays and unattended access are out of scope for the first milestone.
- Pair explicitly, keep active sessions visible on the host, and let the host end a session at any time.

## Stack

Kotlin Multiplatform for shared code and Kotlin/Native for the macOS client and agent. The agent for Windows and Linux runs on the JVM.

## Package boundaries

- Keep shared Kotlin code and the macOS client and agent in separate modules. Each package owns its public API, build and tests; consumers import the API rather than reaching into implementation directories.
- Keep first-party Zig packages under [`native/zig/`](native/zig/). Consider Zig for measured bottlenecks such as pixel processing, rendering calculations or other compute-heavy work; Kotlin remains the baseline.
- Use a narrow, documented, versioned C ABI between Zig and Kotlin/Native. Keep each native package independently buildable and testable so it can move to a separate repository without rewriting consumers.
- Reserve `third_party/` for externally maintained vendored dependencies, not DeskPair's own code.

## Development

Start with the [implementation plan](PLAN.md) and [agent prompt](AGENT_PROMPT.md).

Documentation is an Obsidian vault that starts at [docs/Home.md](docs/Home.md).

## Build

Requires an Apple Silicon Mac with Xcode and [mise](https://mise.jdx.dev).

```bash
mise install
./gradlew check
```

`check` builds the shared packages for `macosArm64` and the JVM and runs their tests. They need no privacy permission, second Mac or network.

| Package | What it holds |
| --- | --- |
| [`packages/protocol`](packages/protocol/README.md) | Wire models, version negotiation, bounds, frame codec and golden fixtures |
| [`packages/session`](packages/session/README.md) | Client and host session state machines and a fake transport |
| [`packages/transport-macos`](packages/transport-macos/README.md) | Local TCP transport, pairing handshake, trust store; Bonjour publish |
| [`apps/client-macos`](apps/client-macos/README.md) | DeskPair Client app shell (Compose), simulated hosts plus transport rows |
| [`apps/agent-desktop`](apps/agent-desktop/README.md) | DeskPair Agent for Windows and Linux |

## Status

The shared protocol, session and files packages are tested on a fake transport. `apps/agent-macos` shares the screen, mouse, keyboard and files with an approved Client, and `apps/client-macos` finds Agents over Bonjour or by address. The whole flow was proven live with the Agent in a Lume macOS VM ([how](docs/lume-acceptance.md), [why](docs/adr/0001-lume-vm-acceptance.md)). A round with two physical Macs and the stronger transport cipher are still open; see `plan/` and `roadmap.md`.

## License

Apache License 2.0. See [LICENSE](LICENSE).
