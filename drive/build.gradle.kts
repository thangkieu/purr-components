import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.jvm) apply false
    `maven-publish`
}

// Apps ask for this number. Raise it with every change here, or the change never reaches them.
version = "0.1.0"

allprojects {
    group = "uk.purrspective"
    version = rootProject.version
}

android {
    namespace = "uk.purrspective.drive"
    compileSdk = 35
    // Purr Journal still runs on Android 7.
    defaultConfig { minSdk = 24 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        publishLibraryVariants("release")
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
            api(libs.work.runtime)
            implementation(libs.play.services.auth)
        }
        val desktopMain by getting {
            dependencies {
                // Android has its own.
                api(libs.org.json)
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(libs.junit)
                implementation(project(":testing"))
            }
        }
    }
}

// A plain folder. The Drive workflow puts it on the "maven" branch, where the apps read it.
val folder = providers.gradleProperty("purr.folder").getOrElse(layout.buildDirectory.dir("maven").get().asFile.path)
allprojects {
    plugins.withId("maven-publish") {
        extensions.configure<PublishingExtension> {
            repositories.maven {
                name = "folder"
                url = uri(folder)
            }
        }
    }
}
