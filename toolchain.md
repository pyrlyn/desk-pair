# Toolchain

| Program | How to install | Why here | Source |
| --- | --- | --- | --- |
| JDK (Temurin 21) | mise (`mise.toml`) | Runs Gradle and the Kotlin compiler | https://github.com/adoptium/temurin-build |
| Gradle 9.9.4 | Gradle wrapper (also pinned in `mise.toml`) | Build | https://github.com/gradle/gradle |
| Kotlin 2.5.0 | Gradle plugin (`gradle/libs.versions.toml`) | Kotlin Multiplatform and Kotlin/Native for macOS | https://github.com/JetBrains/kotlin |
| Xcode 27.2 | App Store | macOS SDK and linker for Kotlin/Native | https://developer.apple.com/xcode/ |
| Lume 0.11.0 | Install script from the Lume repository (not in the mise registry) | macOS guest VM for live acceptance (`docs/lume-acceptance.md`) | https://github.com/trycua/cua/tree/main/libs/lume |

## Gradle (Maven Central)

| Package | Where | Source | Why here |
| --- | --- | --- | --- |
| org.jetbrains.kotlinx:kotlinx-serialization-json 1.13.0 | local | https://github.com/Kotlin/kotlinx.serialization | JSON control messages in `packages/protocol` |
| org.jetbrains.kotlinx:kotlinx-coroutines-core 1.11.0 | local | https://github.com/Kotlin/kotlinx.coroutines | Channels behind the transport contract and the fake transport |
| org.jetbrains.kotlinx:kotlinx-coroutines-test 1.11.0 | local | https://github.com/Kotlin/kotlinx.coroutines | `runTest` in session tests |
| org.jetbrains.compose (runtime, foundation, material3, ui) 1.13.0 | local | https://github.com/JetBrains/compose-multiplatform | Client UI on Kotlin/Native macOS |
| org.jetbrains.compose Gradle plugin 1.13.0 | local | https://github.com/JetBrains/compose-multiplatform | Compose build support |
| org.jetbrains.kotlin.plugin.compose 2.5.0 | local | https://github.com/JetBrains/kotlin | Compose compiler |
| dev.pyrlyn.macos (appkit, corefoundation, coregraphics) 0.1.0-sdk27.2 | local, from `mavenLocal` until published | https://github.com/natigen/natigen-macos-kotlin | macOS bindings for the Agent's permissions guide |

Compose pulls AndroidX libraries (for example `androidx.collection`) from Google's Maven repository, which is restricted to `androidx.*` groups in `settings.gradle.kts`.
