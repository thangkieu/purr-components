# Purr Drive

Backup, restore and sync through the person's own Google Drive, for all the Purr apps on Android (and Purrdo on the Mac).
It started as Purrdo's own code. There is no Purr server: everything goes straight from the device to Google.

| The library does | Each app brings |
|---|---|
| Google sign-in, uploads, retries, what to say when something goes wrong | Its own client in Google Cloud |
| Five backups per device, a weekly one, restore from any device | What goes into a backup, and reading it back |
| Locking files with a passphrase (optional) | The screen that asks for the passphrase |
| Sync: one file per device, read again only when it changed | Its own text and its own merge. `SyncText` and `Merge` help when the later change of an item should win |
| Sync and the weekly backup while the app is closed | A small worker class |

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
implementation("uk.purrspective:drive:0.1.0")
```

It needs Android 7 (`minSdk 24`) or newer and the `INTERNET` permission. No GitHub account or key is needed.

Then make one `PurrDrive` for the whole app:

```kotlin
val app = DriveApp(name = "Purrlight", id = "purrlight")          // folder "Purrlight backups"
val store = FileDriveStore(File(context.noBackupFilesDir, "drive.json"))
val access = AndroidDriveAccess(context, app, store)
val drive = PurrDrive(
    app, access, store,
    memory = File(context.noBackupFilesDir, "drive-sync.json"),
    temp = context.cacheDir,
    deviceName = { Build.MODEL },
    backups = MyBackup(),                                          // BackupSource
    sync = MySync(),                                               // SyncSource; leave out to only back up
    schedule = WorkSchedule(context, MySyncWorker::class.java),    // leave out to only back up
    passphrase = KeystorePassphrase(context),                      // leave out to never lock
)
```

- **Connect, back up, restore:** call `authorize()` first. `Token` goes to `connect`, `backUp`, `list` and `fetch`. For
  `NeedsYou`, open its `intentSender` and give the answer to `access.afterConsent`.
- **When the app opens:** `weeklyIfDue()` and `keepSyncing()`, and with sync also `syncNow()`.
- **After every change to the data, with sync:** `changed()`.
- **To restore:** keep what is there with `SafetyCopies`, so "Go back" works, and put the backup in place inside
  `betweenSyncs { … }`.
- **Weekly backup while the app is closed:** `weeklyWhileClosed = true`. It needs `schedule`, also without sync.

[PurrDriveTest.kt](src/desktopTest/kotlin/uk/purrspective/drive/PurrDriveTest.kt) has a whole small app of notes with
backup, sync and a passphrase. Purrdo's `PurrdoDrive.kt` is a real one.

## Test it without Google

```kotlin
testImplementation("uk.purrspective:drive-testing:0.1.0")
```

Give `PurrDrive` `open = FakeDrive::open` and a `clock`, and several pretend phones can share one pretend Drive.

## Google Cloud, once for each app

1. Turn on the Google Drive API and set the consent screen to **In production**. While it is in Testing, Google ends the
   permission after seven days.
2. Add an Android client for the app's package name, one for every signing key's SHA-1.

## Keep old backups working

Backups are found by the folder, the file names and the labels, so give `DriveApp` what the app already uses:

| App | Set | Watch out for |
|---|---|---|
| Purrdo | done | |
| Purr Pet | `syncKind = "purrpet-sync"`, `isBackup = ZipBackup::isBackup`, `earlierDevice` with the device name it saved | Put `kind` = `backup` in the `labels` of `BackupNote`. Its first sync reads every file again |
| Purrlight | nothing special, names and labels are the same | Its locked files arrive as they are; keep `BackupFormat.read` for them |
| Purr Journal | `folder = "PurrBook Backups"`, `isBackup` for `purrbook-…` names, and its own names for `KeystorePassphrase` | See below |
| Purr Look | its own `id` and folder | Old backups are in Drive's hidden folder. Add `drive.appdata` to the `scopes` of `AndroidDriveAccess` and keep the old code for reading them |

Purr Journal's locked files open here, versions 1 and 2, and it can open the ones made here.

## What it can't do yet

- **Photos and videos in sync.** Sync carries text only; photos go into backups.
- **Sending only new photos.** Every backup is one whole file. Purr Journal uploads each photo once and can hold 1 GB,
  so it should keep its own backup until this is here.
- **Carrying on with an upload that was cut off**, or waiting for Wi-Fi. A backup can be any size, but starts over.

## Change it

Raise `version` in `build.gradle.kts` with every change. When it reaches main and the tests pass, GitHub puts that version
on the `maven` branch and tags it, such as `drive-v0.1.0`. Published versions are never replaced, so each app moves when
it asks for the new number.

```
cd drive
./gradlew desktopTest
```

Made with ❤️ by [thangkieu](https://me.purrspective.uk) in Singapore
