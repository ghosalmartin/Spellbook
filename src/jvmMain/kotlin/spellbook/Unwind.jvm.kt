package spellbook

// No stack trace and no suppressed exceptions, so it costs little to make and nothing in it changes.
@PublishedApi internal actual class Unwind actual constructor() : Throwable(null, null, false, false)
