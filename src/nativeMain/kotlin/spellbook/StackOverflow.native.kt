package spellbook

// Kotlin/Native has no error for an overflowing stack to catch: the process ends. The limits on what recurses, such as
// MAX_DEPTH and the lengths of regular expressions, are what keep it from happening there.
internal actual fun Throwable.isStackOverflow(): Boolean = false
