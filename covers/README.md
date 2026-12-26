# Purr covers

The homepage cover photos and videos shared by the Purr Android apps: the moving header picture, the full screen
"Your covers", importing photos and videos, the saved settings, and the automatic change.

To include it in an app, follow the steps in the [main README](../README.md#include-a-library-in-an-app).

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
