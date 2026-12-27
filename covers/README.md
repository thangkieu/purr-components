# Purr covers

The homepage cover photos and videos shared by the Purr Android apps: the moving header picture, the full screen
"Your covers", importing photos and videos, the saved settings, and the automatic change.

## Add it to an app

In `settings.gradle.kts`, inside `dependencyResolutionManagement { repositories { … } }`:

```kotlin
maven {
    url = uri("https://raw.githubusercontent.com/thangkieu/purr-components/maven")
    content { includeGroup("uk.purrspective") }
}
```

In `app/build.gradle.kts`:

```kotlin
implementation("uk.purrspective:covers:0.1.0")
```

It needs Compose, Kotlin 2.3, Android Gradle plugin 8.9.1, `compileSdk` 36 and Android 7 (`minSdk 24`), or newer. No
GitHub account or key is needed.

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

## Change it

Raise `version` in `build.gradle.kts` with every change. When it reaches main and the tests pass, GitHub puts that version
on the `maven` branch and tags it, such as `covers-v0.1.0`. Published versions are never replaced, so each app moves when
it asks for the new number.

```
./gradlew :covers:testDebugUnitTest
```

Made with ❤️ by [thangkieu](https://me.purrspective.uk) in Singapore
