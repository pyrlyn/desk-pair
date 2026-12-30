---
title: DeskPair documentation
tags:
  - desk-pair
  - moc
---

# DeskPair documentation

DeskPair controls a computer from a Mac over the local network: **DeskPair Agent** runs on the
computer being controlled (macOS, Windows or Linux), **DeskPair Client** on the operator's Mac. This page maps every note in the vault.

## Start here

- [[Overview]]: what the project is, what works today and what is still open.
- [[Usage]]: build the two apps, pair them, share the screen, control it, move files.
- [[Build]]: toolchain, Gradle commands, tests, dependency locking.

## How it is built

- [[Architecture]]: components, the layers of one connection, the session flow and the rules the
  code enforces.
- [[Modules]]: one section per Gradle module with its entry points and dependencies.
- [[Agent-desktop]]: the Agent for Windows and Linux: capture, input, limits and what was verified.

## Agent

- [[agent-permissions]]: the step-by-step permissions guide of the Agent: when it shows, what each
  step says and does, and how it learns that a permission is on.

## Transport

- [[ADR-001-local-transport]]: discovery, identity, handshake and trust store decisions.
- [[security-wrapper]]: the C ABI of the Security.framework bridge used by the transport.

## Acceptance

- [[lume-acceptance]]: how to run the live end-to-end round with the Agent in a Lume macOS guest,
  and the recorded results.
- [[0001-lume-vm-acceptance]]: why a Lume VM stands in for the second Mac and what it showed.

## Root files

These stay plain Markdown and are not notes of the vault.

- [README](../README.md): project summary and status.
- [PLAN.md](../PLAN.md): implementation plan and milestones M0 to M5.
- [roadmap.md](../roadmap.md): approved work not yet in `plan/`.
- [ideas.md](../ideas.md): ideas that are not approved.
- [toolchain.md](../toolchain.md): every tool and dependency with its source.
- [plan/](../plan/README.md): tasks; a folder with `done.md` is closed.
- [AGENTS.md](../AGENTS.md): rules for working in the repository.
- [AGENT_PROMPT.md](../AGENT_PROMPT.md): the prompt that goes with the plan.

## Module READMEs

- [packages/protocol](../packages/protocol/README.md)
- [packages/session](../packages/session/README.md)
- [packages/files](../packages/files/README.md)
- [packages/transport-macos](../packages/transport-macos/README.md)
- [apps/shared-macos](../apps/shared-macos/README.md)
- [apps/client-macos](../apps/client-macos/README.md)
- [apps/agent-macos](../apps/agent-macos/README.md)
- [apps/agent-desktop](../apps/agent-desktop/README.md)
- [native/zig](../native/zig/README.md)
