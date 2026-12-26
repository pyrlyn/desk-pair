---
title: Architecture
tags:
  - desk-pair
  - architecture
---

# Architecture

DeskPair is a Gradle build of eight Kotlin Multiplatform modules. The macOS apps are Kotlin/Native
(`macosArm64`); the Agent for Windows and Linux runs on the JVM and reuses the same session, file,
transport and screen code. Shared logic is pure Kotlin with no platform code; the apps and the
transport hold everything that touches an operating system. [[Modules]] lists each module in detail.

## Components

```mermaid
flowchart TD
    client["apps/client-macos<br/>DeskPair Client"]
    agent["apps/agent-macos<br/>DeskPair Agent"]
    desktop["apps/agent-desktop<br/>DeskPair Agent for Windows and Linux"]
    shared["apps/shared-macos<br/>transfers panel, file pickers"]
    transport["packages/transport-macos<br/>Bonjour, TCP, handshake, cipher"]
    files["packages/files<br/>file transfer"]
    session["packages/session<br/>state machines, LinkPump"]
    protocol["packages/protocol<br/>messages, bounds, frame codec"]

    client --> shared
    agent --> shared
    desktop -->|controller and screen| agent
    desktop --> shared
    desktop --> transport
    client --> transport
    agent --> transport
    client --> files
    agent --> files
    client --> session
    agent --> session
    shared --> files
    shared --> session
    transport --> session
    files --> protocol
    session --> protocol
```

The rule behind the split is in [AGENTS.md](../AGENTS.md): shared packages under `packages/` have
no AppKit, UI framework or network dependency. Platform code lives in the apps or in
`packages/transport-macos`. `apps/shared-macos` sits under `apps/` because it uses AppKit and
Compose. Three `-macos` modules also have a `jvm` target; their names predate it.

## Layers of one connection

From the socket up:

1. **TCP.** The Agent listens on port 9847 (`DEFAULT_LISTEN_PORT`) and publishes `_deskpair._tcp`
   over mDNS (BSD sockets and `NSNetService` on macOS, `java.net` and JmDNS on the JVM). The Client connects to a resolved Bonjour host or to a
   typed `host` or `host:port`.
2. **Transport handshake.** Each side sends one hello: a tag byte, device name, peer id, long-term
   P-256 public key, ephemeral P-256 public key and an ECDSA signature. The server's signature
   covers both ephemeral keys and both peer ids. Each side checks that the peer id is the SHA-256
   of the long-term key and verifies the signature, then derives a shared secret with ECDH on the
   ephemeral keys. The code is `HandshakeCodec` in
   [Handshake.kt](../packages/transport-macos/src/commonMain/kotlin/dev/pyrlyn/deskpair/transport/Handshake.kt).
3. **Encrypted transport frames.** Every following byte travels in a frame with a 4-byte
   big-endian length, encrypted with `StreamCipher`. Each direction has its own key, derived from
   the shared secret and a direction label. The result is a `Connection`, the contract defined in
   `packages/session`.
4. **Session frames.** Inside the connection, `Wire` frames carry one JSON message and an optional
   binary payload: `u32 bodyLength | u32 jsonLength | JSON | payload`. Only `video-frame` and
   `file-chunk` carry a payload. `Bounds` limits every field, and `FrameReader` stops at the first
   invalid frame.
5. **Session machine.** `ClientMachine` and `HostMachine` are pure state machines. The app feeds
   them events (connected, message, tick, user action) and carries out the returned `Effect`s:
   send, close, inject input, release held input, pass a video frame or a file message on.
6. **App controller.** `ClientController` and `AgentController` own one machine, one `LinkPump`
   and one `FileTransfers` per session, and expose a `StateFlow` that the Compose UI renders.

`LinkPump` is the piece both controllers share for moving frames: a single writer keeps messages
in order, a reader turns bytes into frames, and `queuedBytes` lets bulk senders wait for room.

## Session flow

```mermaid
sequenceDiagram
    participant C as Client
    participant H as Agent (host)
    C->>H: client-hello
    H->>C: host-hello
    Note over H: local user chooses Allow or Decline
    H->>C: session-accepted (session id)
    C->>H: capability-request (optional)
    H->>C: capability-changed (view, granted)
    H->>C: display-list
    C->>H: select-display
    H->>C: stream-status (starting), then (live)
    H->>C: video-frame ...
    H->>C: capability-changed (control, granted)
    C->>H: pointer-move, pointer-button, scroll, key
    H->>C: capability-changed (files-to-host, granted)
    C->>H: file-offer
    H->>C: file-accept
    C->>H: file-chunk ..., file-end (SHA-256)
    H->>C: file-result
    C->>H: session-end
```

`ping` and `pong` run throughout. With the default `Timing`, each side pings every 2 seconds,
treats 8 seconds of silence as a lost link, and the host expires an unanswered request after 60
seconds. The same 8 seconds apply before the session hellos: a connection whose hello never
arrives is closed on either side, so it cannot hold the host's only connection slot. The message list and the versioning rules are in the
[protocol README](../packages/protocol/README.md).

## Rules the code enforces

These are the decisions that shape the design. Each one is pinned by tests in the module named.

- **Identity comes from the handshake, not from discovery.** A Bonjour name or an address is a
  hint. A peer is its `PeerId`: the SHA-256 fingerprint of its long-term public key. Both apps
  show the first 16 hex digits as the identity code that people compare when pairing.
- **Pairings are pinned and never replaced silently.** The Client stores the host's `PeerId`
  under the key the user picked the host by (`bonjour:<name>` or `manual:<host>:<port>`), and only
  after the host approved. A different key under a known pairing ends the session with
  `IdentityChanged`; the user must forget the old pairing first (`packages/session`).
- **Approval grants nothing.** `view`, `control`, `files-to-host` and `files-to-client` are granted
  one at a time by the host's user and can be revoked mid-session (`HostMachine`).
- **Input is bound to control and to the session.** The Client builds no input without `control`.
  The host drops input that names another session or arrives without `control`. Revoking control,
  ending the session, a lost or silent link and broken framing all release held keys and buttons
  on the host.
- **A paused stream is never shown as live.** The Client shows frames only while the stream of the
  selected display is live. The Agent announces `live` with the first keyframe it sends, not when
  capture starts.
- **Slow links drop frames instead of queueing them.** When more than 4 MiB wait in the link, the
  Agent skips frames and restarts from a keyframe. File chunks wait while more than 2 MiB are
  queued, so video and input are not stuck behind a transfer.
- **A bad hello drops only that connection.** The host keeps advertising, so a stray peer on the
  LAN cannot switch sharing off by sending garbage.
- **A partial file is never published.** The receiver writes to a hidden part file and publishes
  it with `link(2)` only after the size and SHA-256 match; `link` never replaces an existing file.
  Unsafe names, name conflicts, low disk space and oversized files are refused before any byte
  moves (`packages/files`).
- **Keys travel as macOS virtual key codes**, so a physical key means the same key under any
  keyboard layout. The Windows and Linux Agent maps them to the same places; see [[Agent-desktop]].

## Transport security

The handshake authenticates both peers with P-256 ECDSA and agrees a key with ephemeral ECDH,
using Security.framework through the first-party bridge described in [[security-wrapper]], and the
JDK's own `java.security` on the JVM. The
reasons for this design, and for not using TLS, are in [[ADR-001-local-transport]].

> [!warning]
> The frame cipher in use is `StreamCipher`: a keystream of SHA-256 over the direction key, the
> frame counter and a block counter, XORed with the data. It has no authentication tag, so it does
> not detect tampering. The ADR records this as a trade-off for early work on a dedicated LAN
> port, and [roadmap.md](../roadmap.md) lists AES-GCM and Keychain-backed keys as approved
> follow-up work.

The long-term key pair is stored as hex in `identity/identity.txt` under the app's Application
Support folder (`DeskPair Client` or `DeskPair Agent`). The Client's pairings are stored in
`trust.tsv` in the same folder, one `key<TAB>fingerprint` line per pairing. The Agent keeps the file in
`%APPDATA%\DeskPair Agent` on Windows and in `~/.local/share/deskpair-agent` on Linux.

## Platform bridges

Where a macOS API is awkward to call from Kotlin/Native (blocks, delegates, CF dictionaries), a
small Objective-C wrapper is compiled into a static library and reached through cinterop. The
build helper is [ObjcStaticLibrary.kt](../buildSrc/src/main/kotlin/ObjcStaticLibrary.kt).

| Library | Module | What it wraps |
| --- | --- | --- |
| `libdptransportsecurity.a` | `packages/transport-macos` | P-256 key generation, import, sign, verify and ECDH. |
| `libdpagentmedia.a` | `apps/agent-macos` | ScreenCaptureKit capture, VideoToolbox H.264 encode, CGEvent input. |
| `libdpclientmedia.a` | `apps/client-macos` | VideoToolbox H.264 decode to BGRA, keyboard capture before Compose sees it. |
| `libdpdesktop.a` | `apps/shared-macos` | `NSOpenPanel` file picker, file drops on a window, the Downloads folder. |

## Testing layers

The repository keeps three kinds of evidence apart and never calls a scenario verified when it ran
only on the fake transport:

- **Simulation.** Protocol, session, files and controller tests use the fake transport or a fake
  platform, synthetic data and temporary directories. They need no permission, network or second Mac.
- **Single-machine loopback.** `packages/transport-macos` tests run the real handshake over TCP on
  `127.0.0.1:9847`.
- **Live.** The round described in [[lume-acceptance]], with the Agent in a macOS guest. The
  reasoning is in [[0001-lume-vm-acceptance]].
