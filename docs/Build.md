---
title: Build and test
tags:
  - desk-pair
  - guide
---

# Build and test

## Requirements

An Apple Silicon Mac with Xcode and [mise](https://mise.jdx.dev). The versions below are the
pinned ones; [toolchain.md](../toolchain.md) lists every tool and library with its source.

| Tool | Version | Pinned in |
| --- | --- | --- |
| JDK | Temurin 21 | [mise.toml](../mise.toml) |
| Gradle | 9.9.4 | Gradle wrapper, also `mise.toml` |
| Kotlin | 2.5.0 | [gradle/libs.versions.toml](../gradle/libs.versions.toml) |
| Compose Multiplatform | 1.13.0 | `gradle/libs.versions.toml` |
| kotlinx-serialization | 1.13.0 | `gradle/libs.versions.toml` |
| kotlinx-coroutines | 1.11.0 | `gradle/libs.versions.toml` |
| Xcode | 27.2 | `toolchain.md` |

Xcode supplies the macOS SDK, the linker for Kotlin/Native, and the `clang` and `libtool` that
build the Objective-C wrappers.

## Build and test everything

```bash
mise install
./gradlew check
```

`check` builds every module for `macosArm64` and the JVM and runs the tests. The shared package tests need no
privacy permission, second Mac or network.

## One module at a time

```bash
./gradlew :packages:protocol:check
./gradlew :packages:session:check
./gradlew :packages:files:macosArm64Test
./gradlew :packages:transport-macos:check
./gradlew :apps:client-macos:check
./gradlew :apps:agent-macos:macosArm64Test
./gradlew :apps:agent-desktop:check
```

The transport tests in `macosArm64Test` listen on TCP port 9847 and connect to it over
`127.0.0.1`, so that port must be free: quit a running Agent that is sharing first.

## App bundles

```bash
./gradlew :apps:client-macos:assembleApp :apps:agent-macos:assembleApp
```

| Bundle | Output | Signing |
| --- | --- | --- |
| DeskPair Client | `apps/client-macos/build/app/DeskPair Client.app` | unsigned |
| DeskPair Agent | `apps/agent-macos/build/app/DeskPair Agent.app` | ad-hoc (`codesign --sign -`) |

Both wrap the release executable and the module's `bundle/Info.plist`. Neither is notarized.
[[Usage]] explains how to run them.

## Agent for Windows and Linux

The native libraries differ per system, so the build takes a target: `linux-x64`, `linux-arm64`,
`windows-x64` or `macos-arm64`. The default is the machine the build runs on; `macos-arm64` exists
only to run the tests on a Mac.

```bash
./gradlew :apps:agent-desktop:portable -PdeskpairTarget=linux-arm64
```

`portable` puts the app and its libraries in `apps/agent-desktop/build/portable/<target>`. It builds
any target from any machine and needs Java 21 on the other side:

```bash
java -cp '<folder>/*' dev.pyrlyn.deskpair.agent.desktop.MainKt
```

An installer with its own Java runtime can only be made on the system it is for, because `jpackage`
does not cross-build:

```bash
./gradlew :apps:agent-desktop:packageDeb   # on Linux
./gradlew :apps:agent-desktop:packageMsi   # on Windows, needs WiX
```

## Protocol fixtures

A wire change must update the golden fixtures in the same pull request:

```bash
DESKPAIR_RECORD_FIXTURES=1 ./gradlew :packages:protocol:macosArm64Test
```

Review the fixture diff: it is the wire change. The version rules are in the
[protocol README](../packages/protocol/README.md).

## Dependency locking and verification

Builds are reproducible in two ways:

- **Lock files.** Every configuration is locked (`gradle.lockfile` in each module,
  one per target in `apps/agent-desktop/locks`,
  `buildscript-gradle.lockfile` and `settings-gradle.lockfile` at the root).
- **Checksums.** [gradle/verification-metadata.xml](../gradle/verification-metadata.xml) holds the
  SHA-256 of each artifact.

[build.gradle.kts](../build.gradle.kts) records how to refresh them after a dependency change: run
the `dependencies` tasks it lists with `--write-locks`, and refresh the checksums with
`--write-verification-metadata sha256 check`.

For `apps/agent-desktop` run `portable` with both options once for every target.

Dependencies come from Maven Central. Google's Maven repository is allowed for `androidx.*` groups
only, because Compose depends on AndroidX libraries published there
([settings.gradle.kts](../settings.gradle.kts)).

## Gradle settings

[gradle.properties](../gradle.properties) turns on the build cache and the configuration cache,
gives the daemon a 6 GB heap for Compose on Kotlin/Native, and enables the experimental Compose
macOS native target.

## Objective-C wrappers

`objcStaticLibrary` in [buildSrc](../buildSrc/src/main/kotlin/ObjcStaticLibrary.kt) compiles the
`.m` files in a module's `src/nativeInterop/objc` with ARC into `build/native-lib/lib<name>.a`.
The module's cinterop definition then links that archive into the Kotlin library, so the apps link
it without further setup.

## Continuous integration

The repository has no CI workflow. Run `./gradlew check` locally before a pull request.
[AGENTS.md](../AGENTS.md) asks every pull request to state the exact head, the commands run, their
results and what was not run.

## Live acceptance

Tests on the fake transport and on loopback do not prove discovery, permissions or behaviour on a
real network. The live round is described in [[lume-acceptance]].
