# Toolchain

| Program | How to install | Why here | Source |
| --- | --- | --- | --- |
| JDK (Temurin 21) | mise (`mise.toml`) | Runs Gradle and the Kotlin compiler | https://github.com/adoptium/temurin-build |
| Gradle 9.9.4 | Gradle wrapper (also pinned in `mise.toml`) | Build | https://github.com/gradle/gradle |
| Kotlin 2.5.0 | Gradle plugin (`gradle/libs.versions.toml`) | Kotlin Multiplatform and Kotlin/Native for macOS | https://github.com/JetBrains/kotlin |
| Xcode 27.2 | App Store | macOS SDK and linker for Kotlin/Native | https://developer.apple.com/xcode/ |

## Gradle (Maven Central)

| Package | Where | Source | Why here |
| --- | --- | --- | --- |
| org.jetbrains.kotlinx:kotlinx-serialization-json 1.13.0 | local | https://github.com/Kotlin/kotlinx.serialization | JSON control messages in `packages/protocol` |
| org.jetbrains.kotlinx:kotlinx-coroutines-core 1.11.0 | local | https://github.com/Kotlin/kotlinx.coroutines | Channels behind the transport contract and the fake transport |
| org.jetbrains.kotlinx:kotlinx-coroutines-test 1.11.0 | local | https://github.com/Kotlin/kotlinx.coroutines | `runTest` in session tests |
