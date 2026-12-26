---
title: "ADR 0001: Live acceptance in a Lume macOS VM"
tags:
  - desk-pair
  - adr
---

# ADR 0001: Live acceptance in a Lume macOS VM

Status: accepted (T4)

## Context

DeskPair needs live proof on two Macs: one runs the Agent, the other runs the Client. Only one Apple Silicon Mac was available for T4, so the second machine had to be a virtual machine on that Mac. The fake transport cannot stand in for it: the repository rules forbid calling a scenario verified when it ran only on the fake transport.

## Decision

The Agent runs in a macOS guest managed by [Lume](https://github.com/trycua/cua/tree/main/libs/lume), and the Client runs on the host. The guest is the Apple Virtualization framework VM `deskpair-agent`. It gets its build through a read-only shared folder, and the guest copies it into `~/Applications`. Before each acceptance round, a stopped clone, `deskpair-agent-base`, is kept as the snapshot to return to.

Lume was chosen over Lima, the default for VMs in this workspace, because the creator asked for it for this task. Lima runs Linux guests and cannot run a macOS desktop session with Screen Recording and Accessibility.

## What the VM taught us

- **NAT network.** The guest is on Lume's NAT network, `192.168.64.0/24`, and the host can reach it. Bonjour from the guest reaches the host, so discovery works without a direct address. Direct TCP to the guest address works as well.
- **Local Network privacy.** macOS asks once per app, on both sides, before Bonjour or LAN traffic is allowed. Until the Agent's prompt is answered in the guest, its service does not appear on the host. Until the Client's prompt is answered on the host, the first connection drops.
- **Ad-hoc signing resets TCC.** Every rebuild changes the bundle's code hash. An existing Screen Recording or Accessibility entry keeps the old code requirement, so turning that entry off and on does not grant the new build. The fix is `tccutil reset ScreenCapture dev.pyrlyn.deskpair.agent`, then the same for `Accessibility`, `ListenEvent` and `PostEvent`. Run these in the guest after the new build has been launched once, then grant again in System Settings. Each grant needs the guest user's password, which only a person types.
- **macOS 27 protection override.** Accessibility for a third-party app is granted through "System & App Protection Override". The user has to acknowledge each listed capability before Allow is enabled. The creator approved this for the test VM only.
- **Guest DNS.** The guest's DNS through Lume's NAT did not resolve names. This does not affect DeskPair, which stays on the local network, but it blocks App Store and online updates in the guest.
- **Disk.** A macOS guest and its clone take about 53 GB. No fresh clone was made before the final round because the host was low on space; the stopped clone from the first round was the snapshot.

## Consequences

- Live acceptance needs a person at the guest for every permission grant. DeskPair never bypasses TCC, and no grant is scripted.
- In T4, scroll-wheel input sent through the Lume window did not scroll Compose content in the guest; it is not known whether Lume or Compose drops it. Tab focus moves through the content instead.
- The VM proves one host and one guest on a virtual NAT, not two physical Macs on a real LAN. The two-Mac round stays on the roadmap.
