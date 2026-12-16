import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val compileClientMedia = objcStaticLibrary("dpclientmedia")
val nativeLibPath = objcLibraryDir().absolutePath

kotlin {
    macosArm64 {
        compilations.getByName("main") {
            cinterops {
                val clientMedia by creating {
                    defFile(project.layout.projectDirectory.file("src/nativeInterop/cinterop/client_media.def"))
                    includeDirs(project.layout.projectDirectory.dir("src/nativeInterop/objc"))
                    packageName("deskpair.client.media")
                    extraOpts("-libraryPath", nativeLibPath)
                    tasks.named(interopProcessingTaskName) { dependsOn(compileClientMedia) }
                }
            }
        }
        binaries.executable {
            baseName = "DeskPairClient"
            entryPoint = "dev.pyrlyn.deskpair.client.main"
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":packages:session"))
            implementation(project(":packages:files"))
            implementation(project(":apps:shared-macos"))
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
    dependsOn(binary.linkTaskProvider)
    into(layout.buildDirectory.dir("app/DeskPair Client.app/Contents"))
    from(layout.projectDirectory.file("bundle/Info.plist"))
    from(binary.outputFile) {
        into("MacOS")
        rename { "DeskPairClient" }
    }
}
