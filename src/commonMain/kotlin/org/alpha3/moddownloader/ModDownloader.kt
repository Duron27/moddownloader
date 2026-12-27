package org.alpha3.moddownloader

import androidx.compose.ui.graphics.Color
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.RoomDatabase

/**
 * The game whose mods are downloaded, as Nexus Mods knows it: [domain] is its part of the site's addresses
 * (nexusmods.com/<domain>/mods/...), [nexusId] its number (the "id" of api.nexusmods.com/v1/games/<domain>.json) and
 * [name] what the screens call it.
 */
data class ModGame(val domain: String, val nexusId: Int, val name: String)

/** The screens' colours: [accent] for titles, icons and borders, [surface] behind cards, dialogs and buttons. */
data class ModDownloaderColors(
    val accent: Color = Color(202, 165, 96),
    val surface: Color = Color(0xFF1F1E23),
)

/**
 * What the downloader needs to know, given once to [ModDownloader.install].
 *
 * @param storageDir The folder for everything it keeps: the mods, the downloads, the lists made in the app and the logs.
 *   Read each time it is used, so it may change between runs.
 * @param preferences Where the API key and the options are kept (see [DownloaderPreferences]).
 * @param database The builder of its database: `modDatabaseBuilder(context)` on Android, `modDatabaseBuilder(path)` on iOS.
 * @param host The browser, notifications and logs of the platform or app: `AndroidModDownloaderHost`, `IosModDownloaderHost`
 *   or your own.
 * @param plugins What a game or a site of mod lists adds.
 * @param cacheDir The downloaded archives.
 * @param modsDir The unpacked mods, as `<category>/<folder>`.
 * @param archives Reads the archives. Android has 7-Zip built in; iOS has no reader of its own, so the app gives one.
 * @param appName What the screens call the app.
 * @param userAgent Sent with every request. Nexus Mods asks for the app's name and version.
 */
class ModDownloaderConfig(
    val game: ModGame,
    val storageDir: () -> String,
    val preferences: DataStore<Preferences>,
    val database: () -> RoomDatabase.Builder<ModDatabase>,
    val host: ModDownloaderHost,
    val plugins: List<ModDownloaderPlugin> = emptyList(),
    val cacheDir: () -> String = { "${storageDir()}/CACHE" },
    val modsDir: () -> String = { "${storageDir()}/Mods" },
    val archives: ArchiveReader? = platformArchives,
    val colors: ModDownloaderColors = ModDownloaderColors(),
    val appName: String = "this app",
    val userAgent: String = "ModDownloader/0.1",
)

/** The downloader's settings in [ModDownloaderConfig.preferences]. */
object DownloaderPreferences {
    val NEXUS_API_KEY = stringPreferencesKey("nexus_api_key")
    /** Null until Nexus accepted a key; then whether the member is premium. */
    val IS_NEXUS_PREMIUM = booleanPreferencesKey("nexus_is_premium")
    val MOD_LISTS_SYNCED_AT = longPreferencesKey("modListsSyncedAt")
    /** Delete an archive once it is unpacked. */
    val DELETE_ARCHIVES = booleanPreferencesKey("deleteArchivesAfterInstall")
}

/** The one mod downloader of the process. [ModDownloaderScreen] is its screen, [ModListManager] runs it without one. */
object ModDownloader {
    private var installed: ModDownloaderConfig? = null

    val config: ModDownloaderConfig
        get() = installed ?: throw IllegalStateException("Call ModDownloader.install(config) first")

    val isInstalled: Boolean get() = installed != null

    /** Call once, before anything else here is used (Application.onCreate, or before the first screen). */
    fun install(config: ModDownloaderConfig) {
        installed = config
    }

    val storageDir: String get() = config.storageDir()
    val cacheDir: String get() = config.cacheDir()
    val modsDir: String get() = config.modsDir()

    val archives: ArchiveReader
        get() = config.archives ?: throw IllegalStateException("No archive reader: give ModDownloaderConfig.archives one")

    /** Where [info], an archive of [mod], is unpacked to. */
    fun modFolder(mod: ModDesc, info: DownloadInfo): String =
        "$modsDir/${if (mod.category.isBlank()) "" else "${mod.category}/"}${info.extractTo?.ifBlank { null } ?: mod.slug}"

    /** The page of a mod of this game on Nexus. */
    fun nexusPage(modId: Any): String = "https://www.nexusmods.com/${config.game.domain}/mods/$modId"
}

internal val game: ModGame get() = ModDownloader.config.game
internal val host: ModDownloaderHost get() = ModDownloader.config.host
internal val plugins: List<ModDownloaderPlugin> get() = ModDownloader.config.plugins
internal val modStorage: String get() = ModDownloader.storageDir
internal val modCache: String get() = ModDownloader.cacheDir
internal val nexusApi: String get() = "https://api.nexusmods.com/v1/games/${game.domain}/mods"

internal fun isNexus(mod: ModDesc) = mod.url.contains("nexusmods.com")
internal fun isMega(mod: ModDesc) = mod.url.contains("mega.nz") || mod.url.contains("https://mega")
