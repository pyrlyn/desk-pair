# DeskPair: agent instructions

If an `AGENTS.md` or `CLAUDE.md` exists higher in the directory tree, follow it too; on conflict, ask the creator.

## Read first

`README.md`, `PLAN.md`, `AGENT_PROMPT.md`, `plan/README.md` and the README of every package you touch.

## Rules

- One protocol. Change wire models only in `packages/protocol`, bump the version as its README says, and update the golden fixtures in the same PR.
- Shared packages (`packages/*`) have no AppKit, UI framework or network dependency. Platform code lives in the apps or in `packages/transport-macos`.
- The Client and the macOS Agent target Apple Silicon only (`macosArm64`). The Agent for Windows (x64) and Linux (x64, arm64) lives in `apps/agent-desktop` on the JVM. Local network only: no server, account, relay or unattended mode.
- Never claim a scenario is verified when it ran only on the fake transport. PRs state the exact head, commands, results and what was not run.
- Tests use synthetic data and temporary directories only.
- Comments explain why, not what. English only in the repository.

## Documentation

Docs and specs are kept in Obsidian format. The repository root is the vault (`.obsidian/`);
notes live in `docs/` and start from `docs/Home.md`.

- Every note starts with YAML frontmatter: `title` and `tags` (the repository name plus the note
  type: `moc`, `overview`, `architecture`, `module`, `guide`, `reference`, `spec`, `research` or
  `adr`).
- Link notes with wiki-links (`[[Note]]`, `[[Note#Heading]]`, `[[Note|text]]`) and embed with
  `![[file]]`. Use Markdown links only for URLs and for source files and folders.
- Every new note is linked from `docs/Home.md` or from a note it links to. No orphan notes and no
  broken wiki-links.
- `README.md`, `AGENTS.md`, `CONTRIBUTING.md`, the changelog and the plan files stay plain GitHub
  Markdown.
- A change that alters behavior a note describes updates that note in the same pull request.

## Commands

```bash
./gradlew check
```

## Tasks

Tasks live in `plan/<id>/task.md`; a folder with `done.md` is closed. Approved work not yet in `plan/` is in `roadmap.md`, unapproved ideas in `ideas.md`.
