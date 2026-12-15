import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    explicitApi()
    macosArm64 {
        binaries.all {
            linkerOpts("-framework", "Security")
            linkerOpts("-framework", "Foundation")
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
        }
    }
}

tasks.withType<KotlinNativeTest>().configureEach {
    providers.environmentVariable("DESKPAIR_TRANSPORT_LOOPBACK").orNull?.let {
        environment("DESKPAIR_TRANSPORT_LOOPBACK", it)
    }
}