plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

// Locked versions keep builds reproducible; refresh with
// ./gradlew buildEnvironment dependencies :packages:protocol:dependencies :packages:session:dependencies :apps:client-macos:dependencies --write-locks
// and refresh checksums in gradle/verification-metadata.xml with --write-verification-metadata sha256 check.
// apps/agent-desktop keeps one lockfile per -PdeskpairTarget: repeat its refresh for each target.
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
