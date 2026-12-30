import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

/** Compose and FFmpeg name the same system differently. */
enum class Target(val id: String, val compose: String, val ffmpeg: String) {
    LINUX_X64("linux-x64", "linux-x64", "linux-x86_64"),
    LINUX_ARM64("linux-arm64", "linux-arm64", "linux-arm64"),
    WINDOWS_X64("windows-x64", "windows-x64", "windows-x86_64"),

    // Not an Agent anyone runs: it lets the tests encode real video on a developer's Mac.
    MACOS_ARM64("macos-arm64", "macos-arm64", "macosx-arm64"),
}

val hostTarget = run {
    val os = System.getProperty("os.name")
    val arch = if (System.getProperty("os.arch") == "aarch64") "arm64" else "x64"
    when {
        os.startsWith("Windows") -> "windows-$arch"
        os.startsWith("Mac") -> "macos-$arch"
        else -> "linux-$arch"
    }
}
val targetId = providers.gradleProperty("deskpairTarget").getOrElse(hostTarget)
val target = Target.entries.find { it.id == targetId }
    ?: error("No DeskPair Agent for $targetId; known targets: ${Target.entries.joinToString { it.id }}")

// Each target resolves other native libraries, so each has a lock file of its own.
dependencyLocking {
    lockFile = layout.projectDirectory.file("locks/${target.id}.lockfile")
}

kotlin {
    jvm()

    sourceSets {
        jvmMain.dependencies {
            implementation(project(":apps:agent-macos"))
            implementation(project(":apps:shared-macos"))
            implementation(project(":packages:transport-macos"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.ui)
            implementation("${libs.compose.desktop.get().module}-${target.compose}:${libs.versions.compose.get()}")
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.ffmpeg)
            runtimeOnly("${libs.ffmpeg.get()}:${target.ffmpeg}")
            runtimeOnly("org.bytedeco:javacpp:${libs.versions.javacpp.get()}:${target.ffmpeg}")
            implementation(libs.jna)
            implementation(libs.jna.platform)
            implementation(libs.dbus.java.core)
            runtimeOnly(libs.dbus.java.junixsocket)
            runtimeOnly(libs.slf4j.nop)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

compose.desktop {
    application {
        mainClass = "dev.pyrlyn.deskpair.agent.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Deb)
            packageName = "deskpair-agent"
            packageVersion = "1.0.0"
            description = "DeskPair Agent"
            // The runtime image holds only what is listed. Without jdk.crypto.ec there is no P-256.
            modules("java.desktop", "java.logging", "java.management", "jdk.crypto.ec", "jdk.security.auth", "jdk.unsupported")
            windows {
                menu = true
                // Installers replace an older version only when this id stays the same.
                upgradeUuid = "5d0c4a53-6f0a-4c55-9a35-0f1d9f6f7a21"
            }
        }
    }
}

/** Everything a target needs besides a Java runtime, so a Linux machine can run a build made on a Mac. */
val portable by tasks.registering(Sync::class) {
    val jar = tasks.named("jvmJar")
    from(jar, configurations.named("jvmRuntimeClasspath"))
    // AndroidX and JetBrains publish different jars under one file name; the folder tells them apart.
    eachFile { name = "${file.parentFile.name.take(8)}-$name" }
    into(layout.buildDirectory.dir("portable/${target.id}"))
}
