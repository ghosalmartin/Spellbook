package spellbook

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.posix.getenv

@OptIn(ExperimentalForeignApi::class)
internal actual fun benchmarking(): Boolean = getenv("BENCHMARK")?.toKString() == "true"
