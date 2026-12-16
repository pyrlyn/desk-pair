# DeskPair Client for macOS

The operator's app. Compose Multiplatform on Kotlin/Native (`macosArm64`).

## State

An app shell over the shared session machine:
- host list;
- pairing request with the host's identity code;
- active session with separate view-only and control states;
- the reason a session ended.

All hosts are **simulated**: `SimulatedHost` runs the shared `HostMachine` in-process over `FakeTransport`, with a script in place of the person at the host. No network, discovery or encryption is involved. Video, input forwarding and file transfer are not built yet.

| Simulated host | Behaviour |
| --- | --- |
| approves, view only | approves, grants view, never grants control |
| Studio Mac | approves, grants view, grants control on request |
| grants control, then revokes it | revokes control after a few seconds |
| declines the request | denies |
| runs protocol 2.0 | incompatible version |
| Studio Mac (different key) | same pairing key as Studio Mac with another identity; refused once Studio Mac is paired |
| drops the connection | closes the link mid-session |
| ends the session | the host ends the session |

## Commands

```bash
./gradlew :apps:client-macos:check
./gradlew :apps:client-macos:assembleApp
open "apps/client-macos/build/app/DeskPair Client.app"
```

The bundle is unsigned and meant for local runs. It was verified on macOS 27.0.1 (arm64), and `LSMinimumSystemVersion` says so.
