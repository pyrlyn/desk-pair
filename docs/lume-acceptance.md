---
title: Live acceptance with a Lume VM
tags:
  - desk-pair
  - guide
---

# Live acceptance with a Lume VM

How to prove a DeskPair build end to end on one Apple Silicon Mac: the Agent runs in a macOS guest and the Client on the host. The reasoning and the pitfalls are in [[0001-lume-vm-acceptance|ADR 0001]].

## Setup

1. Install [Lume](https://github.com/trycua/cua/tree/main/libs/lume) with its install script; it is not in the mise registry. Create a macOS guest named `deskpair-agent` and finish its setup assistant.
2. Keep a stopped clone as the snapshot for this round: `lume clone deskpair-agent deskpair-agent-base` (it needs about 25 GB).
3. Build both apps on the host:

   ```bash
   ./gradlew :apps:client-macos:assembleApp :apps:agent-macos:assembleApp
   ```

4. Copy `apps/agent-macos/build/app/DeskPair Agent.app` into a host folder, then start the guest with that folder shared read-only:

   ```bash
   lume run deskpair-agent --shared-dir <folder>:ro
   ```

5. In the guest, copy the app from `/Volumes/My Shared Files/<folder>` to `~/Applications` with `ditto` and open it.
6. In the guest, grant Screen Recording and Accessibility when the Agent asks. On macOS 27, Accessibility goes through "System & App Protection Override". The guest user types the password; nothing scripts a grant. If an older build was granted before, run `tccutil reset` first (see the ADR).
7. Turn sharing on in the guest and answer the Local Network prompt. On the host, open the Client and answer its Local Network prompt.

## Steps

| # | Step | Pass when |
| --- | --- | --- |
| 1 | Discovery | The Client lists the guest as "Found on the local network". `dns-sd -B _deskpair._tcp local.` on the host shows it. |
| 2 | Direct TCP | Typing the guest address, for example `192.168.64.18`, reaches the approval screen. |
| 3 | Pairing | Both apps show the same two identity codes; Allow opens a session with nothing shared. |
| 4 | Decline | Decline in the guest; the Client shows "The host declined the request." |
| 5 | Picture | With "see this screen" ticked, the Client shows the guest's screen live and its log has `first video frame, keyframe=1`. |
| 6 | Mouse | With control ticked, the guest pointer follows the host pointer over the picture, and clicks land. |
| 7 | Keyboard | Typed keys, Shift and Command shortcuts reach the focused guest app. |
| 8 | Edge return | Moving off the picture's edge frees the host pointer; clicks and keys outside the picture stay on the host. |
| 9 | Files to the guest | Accepting in the guest moves each file; its name, size and SHA-256 match. |
| 10 | Files to the host | Same, from the guest's Send files. |
| 11 | Revoke | Unticking control turns the Client into "View only" at once. |
| 12 | Link loss | Quitting the Client makes the guest say the connection was lost and input was released. |

## Notes for automated drivers

- A driver that types text as Unicode strings with key code 0 shows up in the guest as repeated "a". DeskPair sends physical key codes by design, so drive the keyboard with real key presses.
- To reach the lower part of the Agent window in the guest, use Tab focus. Scroll-wheel input through the Lume window did not scroll it in T4.

## T4 results

Head and commands are in the T4 pull request. Host: macOS 27 on Apple Silicon. Guest: macOS 27 in Lume 0.11.0, display 1280×720.

| # | Result |
| --- | --- |
| 1 | Passed: Bonjour discovery, after the guest's Local Network prompt. |
| 2 | Passed. |
| 3 | Passed: Client `e0a3-dfc0-7f89-8bec`, Agent `38f1-4999-1788-abdc`. A reconnect over Bonjour said "Paired before". The same Agent reached by address showed "First connection", because pairings are pinned per target key. |
| 4 | Passed. |
| 5 | Passed, after fixing the live status to wait for the first keyframe. |
| 6 | Passed: the guest pointer matched the host pointer's position in the picture, and a click opened Notes in the guest. |
| 7 | Passed with real key presses: "DeskPair 42!", Return, Cmd+A then Backspace. |
| 8 | Passed. |
| 9 | Passed: `small.txt` (20 B), `Файл тест ✓.txt` (18 B), `large-100MB.bin` (100 MiB). |
| 10 | Passed: the same three files sent back to the host had identical SHA-256. |
| 11 | Passed. |
| 12 | Passed. |

Not run: an incompatible protocol version against a live Agent, a link break in the middle of a transfer, and two physical Macs on a real LAN.
