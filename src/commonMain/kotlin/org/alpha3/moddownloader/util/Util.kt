package org.alpha3.moddownloader.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.alpha3.moddownloader.ModDownloader
import org.alpha3.moddownloader.SpinLock
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.time.Clock

internal val gold: Color get() = ModDownloader.config.colors.accent
internal val customColor: Color get() = ModDownloader.config.colors.surface

/** How many processor cores this device has. */
internal expect fun availableCpuCores(): Int

internal object Log {
    private fun write(level: Char, tag: String, msg: String, tr: Throwable? = null) =
        ModDownloader.config.host.debugLog(level, tag, msg, tr)

    fun d(tag: String, msg: String) = write('d', tag, msg)
    fun i(tag: String, msg: String) = write('i', tag, msg)
    fun w(tag: String, msg: String) = write('w', tag, msg)
    fun e(tag: String, msg: String, tr: Throwable? = null) = write('e', tag, msg, tr)
}

/** The last lines of the run's log, for a host that keeps none. */
private object LogBuffer {
    private const val MAX = 500
    private val lines = ArrayDeque<String>()
    private val lock = SpinLock()
    fun add(line: String) = lock.withLock { lines.addLast(line); if (lines.size > MAX) lines.removeFirst() }
    fun all(): List<String> = lock.withLock { lines.toList() }
}

@Suppress("UNUSED_PARAMETER")
internal fun addCustomLog(message: String, textSize: Int = 12, textColor: Color = Color.White) {
    LogBuffer.add(message)
    ModDownloader.config.host.log(message, textColor)
}

internal fun getMessages(): List<String> = ModDownloader.config.host.logMessages() ?: LogBuffer.all()

internal fun MToast(msg: String, isLong: Boolean = false) = ModDownloader.config.host.toast(msg, isLong)

internal fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

/** The value of [key] in the downloader's settings; null when it was never set. */
internal fun <T> preference(key: Preferences.Key<T>): Flow<T?> = ModDownloader.config.preferences.data.map { it[key] }

internal suspend fun <T> setPreference(key: Preferences.Key<T>, value: T) {
    ModDownloader.config.preferences.edit { it[key] = value }
}

/** Fixed number of decimals, like String.format("%.Nf", value) (which is not available in common code). */
internal fun formatDecimals(value: Double, digits: Int): String {
    if (value.isNaN() || value.isInfinite()) return value.toString()
    val factor = 10.0.pow(digits)
    val scaled = (abs(value) * factor).roundToLong()
    val integer = scaled / factor.toLong()
    val fraction = (scaled % factor.toLong()).toString().padStart(digits, '0')
    val sign = if (value < 0 && scaled != 0L) "-" else ""
    return if (digits == 0) "$sign$integer" else "$sign$integer.$fraction"
}

/** Free storage, read again every second while shown, so it goes down as downloads write to disk; null when unknown. */
@Composable
internal fun rememberFreeSpace(): Long? {
    val space by produceState<Long?>(initialValue = null) {
        while (true) {
            value = withContext(Dispatchers.IO) { ModDownloader.config.host.freeSpace(ModDownloader.storageDir) }
            delay(1000)
        }
    }
    return space
}
