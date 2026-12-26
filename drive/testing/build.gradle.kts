import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `maven-publish`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin.compilerOptions.jvmTarget.set(JvmTarget.JVM_17)

dependencies {
    // Android's own only throws in tests on a computer.
    api(libs.org.json)
}

publishing {
    publications.create<MavenPublication>("jvm") {
        artifactId = "drive-testing"
        from(components["java"])
    }
}
