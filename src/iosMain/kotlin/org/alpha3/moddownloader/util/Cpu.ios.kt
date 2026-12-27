package org.alpha3.moddownloader.util

import platform.Foundation.NSProcessInfo

internal actual fun availableCpuCores(): Int = NSProcessInfo.processInfo.activeProcessorCount.toInt().coerceAtLeast(1)
