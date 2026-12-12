package spellbook

internal actual fun Throwable.isStackOverflow(): Boolean = this is StackOverflowError
