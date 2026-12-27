package org.alpha3.moddownloader

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * A lock for the few lines of bookkeeping that downloads and extractions update at once (`synchronized` is JVM-only).
 * It spins, so the code it guards must be short and must not take it again.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class SpinLock {
    @PublishedApi internal val held = AtomicInt(0)

    inline fun <T> withLock(block: () -> T): T {
        while (!held.compareAndSet(0, 1)) { /* held for a few instructions at most */ }
        try {
            return block()
        } finally {
            held.store(0)
        }
    }
}

/** Local time as "yyyy-MM-dd HH:mm:ss", for the download and extraction logs. */
internal expect fun logTimestamp(): String

internal enum class AesMode { ECB, CBC, CTR }

/** AES without padding, for MEGA's files: [update] takes whole blocks, except in CTR mode. */
internal expect class AesCipher(key: ByteArray, mode: AesMode, iv: ByteArray?, encrypt: Boolean) {
    fun update(data: ByteArray, offset: Int, length: Int): ByteArray
    fun close()
}

/** An item of an archive; [path] uses '/' and has no trailing one. */
data class ArchiveFile(
    val path: String,
    val isFolder: Boolean,
    val size: Long,
    val encrypted: Boolean,
) {
    val name: String get() = path.substringAfterLast('/')
    val extension: String get() = name.substringAfterLast('.', "")
}

/** Reads archives (7z, RAR, ZIP). Built in on Android (7-Zip); an iOS app gives its own, on the system's libarchive for example. */
interface ArchiveReader {
    /** The archive's format, detected from its contents. Throws when the file is not an archive it can read. */
    fun formatName(archive: String): String

    /** Every item, in archive order. Throws when the file is not an archive it can read. */
    fun list(archive: String): List<ArchiveFile>

    /**
     * Writes every file of [archive] to the path [target] gives it (null skips it; its folder exists). [onFile] comes
     * before each file is written and [onError] after one that failed. Throws when the archive cannot be read at all.
     */
    fun extract(archive: String, target: (ArchiveFile) -> String?, onFile: (ArchiveFile) -> Unit, onError: (String) -> Unit)
}

/** The reader that comes with the platform's part of this library; null where there is none (iOS). */
expect val platformArchives: ArchiveReader?
