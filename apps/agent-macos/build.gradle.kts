import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val compileAgentMedia = objcStaticLibrary("dpagentmedia")
val nativeLibPath = objcLibraryDir().absolutePath

kotlin {
    macosArm64 {
        compilations.getByName("main") {
            cinterops {
                val agentMedia by creating {
                    defFile(project.layout.projectDirectory.file("src/nativeInterop/cinterop/agent_media.def"))
                    includeDirs(project.layout.projectDirectory.dir("src/nativeInterop/objc"))
                    packageName("deskpair.agent.media")
                    extraOpts("-libraryPath", nativeLibPath)
                    tasks.named(interopProcessingTaskName) { dependsOn(compileAgentMedia) }
                }
            }
        }
        binaries.executable {
            baseName = "DeskPairAgent"
            entryPoint = "dev.pyrlyn.deskpair.agent.main"
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":packages:session"))
            implementation(project(":packages:files"))
            implementation(project(":apps:shared-macos"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
        }
        macosArm64Main.dependencies {
            implementation(project(":packages:transport-macos"))
            // The permissions guide reaches macOS through Natigen macOS; see MacPermissions.kt.
            implementation(libs.natigen.macos.appkit)
            implementation(libs.natigen.macos.corefoundation)
            implementation(libs.natigen.macos.coregraphics)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

/**
 * Wraps the release executable into `build/app/DeskPair Agent.app`. Ad-hoc signed only, so
 * macOS can remember the Screen Recording and Accessibility grants for this exact build.
 */
val assembleApp by tasks.registering(Exec::class) {
    val binary = kotlin.macosArm64().binaries.getExecutable(NativeBuildType.RELEASE)
    dependsOn(binary.linkTaskProvider)
    val app = layout.buildDirectory.dir("app/DeskPair Agent.app").get().asFile
    val plist = layout.projectDirectory.file("bundle/Info.plist").asFile
    val exe = binary.outputFile
    inputs.files(plist, exe)
    outputs.dir(app)
    commandLine(
        "bash", "-ec",
        """
        rm -rf '$app'
        mkdir -p '$app/Contents/MacOS'
        cp '$plist' '$app/Contents/Info.plist'
        cp '$exe' '$app/Contents/MacOS/DeskPairAgent'
        codesign --force --sign - '$app'
        """.trimIndent(),
    )
}
