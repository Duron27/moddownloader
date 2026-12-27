package org.alpha3.moddownloader.util

internal actual fun availableCpuCores(): Int = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
