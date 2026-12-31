---
title: Remaining work
tags:
  - desk-pair
  - reference
---

# Remaining work

As of 2026-12-31 the macOS Agent and Client work end to end: pairing, live picture, mouse, keyboard
and files both ways passed with the Agent in a macOS virtual machine ([[lume-acceptance]]). There is
no release. What is left is a stronger transport, the acceptance round on two physical Macs, checks
on pull requests and the Agent for Windows and Linux. [PLAN.md](../PLAN.md) and
[roadmap.md](../roadmap.md) stay the record of approved scope.

## P1: before anyone else uses it

- [ ] **Authenticated encryption and Keychain keys.** Replace the keystream with AES-GCM and move the
  long-term keys to the Keychain. Done when a changed frame ends the session in a test and no private
  key is stored in a plain file. Source: [roadmap.md](../roadmap.md),
  [[Architecture#Transport security]].
- [ ] **Acceptance on two physical Macs (M5).** Run the full workflow twice on an isolated network with
  the roles swapped, including denial, an incompatible version, link loss during a transfer and the
  permission guide with real grants. Blocked until a second authorized Mac is available.
  Source: [PLAN.md](../PLAN.md), [[lume-acceptance]],
  [#6](https://github.com/pyrlyn/desk-pair/pull/6).
- [ ] **Run the checks on pull requests.** No workflow builds or tests the Kotlin code. Done when a pull
  request runs `./gradlew check` on Apple Silicon. Source: [workflows](../.github/workflows/),
  [#9](https://github.com/pyrlyn/desk-pair/pull/9).

## P2: planned scope

- [ ] **Agent for Windows and Linux.** Written, and tested live on Linux arm64 only. Left: start it on
  Windows, find why one session was lost about 20 seconds after viewing started, repeat the package
  builds after the merge with `main`. Source: [#9](https://github.com/pyrlyn/desk-pair/pull/9).
- [ ] **File transfer limits.** Cap unanswered offers, prune finished entries, and decide whether
  revoking files stops a transfer that is already running. Source: [[2026-12-27-review-notes]].
- [ ] **Streaming baseline.** Record time to first frame, frame rate, latency, CPU and memory as
  milestone M2 asks, then remove the repeated copying in the frame reader and compare.
  Source: [PLAN.md](../PLAN.md), [[2026-12-27-review-notes]].

## P3: polish

- [ ] **Signed and notarized apps.** A Developer ID build would also keep its macOS permissions across
  updates. Needs an Apple developer account. Source: [[Overview#What is still open]],
  [#6](https://github.com/pyrlyn/desk-pair/pull/6).
- [ ] **Close finished cards.** T1 to T5 are merged but their cards say "in progress", and T2, T4 and
  T5 have no `done.md`. The roadmap still lists the loopback handshake test, which exists, and the
  transport README names AES-GCM, which is not in use yet. Source: [plan/](../plan/README.md),
  [transport tests](../packages/transport-macos/src/macosArm64Test/).

## In progress

- [#9](https://github.com/pyrlyn/desk-pair/pull/9), draft: the Agent for Windows and Linux.
- [#10](https://github.com/pyrlyn/desk-pair/pull/10): an unfinished SonarQube workflow; it needs a
  decision to finish or close it.
