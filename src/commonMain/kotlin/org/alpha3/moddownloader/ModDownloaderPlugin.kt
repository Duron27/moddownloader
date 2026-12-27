package org.alpha3.moddownloader

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable

/**
 * What a game, or a site of mod lists, adds to the downloader. Every member does nothing by default; override what is
 * needed. Plugins are asked in the order of [ModDownloaderConfig.plugins].
 *
 * A run goes: [prepareRun], then for each mod [resolve], its download, [unpack] and [afterUnpack], and at the end
 * [finishRun]. [duringRun] runs alongside from the start and is waited for before [finishRun].
 */
open class ModDownloaderPlugin {
    // ---- mod lists

    /** Lists to show before [listNames] has answered, or when it fails. The first of all plugins' is picked at the start. */
    open val defaultLists: List<String> get() = emptyList()

    /** The names of the lists this plugin offers. */
    open suspend fun listNames(): List<String> = defaultLists

    /** The mods of [list], one of [listNames], fetched again every few hours; null when it has none to give here. Throws when the fetch fails. */
    open suspend fun fetchList(list: String): List<ModDesc>? = null

    /** Lists whose mods this plugin keeps itself, put into the database each time the lists are loaded. */
    open suspend fun savedLists(): List<Pair<String, List<ModDesc>>> = emptyList()

    /** False leaves [mod] out of every list (an entry that is a guide's step and not a mod, for example). */
    open fun accepts(mod: ModDesc): Boolean = true

    /** True keeps a list of the database out of the list picker. */
    open fun hides(list: String): Boolean = false

    // ---- a run

    /** Before a run of [list]; its mods are read from the database afterwards. Throwing stops the run. */
    open suspend fun prepareRun(list: String) {}

    /** Alongside a run of [list]. A failure is logged and does not stop the run. */
    open suspend fun duringRun(list: String) {}

    /**
     * The download links of a mod hosted on a site this plugin knows, set in its [ModDesc.downloadInfo]; null when the
     * mod is not from there. Nexus, MEGA and GitLab are built in, and a list that states direct links needs none of this.
     */
    open suspend fun resolve(mod: ModDesc): ModDesc? = null

    /**
     * Unpacks [archive], the file [info] of [mod], in place of the downloader; null when this plugin does not want it.
     * [onFile] reports a file, how many are done and how many there are.
     */
    open fun unpack(list: String, mod: ModDesc, info: DownloadInfo, archive: String, onFile: (String, Int, Int) -> Unit): UnpackResult? = null

    /**
     * After [info] of [mod] was unpacked to [ModDownloader.modFolder], before it counts as done: what the list says to
     * do with it ([DownloadInfo.actionsFor]), for example. [log] writes to the extraction log and [status] is shown on
     * the file. Throwing marks the file as failed.
     */
    open fun afterUnpack(list: String, mod: ModDesc, info: DownloadInfo, log: (String) -> Unit, status: (String) -> Unit) {}

    /** Which unpacked files were deleted on purpose since: an archive that only lacks those is not unpacked again. */
    open fun deletedOnPurpose(): (String) -> Boolean = { false }

    /** Every file of the run is done or failed: install the list. The first plugin's answer is shown when it is done. */
    open suspend fun finishRun(list: String): RunResult? = null

    // ---- lists made in the app

    /** The order lines a new list starts with ([SharedModList.cfg]); what they mean is up to the plugin. */
    open fun newListOrder(): List<String> = emptyList()

    /** Said under the name of a new list. */
    open val newListHint: String? get() = null

    /** Said after a mod was added to [list]. */
    open fun addedModHint(list: String): String? = null

    // ---- the screens

    /** Under the progress card. */
    @Composable open fun ColumnScope.Status() {}

    /** Buttons of a list made in the app, before Export and Delete. */
    @Composable open fun RowScope.ListButtons(list: String) {}

    /** At the end of My lists. */
    @Composable open fun ColumnScope.MyListsEnd() {}
}

/** What [ModDownloaderPlugin.unpack] did: [problem] says what went wrong, null when it unpacked everything. */
class UnpackResult(val problem: String? = null)

/** What [ModDownloaderPlugin.finishRun] did with a list, for the popup at the end of a run. */
open class RunResult {
    /** Shown under the counts. */
    @Composable open fun ColumnScope.Details() {}

    /** A button next to the logs, or null. The popup closes when it is pressed. */
    open val actionLabel: String? get() = null
    open fun onAction() {}

    /** The button that closes the popup. */
    open val closeLabel: String get() = "Close"
}
