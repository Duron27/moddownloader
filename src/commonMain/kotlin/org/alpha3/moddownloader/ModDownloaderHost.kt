package org.alpha3.moddownloader

import androidx.compose.ui.graphics.Color

/**
 * What the downloader needs from the platform and the app: the browser for free Nexus members, keeping the app working
 * while a list installs, links, and where messages go. `AndroidModDownloaderHost` and `IosModDownloaderHost` are ready to
 * use; override (or delegate to) them for the rest.
 */
interface ModDownloaderHost {
    /**
     * Shows a free member's Nexus file page. The nxm:// link the page leads to goes to [NxmDownloads.handle]; a page
     * closed without one goes to [NxmDownloads.skipCurrent].
     */
    fun openNexusPage(url: String)

    fun openSignIn(url: String)

    /** Closes the Nexus pages the app itself shows (the run was cancelled); a browser tab is left to the person. */
    fun closeNexusPages() {}

    /** Called when a run starts and ends; keeps the app working meanwhile (a foreground service, no idle sleep). */
    fun setRunning(running: Boolean) {}

    /** A link in a mod's details was tapped; [fileName] is the archive's name for a direct download link. */
    fun openLink(url: String, label: String, fileName: String?)

    /** A short message to the person. */
    fun toast(message: String, long: Boolean = false) = println(message)

    /** A line of the run's log, for people. */
    fun log(message: String, color: Color) {}

    /** The lines Review Logs shows, or null for the last ones given to [log]. */
    fun logMessages(): List<String>? = null

    /** A line for developers. [level] is one of `d`, `i`, `w` and `e`. */
    fun debugLog(level: Char, tag: String, message: String, error: Throwable? = null) =
        println("$level/$tag: $message" + if (error != null) "\n${error.stackTraceToString()}" else "")

    /** Free storage at [path] in bytes, or null when unknown. */
    fun freeSpace(path: String): Long? = null
}
