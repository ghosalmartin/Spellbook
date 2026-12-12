package spellbook

import kotlin.test.Test

// Not covered yet: returns count of field collection ids (needs each)
// Not covered yet: returns count of document collection ids (needs each)

class CountTest {

    @Test
    fun `returns count of array`() {
        // {app.db.type.array.of.integers} replaced by its mocked value.
        val count = returns("count", mapOf("of" to listOf(1, 2, 3, 4)))
        assertJson(4, compute(count))
    }

    @Test
    fun `returns count of string`() {
        // {app.db.type.string} replaced by the value in the store.
        val count = returns("count", mapOf("of" to "1234"))
        assertJson(4, compute(count))
    }

    @Test
    fun `returns count of non existing data`() {
        // The placeholder has no value, so it fails, which an `error` expression stands in for.
        val unresolved = returns("error", mapOf("message" to "No value for app.db.type.string"))
        val count = returns("count", mapOf("of" to unresolved))
        assertJson(0, compute(count))
    }
}
