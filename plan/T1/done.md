# T1. Done

Merged in https://github.com/pyrlyn/desk-pair/pull/2 (merge commit 352e6e7).

- Gradle root with Kotlin 2.5.0 for `macosArm64`, pinned JDK and Gradle, dependency lock files and SHA-256 verification metadata.
- `packages/protocol`: wire contract v1.0, bounds, frame codec, 24 golden fixtures.
- `packages/session`: client and host state machines, trust pinning, fake transport.
- Project files: `AGENTS.md`, `plan/`, `roadmap.md`, `ideas.md`, `toolchain.md`.

Checked: `./gradlew check` on a clean clone with checksum verification on, macOS 27.0.1 arm64, Xcode 27.2: 39 tests, 0 failures. SonarCloud quality gate passed. All session tests ran on the fake transport only; nothing ran between two Macs.
