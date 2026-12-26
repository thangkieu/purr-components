# Purr components

Shared Android libraries for the Purr apps. Each folder is one library, and an app includes only the ones it needs.

| Library | What it does |
| --- | --- |
| [covers](covers/README.md) | Homepage cover photos and videos, and the "Your covers" screen |
| [drive](drive/README.md) | Backup, restore and sync through the person's own Google Drive, on Android and the Mac |

## Include a library in an app

`drive` comes ready built instead, because Purrdo still uses Android Gradle plugin 8: follow
[its own steps](drive/README.md#add-it-to-an-app). The steps below are for `covers`.

The app needs Android Gradle plugin 9 or newer, `compileSdk` 37 and Compose.

1. Add this repository as a submodule. It stays at the version you added until you update it.

   ```sh
   git submodule add https://github.com/thangkieu/purr-components.git libs/purr-components
   ```

2. In `settings.gradle.kts`:

   ```kotlin
   include(":covers")
   project(":covers").projectDir = file("libs/purr-components/covers")
   ```

3. In the top `build.gradle.kts`, next to the Android application plugin and with the same version:

   ```kotlin
   id("com.android.library") version "<your Android Gradle plugin version>" apply false
   ```

4. In the app's `build.gradle.kts`: `implementation(project(":covers"))`

5. In GitHub Actions, give `actions/checkout` the option `submodules: true`.

After cloning an app that uses this: `git submodule update --init`.

To update later: `git submodule update --remote libs/purr-components`, then commit.

## Change a library

Change it here first, then update the submodule in each app. `./gradlew testDebugUnitTest` runs the tests.
`drive` builds by itself, with [its own steps](drive/README.md#change-it).

To add a library, make a folder with its own `build.gradle.kts` and `README.md`, include it in `settings.gradle.kts`,
and add it to the table above. Write its dependency versions in its own build file, so any app can include the folder.

Made with ❤️ by [thangkieu](https://me.purrspective.uk) in Singapore
