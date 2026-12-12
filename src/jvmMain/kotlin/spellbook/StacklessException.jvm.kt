package spellbook

public actual abstract class StacklessException actual constructor(message: String?, cause: Throwable?) :
    Exception(message, cause, false, false)
