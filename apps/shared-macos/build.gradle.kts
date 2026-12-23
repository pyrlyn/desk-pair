plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

val compileDesktop = objcStaticLibrary("dpdesktop")
val nativeLibPath = objcLibraryDir().absolutePath

kotlin {
    explicitApi()
    macosArm64 {
        compilations.getByName("main") {
            cinterops {
                val desktop by creating {
                    defFile(project.layout.projectDirectory.file("src/nativeInterop/cinterop/desktop.def"))
                    includeDirs(project.layout.projectDirectory.dir("src/nativeInterop/objc"))
                    packageName("deskpair.desktop.objc")
                    extraOpts("-libraryPath", nativeLibPath)
                    tasks.named(interopProcessingTaskName) { dependsOn(compileDesktop) }
                }
            }
        }
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            api(project(":packages:files"))
            api(project(":packages:session"))
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
        }
    }
}
