import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val objcDir = layout.projectDirectory.dir("src/nativeInterop/objc")
val compileDeskpairSecurityLib = objcStaticLibrary("dptransportsecurity")
val nativeLibPath = objcLibraryDir().absolutePath

kotlin {
    explicitApi()
    macosArm64 {
        compilations.getByName("main") {
            cinterops {
                val deskpairSecurity by creating {
                    defFile(project.layout.projectDirectory.file("src/nativeInterop/cinterop/deskpair_security.def"))
                    includeDirs(objcDir)
                    packageName("deskpair.security")
                    // The archive goes into the klib, so apps link it without knowing about it.
                    extraOpts("-libraryPath", nativeLibPath)
                    tasks.named(interopProcessingTaskName) { dependsOn(compileDeskpairSecurityLib) }
                }
            }
        }
    }

    jvm()

    sourceSets {
        commonMain.dependencies {
            api(project(":packages:session"))
            api(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmMain.dependencies {
            implementation(libs.jmdns)
        }
        macosArm64Test.dependencies {
            implementation(kotlin("test"))
            implementation(project(":packages:session"))
        }
    }
}

tasks.withType<KotlinNativeTest>().configureEach {
    providers.environmentVariable("DESKPAIR_TRANSPORT_LOOPBACK").orNull?.let {
        environment("DESKPAIR_TRANSPORT_LOOPBACK", it)
    }
}