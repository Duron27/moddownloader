package org.alpha3.moddownloader

import org.alpha3.moddownloader.util.preference
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.alpha3.moddownloader.util.File
import org.alpha3.moddownloader.ModListManager.modList
import org.alpha3.moddownloader.NexusInfo.extractionProgressMap
import org.alpha3.moddownloader.NexusInfo.extractionProgressPercentMap
import org.alpha3.moddownloader.util.addCustomLog
import org.alpha3.moddownloader.util.Log

fun appendToExtractLog(message: String) {
    try {
        File("$modStorage/Extraction_$modList.log").appendText("[${logTimestamp()}] $message\n")
    } catch (e: Exception) {
        Log.e("ExtractLog", "Failed to write to log file: ${e.message}")
    }
}

private fun modFolder(mod: ModDesc, info: DownloadInfo) = File(ModDownloader.modFolder(mod, info))

/**
 * Remembers that an archive was fully unpacked (and its list actions run), so a repeated or resumed run does not unpack
 * gigabytes again and the card can show what is really done from the first second. The marker holds the archive's
 * size; a different archive under the same name, or a missing mod folder, makes it stale.
 */
object ExtractMarker {
    private fun marker(info: DownloadInfo) = File("$modStorage/.extracted", "${info.fileName}.done".replace('/', '_'))

    private fun archive(info: DownloadInfo) = File(modCache, "${info.fileName}")

    fun isDone(mod: ModDesc, info: DownloadInfo): Boolean = try {
        val file = archive(info)
        val m = marker(info)
        // The archive may have been deleted on purpose once it was installed; then the marker and the folder are the proof
        m.isFile && modFolder(mod, info).isDirectory && (!file.exists() || m.readText().trim() == file.length().toString())
    } catch (e: Exception) { false }

    /** Removes the downloaded archive of an installed file when the user asked for that; the marker keeps it counted as done. */
    suspend fun deleteArchiveIfWanted(info: DownloadInfo) {
        try {
            if (preference(DownloaderPreferences.DELETE_ARCHIVES).first() == true) {
                if (archive(info).delete()) appendToExtractLog("Deleted archive: ${info.fileName}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ExtractMarker", "Could not delete ${info.fileName}: ${e.message}")
        }
    }

    fun write(info: DownloadInfo) {
        try {
            marker(info).writeText(archive(info).length().toString())
        } catch (e: Exception) {
            Log.w("ExtractMarker", "Could not write the marker for ${info.fileName}: ${e.message}")
        }
    }
}

/**
 * Queues [info] for unpacking and returns at once, so the caller's download slot is free for the next download while
 * the archive unpacks. Unpacking has its own limit ([ModListManager.extractPermits]).
 */
fun extractModFile(mod: ModDesc, info: DownloadInfo) {
    ModListManager.extractScope.launch {
        ModListManager.extractPermits.withPermit { unpackModFile(mod, info) }
    }
}

private suspend fun unpackModFile(mod: ModDesc, info: DownloadInfo) {
    withContext(Dispatchers.IO) {
        val key = progressKey(mod, info)
        if (ExtractMarker.isDone(mod, info)) {
            appendToExtractLog("Already extracted: ${info.fileName}")
            extractionProgressMap[key] = "${mod.name} Extracted"
            extractionProgressPercentMap[key] = 100f
            ModListManager.finishMod()
            return@withContext
        }
        appendToExtractLog("Extracting: ${info.fileName}")
        var counted = false
        try {
            val archive = File(modCache, "${info.fileName}")
            Log.i("ArchiveDetect", "Detected format: ${ModDownloader.archives.formatName(archive.path)}")

            // A plugin may unpack its own lists' archives in its own way
            val list = modList
            val own = plugins.firstNotNullOfOrNull { plugin ->
                plugin.unpack(list, mod, info, archive.path) { name, done, total ->
                    extractionProgressMap[key] = "Extracting ${mod.name}: $name"
                    extractionProgressPercentMap[key] = if (total > 0) done * 100f / total else 0f
                }
            }
            if (own != null) {
                counted = true
                if (own.problem == null) {
                    extractionProgressMap[key] = "${mod.name} Extracted"
                    extractionProgressPercentMap[key] = 100f
                    ExtractMarker.write(info)
                    ExtractMarker.deleteArchiveIfWanted(info)
                } else {
                    extractionProgressMap[key] = "Extraction error for ${mod.name}: ${own.problem}"
                    appendToExtractLog("Failed: ${info.fileName}: ${own.problem}")
                    ModListManager.fileFailed()
                }
                ModListManager.finishMod()
                return@withContext
            }

            var totalFiles = 0
            var processedFiles = 0
            var extracted = false
            ZipUtils.nativeExtract(
                pathFrom = archive.path,
                pathTo = modFolder(mod, info).path,
                listener = object : ZipUtils.NameProgressListener {
                    override fun onStart() {
                        extractionProgressMap[key] = "Starting extraction for ${mod.name}"
                        extractionProgressPercentMap[key] = 0f
                    }

                    override fun onGetFileNum(num: Int) {
                        totalFiles = num
                        extractionProgressMap[key] = "Extracting ${mod.name} ($num files)"
                    }

                    override fun onProgressUpdate(fileName: String, fileSize: Long) {
                        processedFiles++
                        extractionProgressMap[key] = "Extracting ${mod.name}: $fileName"
                        extractionProgressPercentMap[key] = if (totalFiles > 0) (processedFiles * 100f) / totalFiles else 0f
                    }

                    override fun onError(error: String) {
                        extractionProgressMap[key] = "Extraction error for ${mod.name}: $error"
                        extractionProgressPercentMap[key] = 0f
                        Log.e("ProcessModList", "Extraction error for ${mod.slug}: $error")
                    }

                    override fun onCompleted() {
                        extractionProgressMap[key] = "${mod.name} Extracted"
                        extractionProgressPercentMap[key] = 100f
                        extracted = true
                    }
                }
            )
            // What the plugins do with the unpacked files comes before the file counts as finished, because what
            // they set up at the end of the run may refer to the results
            counted = true
            if (extracted) {
                if (runAfterUnpack(list, mod, info)) {
                    ExtractMarker.write(info)
                    ExtractMarker.deleteArchiveIfWanted(info)
                } else ModListManager.fileFailed()
            } else {
                // The extractor reported an error and never completed
                if (extractionProgressMap[key]?.contains("error", ignoreCase = true) != true) {
                    extractionProgressMap[key] = "Failed to extract ${mod.name}"
                }
                ModListManager.fileFailed()
            }
            ModListManager.finishMod()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("ProcessModList", "Failed to extract file for ${mod.slug}: ${e.message}", e)
            extractionProgressMap[key] = "Failed to extract ${mod.name}"
            extractionProgressPercentMap[key] = 0f
            ModListManager.fileFailed()
            // A failed file is still finished work, or the remaining count never reaches 0
            if (!counted) ModListManager.finishMod()
        }
    }
}

/** Lets the plugins work on what [info] unpacked to; a failure is reported and stops the rest. */
private fun runAfterUnpack(list: String, mod: ModDesc, info: DownloadInfo): Boolean {
    val key = progressKey(mod, info)
    try {
        for (plugin in plugins) plugin.afterUnpack(list, mod, info, ::appendToExtractLog) { extractionProgressMap[key] = it }
        extractionProgressMap[key] = "${mod.name} Extracted"
        return true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("ProcessModList", "Actions failed for ${mod.slug}: ${e.message}", e)
        appendToExtractLog("Actions failed for ${mod.name}: ${e.message}")
        addCustomLog("Actions failed for ${mod.name}: ${e.message}", textSize = 10, textColor = Color.Red)
        extractionProgressMap[key] = "Actions failed for ${mod.name}: ${e.message}"
        return false
    }
}

internal object ZipUtils {
    private const val TAG = "ZipUtils"

    /** Where an item of [archivePath] goes below the mod folder: GitLab's "-master" archives lose their top folder. */
    private fun outputPath(archivePath: String, itemPath: String): String =
        if (archivePath.contains("-master", ignoreCase = true)) itemPath.split("/").drop(1).joinToString("/") else itemPath

    /** An item whose path climbs out of the mod folder (or is absolute) is not unpacked. */
    private fun isUnsafe(path: String) = path.startsWith("/") || path.split('/', '\\').any { it == ".." }

    fun isArchiveFullyExtracted(items: List<ArchiveFile>, outputDir: File, pathFrom: String, deleted: (String) -> Boolean): Boolean {
        for (item in items) {
            val outputFile = File(outputDir, outputPath(pathFrom, item.path))
            if (item.isFolder) {
                if (!outputFile.isDirectory) return false
            } else {
                // A file that was deleted on purpose is not a reason to extract the archive again.
                if (!outputFile.exists()) {
                    if (deleted(outputFile.path)) continue
                    return false
                }
                if (outputFile.length() != item.size) return false
            }
        }
        return true
    }

    interface NameProgressListener {
        fun onStart()
        fun onGetFileNum(num: Int)
        fun onProgressUpdate(fileName: String, fileSize: Long)
        fun onCompleted()
        fun onError(error: String)
    }

    fun nativeExtract(pathFrom: String, pathTo: String, listener: NameProgressListener) {
        val outputDir = File(pathTo)
        Log.i(TAG, "Starting extraction: $pathFrom -> $pathTo")
        listener.onStart()
        try {
            val items = ModDownloader.archives.list(pathFrom)
            val deleted = plugins.map { it.deletedOnPurpose() }
            if (isArchiveFullyExtracted(items, outputDir, pathFrom) { path -> deleted.any { it(path) } }) {
                Log.i(TAG, "Archive already fully extracted. Skipping.")
                listener.onCompleted()
                return
            }
            listener.onGetFileNum(items.size)
            ModDownloader.archives.extract(
                pathFrom,
                target = { item ->
                    val path = outputPath(pathFrom, item.path)
                    if (item.isFolder || isUnsafe(path)) null
                    else File(outputDir, path).also { it.parentFile?.mkdirs() }.path
                },
                onFile = { item -> listener.onProgressUpdate(item.path, item.size) },
                onError = { error ->
                    addCustomLog("Extraction result: $error", textSize = 10, textColor = Color.Red)
                    listener.onError("Extraction failed: $error")
                },
            )
            listener.onCompleted()
            Log.i(TAG, "Extraction finished successfully.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            listener.onError(e.message ?: "Unknown error")
            Log.e(TAG, "Extraction error: ${e.message}")
        }
    }
}

/** The total size of the files in [archiveFile] once unpacked; 0 when it cannot be read. */
internal fun getTotalExtractedSize(archiveFile: File): Long = try {
    ModDownloader.archives.list(archiveFile.path).filter { !it.isFolder }.sumOf { it.size }
} catch (e: Exception) {
    Log.e("SizeCalculation", "Error calculating total size: ${e.message}")
    0L
}
