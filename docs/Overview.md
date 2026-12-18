---
title: Overview
tags:
  - desk-pair
  - overview
---

# Overview

DeskPair lets a person at one Mac see and use another Mac on the same local network. It is two
macOS apps that live in this repository and share one versioned protocol:

- **DeskPair Agent** runs on the Mac being controlled. It is visible and opt-in: its user turns
  sharing on, approves each connecting Mac, and ticks what that Mac may do.
- **DeskPair Client** runs on the operator's Mac. It finds Agents, shows the remote screen,
  forwards mouse and keyboard input, and exchanges files.

It is for people who own or are allowed to use both Macs and sit on the same network. There is no
server, account, relay or unattended mode, and no Internet connection is needed at run time.

## Scope

- macOS on Apple Silicon only (`macosArm64`). Both bundles declare macOS 27.0 as the minimum
  system version, the version they were verified on.
- Local network only. Discovery is Bonjour (`_deskpair._tcp`); a typed address works when Bonjour
  is blocked.
- One controlling Client per Agent at a time. A second connection is told the host is busy.
- One display per session: the Client shows the first display the Agent reports.

## What works today

| Area | State |
| --- | --- |
| Wire protocol 1.0 | Implemented in `packages/protocol`, with golden fixtures for every message. |
| Session state machines | Client and host machines in `packages/session`, tested on a fake transport. |
| Discovery and pairing | Bonjour publish and browse, typed address, signed handshake, pinned pairings. |
| Screen | ScreenCaptureKit capture, H.264 encode on the Agent, VideoToolbox decode on the Client. |
| Mouse and keyboard | Forwarded while control is granted and the pointer is over the picture. |
| Files | Both directions, each incoming file accepted by hand, verified with SHA-256. |
| Live proof | The whole flow passed with the Agent in a Lume macOS guest; see [[lume-acceptance]]. |

## What is still open

From [roadmap.md](../roadmap.md) and the limitation lists of the module READMEs:

- The transport cipher is a SHA-256 keystream without message authentication. A stronger cipher
  (AES-GCM) and Keychain-backed long-term keys are on the roadmap. Until then, treat the link as
  suitable for a network you control. See [[Architecture#Transport security]].
- An acceptance round with two physical Macs on an isolated LAN has not been run. The Lume round
  did not cover an incompatible protocol version against a live Agent or a link break in the
  middle of a transfer.
- The apps are not notarized. The Agent bundle is ad-hoc signed and the Client bundle is unsigned;
  both are meant for local runs.
- `native/zig/` is reserved for first-party Zig packages. None exists yet.

## Related projects

DeskPair does not depend on any other pyrlyn repository. Its dependencies are Kotlin, the kotlinx
serialization and coroutines libraries, Compose Multiplatform and Apple frameworks; the full list
is in [toolchain.md](../toolchain.md).

## Where to go next

- [[Usage]] to run it.
- [[Architecture]] to understand it.
- [[Build]] to build and test it.
