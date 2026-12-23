---
title: Agent for Windows and Linux
tags:
  - desk-pair
  - module
---

# Agent for Windows and Linux

`apps/agent-desktop` is DeskPair Agent for computers that are not Macs. It runs on the JVM because
Compose has no Kotlin/Native target for Windows or Linux. The session rules, the window, file
transfer and the wire protocol are the ones of the macOS Agent ([[Architecture]]), so the Client
does not know or care which system it talks to. How to build it: [[Build#Agent for Windows and Linux]].

## Which system does what

| | Windows | Linux, X11 | Linux, Wayland |
| --- | --- | --- | --- |
| Picture | FFmpeg `gdigrab` | FFmpeg `x11grab` | ScreenCast portal, PipeWire, GStreamer |
| Input | `SendInput` | XTest | RemoteDesktop portal |
| Displays offered | every monitor | every monitor | one, chosen in the desktop's dialog |
| Asks the local user | no | no | each time viewing starts |

The Agent picks Wayland when `XDG_SESSION_TYPE` is `wayland` or `WAYLAND_DISPLAY` is set, even if
`DISPLAY` is set too: X11 capture inside a Wayland session sees only X11 windows.

DeskPair's own approval comes first on every system. The Wayland dialog is a second one that belongs
to the desktop. The Agent does not store its permission, so there is no unattended access.

## From screen to Client

One capture thread reads pictures, skips those that did not change, scales them to at most 1920
pixels on the longer side and encodes H.264 with OpenH264 at up to 30 frames per second. A still
screen is sent again every two seconds, because the controller drops frames on a slow link and
nothing else would replace them. A display that changes size restarts the capture; a capture that
fails is retried twice a second while the Client shows the stream as paused.

## Keys

Keys arrive as macOS virtual key codes and are pressed by position, so the layout of the controlled
computer decides the character. Modifiers go to the key in the same role: Control to Control, Option
to Alt, Command to the Windows or Super key. Copy is therefore Control-C on the remote computer.

## Limits

- Windows does not let a normal program control windows that run as administrator, the
  User Account Control screen or the lock screen. The Agent does not ask for elevation to get around it.
- A Wayland desktop whose portal has no RemoteDesktop interface can be viewed but not controlled. The
  same holds when the person leaves "Allow Remote Interaction" off in the desktop's dialog; the Agent
  then says that only the picture is shared.
- While the desktop's dialog waits for an answer, the Agent already says "Sharing display 1". Nothing
  is sent before the person chooses Share.
- The installers do not declare the system libraries that
  [the Agent needs](../apps/agent-desktop/README.md).
- The screen must use 32-bit pixels on Windows and X11.
- The mDNS record is not refreshed when the network changes while sharing is on. Turn sharing off
  and on, or type the address in the Client.
- There is no Windows on Arm build: the FFmpeg package has no library for it.

## What was verified

Live, on 2026-12-23: the Agent in an Ubuntu 24.04 arm64 virtual machine (Lima), controlled by the real
Client on a Mac through a forwarded TCP port.

| | X11 (Xvfb, openbox) | Wayland (GNOME 46, headless) |
| --- | --- | --- |
| Pairing, approval, "Paired before" | yes | yes |
| Picture, click, drag, typing, scroll | yes | yes |
| Right click, Shift, Control-C | yes | not run |
| File in each direction, SHA-256 equal | yes | not run |
| Taking back control | yes | not run |
| Taking back viewing | yes | yes, the desktop's sharing indicator goes away |
| Dialog cancelled, or interaction left off | does not apply | yes, the Agent says why |

Not run:

- **Anything on Windows.** The code compiles, its unit tests that need no Windows pass on a Mac and the
  portable folder builds. Nobody has started it.
- Linux on x64, KDE and other desktops, a physical screen, hardware-accelerated graphics.
- The `.deb` and `.msi` installers.
- Finding the Agent by mDNS from the Mac. The record was visible inside the virtual machine, whose
  network does not reach the Mac's, so the address was typed.

One open observation: a session was lost once, about 20 seconds after viewing started, and both sides
reported a lost connection. In a later session the Client was silent for 6.9 seconds while the Mac was
also running a full build; 8 seconds end a session. Four other measurements showed no gap above 2.2
seconds. The cause is not known.
