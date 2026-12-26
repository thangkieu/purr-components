# Purr covers

The homepage cover photos and videos shared by the Purr Android apps: the moving header picture, the full screen
"Your covers", importing photos and videos, the saved settings, and the automatic change.

## Include it in an app

The app needs Android Gradle plugin 9 or newer, `compileSdk` 37 and Compose.

1. Add this repository to the app's as a submodule. It stays at the version you added until you update it.

   ```sh
   git submodule add https://github.com/thangkieu/purr-journal.git libs/purr-journal
   ```

2. In `settings.gradle.kts`:

   ```kotlin
   include(":covers")
   project(":covers").projectDir = file("libs/purr-journal/covers")
   ```

3. In the top `build.gradle.kts`, next to the Android application plugin and with the same version:

   ```kotlin
   id("com.android.library") version "<your Android Gradle plugin version>" apply false
   ```

4. In the app's `build.gradle.kts`: `implementation(project(":covers"))`

5. In GitHub Actions, give `actions/checkout` the option `submodules: true`.

To update later: `git submodule update --remote libs/purr-journal`, then commit.

## Use it

In the app's main view model:

```kotlin
val coverFiles = AppCoverFiles(appContext)
val coverStore = CoverStore(dataStore) // the app's own Preferences DataStore
val covers = CoverController(appContext, viewModelScope, coverStore, coverFiles, onMessage = ::showMessage)
```

Call `covers.onAppShown()` and `covers.onAppHidden()` when the app comes on screen and leaves it.

At the top of the app:

```kotlin
val state by viewModel.coverStore.state.collectAsStateWithLifecycle(CoverState())
val loaded = rememberLoadedCover(state.showing, viewModel.coverFiles, viewAspect)
CoverMessages(viewModel.covers, snackbarHostState) // progress of a video, and Undo
```

- **Header:** `HomeCoverPicture` draws the cover, `Modifier.coverTouch` handles tap and long press, and
  `homeCoverHeight` gives its height. `viewAspect` is its width divided by its height. `loaded.shade` says how strong
  the shade behind white words has to be.
- **Settings:** a screen of its own with `CoversScreen(state, loaded, viewAspect, viewModel.coverFiles, viewModel.covers, onBack)`.
- **Backup:** put `CoverState` and the files from `CoverFiles` in the app's own backup, and bring them back with
  `CoverStore.restore`.

## Make it the app's own

- **Colours and type** come from the app's `MaterialTheme`. For colours from the photo, build the theme from
  `loaded.seed` while `state.style.matchColours` is on.
- **Name:** set `covers_app_name` in the app's `strings.xml`. Any other text in
  [strings.xml](src/main/res/values/strings.xml) can be replaced the same way.
- **Files:** implement `CoverFiles` to keep them somewhere else.

Made with ❤️ by [thangkieu](https://me.purrspective.uk) in Singapore
