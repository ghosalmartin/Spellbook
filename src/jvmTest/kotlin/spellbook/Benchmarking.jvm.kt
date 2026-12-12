package spellbook

internal actual fun benchmarking(): Boolean = System.getenv("BENCHMARK") == "true"
