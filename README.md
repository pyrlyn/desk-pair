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

## Status

Project setup only. The client and agent have not been implemented yet.

## License

Apache License 2.0. See [LICENSE](LICENSE).
