package org.alpha3.moddownloader

import android.os.StatFs
import android.os.Looper
import android.os.Handler
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import java.io.File

/**
 * The mod downloader on Android: a free member's Nexus page opens in a Custom Tab, and [DownloadService] keeps the process
 * alive while a list installs. The page's nxm:// link comes back as an intent to the activity with an intent filter for
 * the `nxm` scheme, which gives it to [NxmDownloads.handle].
 */
open class AndroidModDownloaderHost(context: Context) : ModDownloaderHost {
    protected val context: Context = context.applicationContext

    override fun openNexusPage(url: String) = launch(url)

    override fun openSignIn(url: String) = launch(url)

    override fun setRunning(running: Boolean) = DownloadService.sync(context, running)

    override fun openLink(url: String, label: String, fileName: String?) {
        try {
            val name = if (label == "Direct Download" && !fileName.isNullOrEmpty()) fileName else "mod_${System.currentTimeMillis()}.zip"
            val cacheDir = File(ModDownloader.cacheDir).apply { mkdirs() }
            val request = DownloadManager.Request(url.toUri())
                .setTitle("$label Download")
                .setDescription("Downloading $label")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationUri(Uri.fromFile(File(cacheDir, name)))
                .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI or DownloadManager.Request.NETWORK_MOBILE)
            (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
        } catch (e: Exception) {
            toast("Failed to start download: ${e.message}")
            launch(url)
        }
    }

    override fun toast(message: String, long: Boolean) {
        Handler(Looper.getMainLooper()).post { Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show() }
    }

    override fun debugLog(level: Char, tag: String, message: String, error: Throwable?) {
        when (level) {
            'e' -> Log.e(tag, message, error)
            'w' -> Log.w(tag, message, error)
            'i' -> Log.i(tag, message, error)
            else -> Log.d(tag, message, error)
        }
    }

    override fun freeSpace(path: String): Long? = runCatching { StatFs(path).availableBytes }.getOrNull()

    private fun launch(url: String) {
        try {
            val intent = CustomTabsIntent.Builder().setShowTitle(true).build()
            intent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            intent.launchUrl(context, url.toUri())
        } catch (e: Exception) {
            Log.e("ModDownloaderHost", "Could not open $url", e)
            toast("No browser available to open Nexus", long = true)
        }
    }
}
