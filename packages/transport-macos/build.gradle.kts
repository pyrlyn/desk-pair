import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val objcDir = layout.projectDirectory.dir("src/nativeInterop/objc")
val nativeLibDir = layout.buildDirectory.dir("native-lib")

val compileDeskpairSecurityLib = tasks.register<Exec>("compileDeskpairSecurityLib") {
    val source = objcDir.file("DPTransportSecurity.m").asFile
    val header = objcDir.file("DPTransportSecurity.h").asFile
    val objectFile = nativeLibDir.map { it.file("DPTransportSecurity.o") }.get().asFile
    val staticLib = nativeLibDir.map { it.file("libdptransportsecurity.a") }.get().asFile
    inputs.file(source)
    inputs.file(header)
    outputs.file(staticLib)
    doFirst {
        nativeLibDir.get().asFile.mkdirs()
    }
    commandLine(
        "bash",
        "-ec",
        """
        SDK=$(xcrun --sdk macosx --show-sdk-path)
        clang -c "${source.absolutePath}" -o "${objectFile.absolutePath}" \
          -fobjc-arc -O2 -isysroot "${'$'}SDK" -target arm64-apple-macosx13.0 \
          -I "${header.parentFile.absolutePath}"
        libtool -static -o "${staticLib.absolutePath}" "${objectFile.absolutePath}"
        """.trimIndent(),
    )
}

kotlin {
    explicitApi()
    macosArm64 {
        compilations.getByName("main") {
            cinterops {
                val deskpairSecurity by creating {
                    defFile(project.layout.projectDirectory.file("src/nativeInterop/cinterop/deskpair_security.def"))
                    includeDirs(objcDir)
                    packageName("deskpair.security")
                }
            }
            compileTaskProvider.configure {
                dependsOn(compileDeskpairSecurityLib)
            }
        }
        compilations.getByName("test").compileTaskProvider.configure {
            dependsOn(compileDeskpairSecurityLib)
        }
        binaries.all {
            val libPath = nativeLibDir.get().asFile.absolutePath
            linkerOpts("-L$libPath", "-ldptransportsecurity", "-framework", "Security", "-framework", "Foundation")
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":packages:session"))
            api(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        macosArm64Test.dependencies {
            implementation(kotlin("test"))
            implementation(project(":packages:session"))
        }
    }
}

tasks.withType<KotlinNativeTest>().configureEach {
    dependsOn(compileDeskpairSecurityLib)
    providers.environmentVariable("DESKPAIR_TRANSPORT_LOOPBACK").orNull?.let {
        environment("DESKPAIR_TRANSPORT_LOOPBACK", it)
    }
}