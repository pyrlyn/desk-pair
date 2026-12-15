---
status: in progress
priority: P0
complexity: 4
readiness: 90%
agent: Claude Code / claude-opus-5-5
---

# T1. Shared foundation and protocol contract (M0)

Both apps need one reproducible build and one versioned protocol before they can be built in parallel. Done means: a clean checkout builds and tests the shared packages with the pinned toolchain, without privacy dialogs, a second Mac or live discovery; the protocol contract covers handshake, pairing, view/control capabilities, input, display selection, stream liveness and file transfer; host and client session state machines run end to end over a fake transport in tests.

App shells are out of scope here: they wait for the UI framework decision (see `plan/README.md`).

## Execution plan

1. Project files: `AGENTS.md`, `CLAUDE.md` symlink, `plan/`, `roadmap.md`, `ideas.md`, `toolchain.md`, README build commands.
2. Gradle root: wrapper, version catalog, `mise.toml` for the JDK, `macosArm64` target only.
3. `packages/protocol`: version and capability negotiation, messages, error codes, explicit bounds, frame codec, golden JSON fixtures.
4. `packages/session`: client and host state machines, trust-on-pairing identity rule, input epoch and release-all-input rule, fake transport.
5. Verify: `./gradlew check` from a clean checkout; tests cover golden fixtures, bounds, incompatible versions, denial, identity change, view-only refusing input, control revocation releasing input, and stale-session input being ignored.

Check: `./gradlew check` passes on a clean checkout of the PR head.
