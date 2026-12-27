// The shared covers library for the Purr Android apps. See README.md for how an app includes it.
//
// An app that uses newer versions of the dependencies gets those.
plugins {
  id("com.android.library")
  id("org.jetbrains.kotlin.plugin.compose")
  `maven-publish`
}

// Apps ask for this number. Raise it with every change here, or the change never reaches them.
version = "0.1.2"
group = "uk.purrspective"

android {
  namespace = "uk.purrspective.covers"
  compileSdk { version = release(37) { minorApiLevel = 0 } }
  resourcePrefix = "covers_"

  defaultConfig {
    minSdk = 24
    // What core-ktx needs. Without this, every app would have to move to 37 as well.
    aarMetadata { minCompileSdk = 36 }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures { compose = true }
  publishing { singleVariant("release") { withSourcesJar() } }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      // Lets the screen tests look at real pixels.
      all { it.systemProperty("robolectric.pixelCopyRenderMode", "hardware") }
    }
  }
}

dependencies {
  api(platform("androidx.compose:compose-bom:2026.06.01"))
  api("androidx.compose.material3:material3")
  api("androidx.compose.ui:ui")
  // Older versions can miss a change saved while a screen opens, and then show the wrong cover.
  api("androidx.datastore:datastore-preferences:1.3.0")
  implementation("androidx.activity:activity-compose:1.10.1")
  // Only the core set: the extended one adds several MB to apps. Copy a missing icon to CoverIcons.kt.
  implementation("androidx.compose.material:material-icons-core")
  implementation("androidx.core:core-ktx:1.18.0")
  implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
  implementation("androidx.media3:media3-effect:1.8.0")
  implementation("androidx.media3:media3-transformer:1.8.0")
  implementation("io.coil-kt:coil-compose:2.7.0")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

  testImplementation("androidx.compose.ui:ui-test-junit4")
  testImplementation("androidx.test.ext:junit:1.3.0")
  testImplementation("junit:junit:4.13.2")
  testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
  testImplementation("org.robolectric:robolectric:4.16.1")
  debugImplementation("androidx.compose.ui:ui-test-manifest")
}

publishing {
  publications {
    register<MavenPublication>("release") {
      artifactId = "covers"
      afterEvaluate { from(components["release"]) }
    }
  }
  // A plain folder. The Test workflow puts it on the "maven" branch, where the apps read it.
  repositories.maven {
    name = "folder"
    url = uri(providers.gradleProperty("purr.folder").getOrElse(layout.buildDirectory.dir("maven").get().asFile.path))
  }
}
