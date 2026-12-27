# Purr components

Shared Android libraries for the Purr apps. Each folder is one library, and an app includes only the ones it needs.

| Library | What it does |
| --- | --- |
| [covers](covers/README.md) | Homepage cover photos and videos, and the "Your covers" screen |
| [drive](drive/README.md) | Backup, restore and sync through the person's own Google Drive, on Android and the Mac |

## Use a library in an app

Every library comes ready built, so an app needs no GitHub account, no key and no copy of this repository. In
`settings.gradle.kts`, inside `dependencyResolutionManagement { repositories { … } }`:

```kotlin
maven {
    url = uri("https://raw.githubusercontent.com/thangkieu/purr-components/maven")
    content { includeGroup("uk.purrspective") }
}
```

Then ask for the libraries the app uses in `app/build.gradle.kts`:

```kotlin
implementation("uk.purrspective:covers:0.1.0")
implementation("uk.purrspective:drive:0.1.0")
```

What each one needs is in its own README: [covers](covers/README.md#add-it-to-an-app), [drive](drive/README.md#add-it-to-an-app).

## Change a library

Change it here and raise `version` in the library's `build.gradle.kts`. When it reaches main and the tests pass, GitHub
puts that version on the `maven` branch and tags it, such as `covers-v0.1.0`. Published versions are never replaced, so
each app moves when it asks for the new number.

`./gradlew testDebugUnitTest` runs the tests. `drive` builds by itself, with [its own steps](drive/README.md#change-it).

To add a library, make a folder with its own `build.gradle.kts` (copy the publishing part from `covers`) and `README.md`,
include it in `settings.gradle.kts`, add it to the publish step in `.github/workflows/test.yml` and to the table above.

Made with ❤️ by [thangkieu](https://me.purrspective.uk) in Singapore
