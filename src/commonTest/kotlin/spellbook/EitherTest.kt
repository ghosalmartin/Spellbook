package spellbook

import kotlin.test.Test

class EitherTest {

    @Test
    fun `literals`() {
        val dst = returns(
            "either",
            listOf(
                mapOf("condition" to false, "value" to 1),
                mapOf("condition" to true, "value" to 2),
            ),
        )
        assertJson(2, compute(dst))
    }

    @Test
    fun `computed comparison`() {
        // {tag.src} replaced by the value set there, 1...9.
        val src = (1..9).toList()
        val dst = returns(
            "either",
            listOf(
                mapOf(
                    "condition" to returns("comparison", mapOf("less" to mapOf("first_operand" to returns("count", mapOf("of" to src)), "second_operand" to 1))),
                    "value" to 1,
                ),
                mapOf(
                    "condition" to returns("comparison", mapOf("greater" to mapOf("first_operand" to returns("count", mapOf("of" to src)), "second_operand" to 1))),
                    "value" to 2,
                ),
            ),
        )
        assertJson(2, compute(dst))
    }

    @Test
    fun `composition`() {
        val dst = returns(
            "either",
            returns(
                "this",
                mapOf(
                    "value" to listOf(
                        mapOf("condition" to false, "value" to 1),
                        returns(
                            "this",
                            mapOf(
                                "value" to mapOf(
                                    "condition" to returns("this", mapOf("value" to true)),
                                    "value" to 2,
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        assertJson(2, compute(dst))
    }
}
