# DeskPair: agent instructions

If an `AGENTS.md` or `CLAUDE.md` exists higher in the directory tree, follow it too; on conflict, ask the creator.

## Read first

`README.md`, `PLAN.md`, `AGENT_PROMPT.md`, `plan/README.md` and the README of every package you touch.

## Rules

- One protocol. Change wire models only in `packages/protocol`, bump the version as its README says, and update the golden fixtures in the same PR.
- Shared packages (`packages/*`) have no AppKit, UI framework or network dependency. Platform code lives in the apps or in `packages/transport-macos`.
- macOS on Apple Silicon only (`macosArm64`). Local network only: no server, account, relay or unattended mode.
- Never claim a scenario is verified when it ran only on the fake transport. PRs state the exact head, commands, results and what was not run.
- Tests use synthetic data and temporary directories only.
- Comments explain why, not what. English only in the repository.

## Commands

```bash
./gradlew check
```

## Tasks

Tasks live in `plan/<id>/task.md`; a folder with `done.md` is closed. Approved work not yet in `plan/` is in `roadmap.md`, unapproved ideas in `ideas.md`.
