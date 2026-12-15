import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val transportSecurityLibDir =
    project(":packages:transport-macos").layout.buildDirectory.dir("native-lib")

kotlin {
    macosArm64 {
        binaries.all {
            val libPath = transportSecurityLibDir.get().asFile.absolutePath
            linkerOpts("-L$libPath", "-ldptransportsecurity", "-framework", "Security", "-framework", "Foundation")
        }
        binaries.executable {
            baseName = "DeskPairClient"
            entryPoint = "dev.pyrlyn.deskpair.client.main"
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":packages:session"))
            implementation(project(":packages:transport-macos"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

/** Wraps the release executable into `build/app/DeskPair Client.app`. Unsigned; local use only. */
val assembleApp by tasks.registering(Sync::class) {
    val binary = kotlin.macosArm64().binaries.getExecutable(NativeBuildType.RELEASE)
    dependsOn(
        binary.linkTaskProvider,
        project(":packages:transport-macos").tasks.named("compileDeskpairSecurityLib"),
    )
    into(layout.buildDirectory.dir("app/DeskPair Client.app/Contents"))
    from(layout.projectDirectory.file("bundle/Info.plist"))
    from(binary.outputFile) {
        into("MacOS")
        rename { "DeskPairClient" }
    }
}
