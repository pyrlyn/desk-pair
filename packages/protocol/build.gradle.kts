import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    explicitApi()
    macosArm64()

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// Golden fixtures live outside the test sources so other implementations can read the same files.
tasks.withType<KotlinNativeTest>().configureEach {
    val fixtures = layout.projectDirectory.dir("fixtures")
    inputs.dir(fixtures)
    environment("DESKPAIR_PROTOCOL_FIXTURES", fixtures.asFile.absolutePath)
    providers.environmentVariable("DESKPAIR_RECORD_FIXTURES").orNull?.let { environment("DESKPAIR_RECORD_FIXTURES", it) }
}
