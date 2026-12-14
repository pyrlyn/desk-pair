# DeskPair

DeskPair is an open-source project for controlling one Mac from another over a local network.

## First milestone

- A macOS agent runs on the Mac being controlled; a macOS client connects to it.
- View the remote desktop and interact using the mouse and keyboard.
- Transfer files by dragging them between the client and remote session.
- Keep connections on the local network. Internet access, cloud relays and unattended access are out of scope for the first milestone.
- Pair explicitly, keep active sessions visible on the host, and let the host end a session at any time.

## Stack

Kotlin Multiplatform for shared code and Kotlin/Native for the macOS client and agent.

## Package boundaries

- Keep shared Kotlin code and the macOS client and agent in separate modules. Each package owns its public API, build and tests; consumers import the API rather than reaching into implementation directories.
- Keep first-party Zig packages under [`native/zig/`](native/zig/). Consider Zig for measured bottlenecks such as pixel processing, rendering calculations or other compute-heavy work; Kotlin remains the baseline.
- Use a narrow, documented, versioned C ABI between Zig and Kotlin/Native. Keep each native package independently buildable and testable so it can move to a separate repository without rewriting consumers.
- Reserve `third_party/` for externally maintained vendored dependencies, not DeskPair's own code.

## Development

Start with the [implementation plan](PLAN.md) and [agent prompt](AGENT_PROMPT.md).

## Status

Project setup only. The client and agent have not been implemented yet.

## License

Apache License 2.0. See [LICENSE](LICENSE).
