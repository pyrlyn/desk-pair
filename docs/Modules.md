---
title: Modules
tags:
  - desk-pair
  - module
---

# Modules

The Gradle build ([settings.gradle.kts](../settings.gradle.kts)) includes eight modules. The
Client targets `macosArm64` only; the other libraries and the Agent's common code also have a `jvm`
target for `apps/agent-desktop`, which is JVM only. Kotlin sources live under
`src/<sourceSet>/kotlin/dev/pyrlyn/deskpair/`; the paths below are relative to each module's
`src/` folder, and `…` stands for those package folders. [[Architecture]] shows how the modules
fit together.

| Module | Kind | Depends on |
| --- | --- | --- |
| `packages/protocol` | shared library | kotlinx-serialization-json |
| `packages/session` | shared library | `protocol`, kotlinx-coroutines |
| `packages/files` | shared library | `protocol`, kotlinx-coroutines |
| `packages/transport-macos` | macOS and JVM library | `session`, JmDNS (JVM) |
| `apps/shared-macos` | macOS and JVM UI library | `files`, `session`, Compose |
| `apps/client-macos` | app | `session`, `files`, `shared-macos`, `transport-macos`, Compose |
| `apps/agent-macos` | app | `session`, `files`, `shared-macos`, `transport-macos`, Compose |
| `apps/agent-desktop` | JVM app | `agent-macos`, `shared-macos`, `transport-macos`, Compose, FFmpeg, JNA, dbus-java |

## packages/protocol

Wire models for both apps: messages, enums, limits, the frame codec and the version rule. No
platform, UI or network code. README: [packages/protocol](../packages/protocol/README.md).

- `commonMain/…/Message.kt`: the sealed `Message` interface and its 24 messages. The JSON `type`
  field names the message.
- `commonMain/…/Enums.kt`: `Capability`, `ErrorCode`, `StreamPause`, `VideoCodec`, `MouseButton`,
  `Modifier`, `FileOutcome`.
- `commonMain/…/Bounds.kt`: explicit limits and `Bounds.violation`, which says why a decoded
  message is invalid. Also `isSafeFileName`.
- `commonMain/…/Wire.kt`: `Wire.encode`, `Wire.decodeBody` and `FrameReader`, which splits a byte
  stream into frames and stops at the first invalid one.
- `commonMain/…/ProtocolVersion.kt`: `ProtocolVersion.CURRENT` (1.0) and `negotiate`.
- `commonMain/…/Identity.kt`: `PeerId`, the hex SHA-256 fingerprint of a long-term public key.
- [fixtures/](../packages/protocol/fixtures): one golden JSON file per message, checked by
  `GoldenFixtureTest`.

Limits worth knowing, all from `Bounds`:

| Limit | Value |
| --- | --- |
| Session frame | 8 MiB |
| JSON part of a frame | 64 KiB |
| File chunk payload | 1 MiB |
| File size | 16 GiB |
| File name | 255 UTF-8 bytes, no leading dot, no `/`, `:` or control characters |
| Device name | 128 characters |
| Displays in a list | 16 |

## packages/session

Session logic shared by both apps. No AppKit, UI framework or network code. README:
[packages/session](../packages/session/README.md).

- `commonMain/…/ClientMachine.kt`: `ClientMachine`, `ClientState`
  (`Idle`, `Connecting`, `AwaitingApproval`, `Active`, `Ended`), `HostTarget` and `StreamView`.
- `commonMain/…/HostMachine.kt`: `HostMachine` and `HostState`
  (`Off`, `Advertising`, `AwaitingApproval`, `Active`, `Ended`).
- `commonMain/…/Common.kt`: `Peer`, `Effect`, `EndReason` and `Timing`.
- `commonMain/…/Transport.kt`: the `Connection` contract and `FakeTransport`, an in-memory pair of
  connections for tests.
- `commonMain/…/LinkPump.kt`: `LinkPump`, which moves session frames over one `Connection`.
- `commonMain/…/TrustStore.kt`: the `TrustStore` contract and `InMemoryTrustStore`.

## packages/files

File transfer for one session, both directions. No UI and no network code: it reads and writes
protocol messages through the `send` function it is given. README:
[packages/files](../packages/files/README.md).

- `commonMain/…/FileTransfers.kt`: `FileTransfers` (`offer`, `accept`, `decline`, `cancel`, `pump`,
  `onMessage`, `connectionLost`), the `Transfer` record with its `Stage`, and the seams
  `FileSource`, `IncomingFile`, `ReceiveFolder` and `Hasher`.
- `macosArm64Main/…/PosixFiles.kt`: `PosixFileSource`, `DirectoryReceiveFolder` and
  `CommonCryptoHasher`.
- `jvmMain/…/JvmFiles.kt`: `PathFileSource`, `PathReceiveFolder` and `JdkHasher`. On Windows the
  folder also refuses names Windows would read as a path, a stream or a device.

Transfer ids are odd on the Client and even on the Agent. Chunks are 256 KiB by default, and the
receiver keeps 64 MiB free on the disk after a file (`SPACE_MARGIN`).

## packages/transport-macos

Local discovery and the authenticated, encrypted transport. README:
[packages/transport-macos](../packages/transport-macos/README.md). Design:
[[ADR-001-local-transport]] and [[security-wrapper]].

- `commonMain/…/TransportApi.kt`: the public API as `expect` declarations: `TransportIdentity`,
  `FileTrustStore`, `HostDiscovery`, `HostEndpoint`, `ClientEndpoint`, plus `DiscoveredHost`,
  `ManualTarget` and `SecuredLink`.
- `commonMain/…/Handshake.kt`: `HandshakeCodec`, the hello encoding and both handshake roles.
- `commonMain/…/EncryptedFrames.kt` and `StreamCipher.kt`: transport framing and the frame cipher.
- `commonMain/…/SecuredSocket.kt`: the handshake and the encrypted connection over a `ByteStream`,
  the socket each platform provides.
- `commonMain/…/TransportConstants.kt`: the Bonjour type, handshake version and default port.
- `macosArm64Main/…/TransportMac.kt`: the `actual` classes for macOS.
- `macosArm64Main/…/TcpMac.kt`, `BonjourMac.kt`: BSD sockets and the `NSNetService` browser.
- `macosArm64Main/…/CryptoMac.kt`, `DeskPairSecurity.kt`: Kotlin side of the security bridge.
- `jvmMain/…/TransportJvm.kt`, `CryptoJvm.kt`, `MdnsJvm.kt`: the `actual` classes for the JVM.
- `nativeInterop/objc/DPTransportSecurity.{h,m}`: the Objective-C bridge to Security.framework.

## apps/shared-macos

Desktop pieces both apps need. It is under `apps/` because it uses AppKit and Compose. README:
[apps/shared-macos](../apps/shared-macos/README.md).

- `commonMain/…/TransfersPanel.kt`: the `TransfersPanel` composable and the `FileActions`
  interface the apps implement.
- `macosArm64Main/…/Desktop.kt`: `pickFiles`, `acceptFileDrops`, `receiveDirectory`,
  `diskTransfers` and `offerPaths`.
- `jvmMain/…/DesktopJvm.kt`: the same functions with AWT.
- `nativeInterop/objc/DPDesktop.{h,m}`: the file picker, window drops and the Downloads folder.

## apps/client-macos

DeskPair Client, a Compose Multiplatform app on Kotlin/Native. README:
[apps/client-macos](../apps/client-macos/README.md).

- `macosArm64Main/…/Main.kt`: `main`, the entry point (`dev.pyrlyn.deskpair.client.main`).
- `macosArm64Main/…/ClientApp.kt`: `startClient`, which wires identity, trust store,
  discovery, transport, video, input and files into one `ClientRuntime`.
- `macosArm64Main/…/Video.kt`: `VideoView`, H.264 frames to Compose images.
- `commonMain/…/ClientController.kt`: `ClientController`, one session at a time.
- `commonMain/…/InputForwarder.kt`: decides which local input goes to the remote Mac.
- `commonMain/…/App.kt`: the screens (host list, approval, session, ended).
- `commonMain/…/Address.kt`: parsing of a typed `host` or `host:port`.
- `commonMain/…/SimulatedHost.kt`: scripted in-process hosts over `FakeTransport`.
- `nativeInterop/objc/DPClientMedia.{h,m}`: `DPVideoDecoder` and `DPKeyboard`.
- [bundle/Info.plist](../apps/client-macos/bundle/Info.plist): bundle id
  `dev.pyrlyn.deskpair.client`.

## apps/agent-macos

DeskPair Agent, a Compose Multiplatform app on Kotlin/Native. README:
[apps/agent-macos](../apps/agent-macos/README.md).

- `macosArm64Main/…/Main.kt`: `main`, the entry point (`dev.pyrlyn.deskpair.agent.main`),
  the accept loop and `MacAgentPlatform`.
- `commonMain/…/AgentController.kt`: `AgentController` and the `AgentPlatform` interface it
  is tested against.
- `commonMain/…/AgentApp.kt`: the window (sharing switch, permissions guide and rows, approval,
  capability checkboxes, transfers) and the `Permissions` interface.
- `commonMain/…/PermissionGuide.kt`: `PermissionGuide`, the UI-free model of the guide in
  [[agent-permissions]].
- `macosArm64Main/…/MacPermissions.kt`: `Permissions` on the Kotlin/Native `platform.*` bindings.
- `nativeInterop/objc/DPAgentMedia.{h,m}`: `DPScreenStreamer`, `DPInput`, `DPMedia`, `DPDisplay`.
- [bundle/Info.plist](../apps/agent-macos/bundle/Info.plist): bundle id
  `dev.pyrlyn.deskpair.agent`.

## apps/agent-desktop

DeskPair Agent for Windows and Linux. README:
[apps/agent-desktop](../apps/agent-desktop/README.md). How capture and input work: [[Agent-desktop]].

- `jvmMain/…/Main.kt`: `main`, the window and the accept loop.
- `jvmMain/…/DesktopPlatform.kt`: what the three systems share, and the choice between them.
- `jvmMain/…/WindowsPlatform.kt`, `X11Platform.kt`, `WaylandPlatform.kt`: displays and input.
- `jvmMain/…/GrabSource.kt`, `PipeWireSource.kt`: the picture, through FFmpeg or GStreamer.
- `jvmMain/…/Portal.kt`: the desktop portal session on Wayland.
- `jvmMain/…/ScreenStreamer.kt`, `H264Encoder.kt`: the capture thread and the encoder.
- `jvmMain/…/RemoteInput.kt`, `KeyCodes.kt`: held keys, modifiers and the key map.

## Other folders

- [buildSrc/](../buildSrc): `objcStaticLibrary`, the Gradle helper that compiles a module's
  Objective-C wrappers into a static library with Xcode's clang.
- [native/zig/](../native/zig/README.md): reserved for first-party Zig packages; empty today.
- [plan/](../plan/README.md): task folders.
