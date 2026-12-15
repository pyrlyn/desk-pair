plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Locked versions keep builds reproducible; refresh with
// ./gradlew buildEnvironment dependencies :packages:protocol:dependencies :packages:session:dependencies --write-locks
// and refresh checksums in gradle/verification-metadata.xml with --write-verification-metadata sha256 check.
buildscript {
    configurations.classpath {
        resolutionStrategy.activateDependencyLocking()
    }
}

allprojects {
    dependencyLocking {
        lockAllConfigurations()
    }
}
