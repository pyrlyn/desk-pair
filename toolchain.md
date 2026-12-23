# Toolchain

| Program | How to install | Why here | Source |
| --- | --- | --- | --- |
| JDK (Temurin 21) | mise (`mise.toml`) | Runs Gradle and the Kotlin compiler | https://github.com/adoptium/temurin-build |
| Gradle 9.9.4 | Gradle wrapper (also pinned in `mise.toml`) | Build | https://github.com/gradle/gradle |
| Kotlin 2.5.0 | Gradle plugin (`gradle/libs.versions.toml`) | Kotlin Multiplatform and Kotlin/Native for macOS | https://github.com/JetBrains/kotlin |
| Xcode 27.2 | App Store | macOS SDK and linker for Kotlin/Native | https://developer.apple.com/xcode/ |
| Lima 2.2.0 | mise | Ubuntu VM for the Linux Agent check (`docs/Agent-desktop.md`) | https://github.com/lima-vm/lima |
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
| org.jetbrains.compose.desktop:desktop-jvm 1.13.0 | local | https://github.com/JetBrains/compose-multiplatform | Window of the Windows and Linux Agent |
| org.jetbrains.kotlinx:kotlinx-coroutines-swing 1.11.0 | local | https://github.com/Kotlin/kotlinx.coroutines | Main dispatcher of the Windows and Linux Agent |
| org.bytedeco:ffmpeg 8.1.2-1.5.14, org.bytedeco:javacpp 1.5.14 | local | https://github.com/bytedeco/javacpp-presets | Screen capture on Windows and X11, H.264 through OpenH264; the LGPL build, never the `-gpl` one |
| net.java.dev.jna:jna, jna-platform 5.19.1 | local | https://github.com/java-native-access/jna | SendInput, XTest, RandR and GStreamer calls |
| com.github.hypfvieh:dbus-java-core, dbus-java-transport-junixsocket 5.2.2 | local | https://github.com/hypfvieh/dbus-java | Desktop portals on Wayland; the junixsocket transport can receive the PipeWire descriptor |
| org.jmdns:jmdns 3.6.5 | local | https://github.com/jmdns/jmdns | Publishing and finding `_deskpair._tcp` on the JVM |
| org.slf4j:slf4j-nop 2.0.20 | local | https://github.com/qos-ch/slf4j | Silences the logging facade that JmDNS and dbus-java use |

Compose pulls AndroidX libraries (for example `androidx.collection`) from Google's Maven repository, which is restricted to `androidx.*` groups in `settings.gradle.kts`.
