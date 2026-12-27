@file:OptIn(ExperimentalForeignApi::class)

package org.alpha3.moddownloader

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.free
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import org.alpha3.moddownloader.util.File
import platform.CoreCrypto.CCCryptorCreateWithMode
import platform.CoreCrypto.CCCryptorRefVar
import platform.CoreCrypto.CCCryptorRelease
import platform.CoreCrypto.CCCryptorUpdate
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCModeCBC
import platform.CoreCrypto.kCCModeECB
import platform.CoreCrypto.kCCModeCTR
import platform.CoreCrypto.kCCModeOptionCTR_BE
import platform.CoreCrypto.kCCSuccess
import platform.CoreCrypto.ccNoPadding
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.posix.size_tVar

/** The downloader's database, `mods_database.db` in the folder [dir] of Application Support. */
fun modDatabaseBuilder(dir: String): RoomDatabase.Builder<ModDatabase> {
    val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true).first() as String
    File("$support/$dir").mkdirs()
    return Room.databaseBuilder<ModDatabase>(name = "$support/$dir/mods_database.db")
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
}

/** iOS' libarchive has no headers in the SDK, so binding it is the app's job (see the README). */
actual val platformArchives: ArchiveReader? = null

internal actual fun logTimestamp(): String =
    NSDateFormatter().apply { dateFormat = "yyyy-MM-dd HH:mm:ss" }.stringFromDate(NSDate())

/** CommonCrypto's AES; CTR counts with the whole 128-bit block as a big-endian number, as MEGA needs. */
internal actual class AesCipher actual constructor(key: ByteArray, mode: AesMode, iv: ByteArray?, encrypt: Boolean) {
    private val ref = nativeHeap.alloc<CCCryptorRefVar>()

    init {
        val status = key.usePinned { k ->
            val ivPinned = iv?.copyOf()
            (ivPinned ?: ByteArray(16)).usePinned { v ->
                CCCryptorCreateWithMode(
                    if (encrypt) kCCEncrypt else kCCDecrypt,
                    when (mode) {
                        AesMode.ECB -> kCCModeECB
                        AesMode.CBC -> kCCModeCBC
                        AesMode.CTR -> kCCModeCTR
                    },
                    kCCAlgorithmAES,
                    ccNoPadding,
                    if (ivPinned != null) v.addressOf(0) else null,
                    k.addressOf(0),
                    key.size.toULong(),
                    null, 0u, 0,
                    if (mode == AesMode.CTR) kCCModeOptionCTR_BE else 0u,
                    ref.ptr,
                )
            }
        }
        if (status != kCCSuccess) {
            nativeHeap.free(ref)
            throw IllegalStateException("CommonCrypto could not set up AES ($status)")
        }
    }

    actual fun update(data: ByteArray, offset: Int, length: Int): ByteArray {
        if (length == 0) return ByteArray(0)
        val out = ByteArray(length)
        memScoped {
            val moved = alloc<size_tVar>()
            val status = data.usePinned { input ->
                out.usePinned { output ->
                    CCCryptorUpdate(ref.value, input.addressOf(offset), length.toULong(), output.addressOf(0), length.toULong(), moved.ptr)
                }
            }
            if (status != kCCSuccess) throw IllegalStateException("AES failed ($status)")
            return if (moved.value.toInt() == length) out else out.copyOf(moved.value.toInt())
        }
    }

    actual fun close() {
        CCCryptorRelease(ref.value)
        nativeHeap.free(ref)
    }
}
