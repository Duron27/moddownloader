# moddownloader

A mod downloader and mod list installer for Compose Multiplatform (Android and iOS), for any game on
[Nexus Mods](https://www.nexusmods.com): search and browse, make and share mod lists, and download and unpack a whole list
with progress, pausing, resuming and retries. It works for premium and free Nexus members, and also downloads from MEGA,
GitLab and direct links. It knows no game and no paths; the app gives it both.

## Use

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

// build.gradle.kts, in commonMain's dependencies or an Android app's
implementation("com.github.Duron27.moddownloader:moddownloader:0.1.0")
```

Versions are this repository's tags. Android needs minSdk 26 and compileSdk 37. Then:

```kotlin
// once, e.g. in Application.onCreate
ModDownloader.install(
    ModDownloaderConfig(
        game = ModGame(domain = "skyrimspecialedition", nexusId = 1704, name = "Skyrim Special Edition"),
        storageDir = { "$filesDir/mods" },          // mods, downloads, lists and logs
        preferences = myDataStore,                  // the API key and the options
        database = { modDatabaseBuilder(this) },    // iOS: modDatabaseBuilder("MyApp")
        host = AndroidModDownloaderHost(this),      // iOS: IosModDownloaderHost()
        plugins = listOf(MyGamePlugin),             // what your game adds
        appName = "My App",
        userAgent = "MyApp/1.0",
    )
)

// the screen
ModDownloaderScreen()
```

| Setting | What it is | Default |
|---|---|---|
| `game` | The game on Nexus. `domain` is in its address; `nexusId` is the `id` in `api.nexusmods.com/v1/games/<domain>.json` | required |
| `storageDir` | The folder for everything. A lambda, so it can change at run time | required |
| `preferences` | Your app's `DataStore`. DataStore allows a file to be opened once, so share the one you have | required |
| `database` | The mod database's builder, `modDatabaseBuilder` | required |
| `host` | Browser, background work, links, messages, free space | required |
| `cacheDir`, `modsDir` | The downloaded archives, and the unpacked mods as `<category>/<folder>` | `CACHE` and `Mods` in `storageDir` |
| `archives` | Reads 7z, RAR and ZIP | 7-Zip on Android, none on iOS (see below) |
| `colors` | The screens' accent and surface colours | gold on dark |

Without plugins there are no ready-made lists: people make their own from the Nexus search, import a shared one, or put a
list's JSON file (an array of `ModDesc`) in `storageDir`. The mods are unpacked to `modsDir`, and the game's part ends there.

### Android

Free Nexus members press Slow download on the file's page, which sends an `nxm://` link to your app. Take it in an activity:

```xml
<intent-filter>
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="nxm" />
</intent-filter>
```

```kotlin
NxmDownloads.handle(intent.data.toString())   // in onCreate and onNewIntent
```

A foreground service, its permissions and the R8 rules come with the library. Ask for `POST_NOTIFICATIONS` yourself to
have its progress shown.

### iOS

The `nxm://` link comes back by itself. The system's libarchive reads the archives, but the SDK has no headers for it and
the library does not bind it, so give `archives` an `ArchiveReader`. Alpha3's
[`LibArchive.ios.kt`](https://github.com/Duron27/Alpha3/blob/moddownloader-module/composeApp/src/iosMain/kotlin/org/alpha3/launcher/mods/downloader/LibArchive.ios.kt)
and its [`libarchive.def`](https://github.com/Duron27/Alpha3/blob/moddownloader-module/composeApp/src/nativeInterop/cinterop/libarchive.def)
can be copied as they are; link with `-larchive`.

## Plugins

A `ModDownloaderPlugin` adds what belongs to a game or a site of mod lists. Every member is optional:

```kotlin
object MyGamePlugin : ModDownloaderPlugin() {
    // lists from a site
    override suspend fun listNames() = listOf("starter-pack")
    override suspend fun fetchList(list: String): List<ModDesc> =
        ModListManager.json.decodeFromString(ModHttp.getText("https://example.org/lists/$list.json"))

    // everything is downloaded and unpacked: set the game up
    override suspend fun finishRun(list: String): RunResult? {
        writePluginsTxt(ModDownloader.modsDir)
        return null
    }
}
```

| Member | For |
|---|---|
| `defaultLists`, `listNames`, `fetchList`, `savedLists`, `accepts`, `hides` | Mod lists |
| `resolve` | Download links of a site that is not built in |
| `prepareRun`, `duringRun`, `finishRun` | Work before, during and after a run |
| `unpack`, `afterUnpack`, `deletedOnPurpose` | Unpacking in another way, and what to do with the files |
| `newListOrder`, `newListHint`, `addedModHint` | The load order of lists made in the app |
| `Status`, `ListButtons`, `MyListsEnd` | Parts of the screens |

For real ones, see Alpha3's
[`mods/downloader`](https://github.com/Duron27/Alpha3/tree/moddownloader-module/composeApp/src/commonMain/kotlin/org/alpha3/launcher/mods/downloader):
modding-openmw.com's lists, Wabbajack lists, and OpenMW's config, profiles and load order.

## Without the screen

`ModListManager.startRun()` runs `ModListManager.modList`; `cancelRun()` stops it, and `StatusInfo`, `NexusInfo` and
`ModListManager` hold the progress as Compose state. `NexusBrowse` searches Nexus, and `NexusFiles` fetches a single file.

## License

GPLv3 (see `LICENSE`). An app that ships with this library has to be under a compatible license.

The code comes from [Alpha3](https://github.com/Duron27/Alpha3), where its earlier history is. Not affiliated with Nexus
Mods; follow their [API acceptable use policy](https://help.nexusmods.com/article/114-api-acceptable-use-policy).
