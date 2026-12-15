package spellbook

import com.fasterxml.jackson.databind.ObjectMapper
import com.networknt.schema.InputFormat
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SchemaValidatorsConfig
import com.networknt.schema.SpecVersion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The generated schema, checked by an independent JSON Schema implementation. */
internal class SchemaTest {

    private val factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)
    private val schema = factory.getSchema(Schema.json(), InputFormat.JSON, SchemaValidatorsConfig.builder().build())

    private fun problems(value: Any?) = schema.validate(Json.write(value), InputFormat.JSON).map { it.message }

    private fun valid(value: Any?) = assertEquals(emptyList(), problems(value), "Expected valid: $value")
    private fun invalid(value: Any?) = assertTrue(problems(value).isNotEmpty(), "Expected invalid: $value")

    @Test
    fun `the schema is valid draft 2020-12`() {
        val meta = factory.getSchema(java.net.URI("https://json-schema.org/draft/2020-12/schema"))
        assertEquals(emptyList(), meta.validate(ObjectMapper().readTree(Schema.json())).map { it.message })
    }

    @Test
    fun `literals are values`() {
        valid(1)
        valid("text")
        valid(listOf(1, mapOf("a" to null)))
        valid(mapOf("a" to 1))
    }

    @Test
    fun `expressions are checked`() {
        valid(returns("yes", mapOf("if" to listOf(true, returns("exists", mapOf("value" to 1)))), default = false))
        valid(returns("either", listOf(mapOf("condition" to false, "value" to 1), mapOf("value" to 2))))
        valid(returns("comparison", mapOf("less" to mapOf("first_operand" to returns("count", mapOf("of" to listOf(1))), "second_operand" to 5))))
        valid(returns("array_sort", mapOf("array" to listOf(3, 1), "predicates" to listOf(mapOf("order" to "ascending")))))
        valid(returns("array_group", mapOf("array" to listOf(1, 2, 3), "into" to mapOf("counts" to listOf(2), "overflow" to "patterned"))))
        valid(returns("map", mapOf("src" to mapOf("a" to 1), "copy" to listOf(mapOf("value" to returns("item", listOf("a")), "to" to listOf("b", 0))))))
        valid(returns("date", mapOf("from" to mapOf("iso" to "2024-01-01T00:00:00Z"))))
        valid(returns("number", mapOf("from" to mapOf("floor" to 1.5))))
        valid(returns("text", mapOf("price" to mapOf("amount" to 100, "currency" to "GBP", "trim_zero_cents" to true), "locale" to "en-GB")))
        valid(returns("text", mapOf("interval" to mapOf("from" to "2026-12-12T00:00:00Z", "to" to 1_797_206_400, "time_zone" to "Europe/London"))))
        valid(returns("text", mapOf("number" to mapOf("number" to returns("count", mapOf("of" to listOf(1))), "significant_digits" to mapOf("maximum" to 3)))))
        valid(returns("math", mapOf("add" to listOf(1, returns("count", mapOf("of" to listOf(1))), 2.5))))
        valid(returns("math", mapOf("divide" to listOf(7, 2))))
        valid(returns("math", mapOf("round" to mapOf("value" to 1.005, "places" to 2, "rounding" to "half_even"))))
        valid(returns("math", mapOf("sum" to listOf(1, 2))))
        valid(returns("math", mapOf("sum" to mapOf("array" to listOf(mapOf("price" to 1)), "key_path" to listOf("price")))))
        valid(returns("math", mapOf("max" to returns("list", listOf(1, 2)))))
        valid(returns("math", mapOf("random" to mapOf("min" to 1, "max" to 6))))
        valid(returns("string", mapOf("template" to "Hello {name}", "values" to mapOf("name" to returns("item", listOf("name"))))))
        valid(returns("string", mapOf("concat" to listOf("a", 1, true, null))))
        valid(returns("string", mapOf("replace" to mapOf("of" to "a.b", "pattern" to "\\.", "with" to "-", "regex" to true))))
        valid(returns("string", mapOf("from_number" to mapOf("number" to 3.1, "places" to 2))))
        valid(returns("string", mapOf("uuid" to emptyMap<String, Any?>())))
        valid(returns("date", mapOf("now" to emptyMap<String, Any?>(), "plus" to mapOf("days" to 1, "hours" to 2.5))))
        valid(returns("date", mapOf("date" to "2026-12-12T00:00:00Z", "minus" to mapOf("minutes" to 30))))
        valid(returns("comparison", mapOf("starting" to mapOf("first_operand" to "Hello", "second_operand" to "he"))))
    }

    @Test
    fun `mistakes are caught`() {
        invalid(returns("nope", emptyMap<String, Any?>()))
        invalid(mapOf("{returns}" to mapOf("yes" to emptyMap<String, Any?>(), "this" to emptyMap<String, Any?>())))
        invalid(returns("yes", mapOf("iff" to listOf(true))))
        invalid(returns("yes", mapOf("if" to listOf("true"))))
        invalid(returns("array_subscript", mapOf("of" to listOf(1))))
        invalid(returns("comparison", mapOf("less" to mapOf("first_operand" to 1))))
        invalid(returns("array_sort", mapOf("array" to listOf(1), "predicates" to listOf(mapOf("order" to "up")))))
        invalid(returns("array_group", mapOf("array" to listOf(1), "into" to mapOf("counts" to listOf(1)), "by" to mapOf("value" to 1))))
        invalid(returns("yes", mapOf("if" to listOf(returns("nope", null)))))
        invalid(returns("text", mapOf("price" to mapOf("amount" to 1, "currency" to "GBP"), "date" to mapOf("date" to 0))))
        invalid(returns("text", mapOf("price" to mapOf("amount" to 1))))
        invalid(returns("text", mapOf("duration" to mapOf("seconds" to 1, "style" to "long"))))
        invalid(returns("math", mapOf("add" to listOf(1), "negate" to 1)))
        invalid(returns("math", mapOf("plus" to listOf(1, 2))))
        invalid(returns("math", mapOf("add" to listOf(1, "2"))))
        invalid(returns("math", mapOf("round" to mapOf("value" to 1.5, "rounding" to "sideways"))))
        invalid(returns("math", mapOf("sum" to mapOf("array" to listOf(1), "of" to listOf("price")))))
        invalid(returns("string", mapOf("uppercase" to 1)))
        invalid(returns("string", mapOf("template" to "Hi", "value" to emptyMap<String, Any?>())))
        invalid(returns("string", mapOf("uuid" to mapOf("version" to 4))))
        invalid(returns("date", mapOf("date" to "2026-12-12T00:00:00Z", "plus" to mapOf("weeks" to 1))))
        invalid(returns("date", mapOf("now" to emptyMap<String, Any?>(), "date" to 0)))
    }

    @Test
    fun `literals that would always fail are caught`() {
        invalid(returns("array_group", mapOf("array" to listOf(1), "into" to mapOf("counts" to listOf(0)))))
        invalid(returns("array_group", mapOf("array" to listOf(1), "into" to mapOf("counts" to emptyList<Any?>()))))
        invalid(returns("array_subscript", mapOf("index" to -1, "of" to listOf(1))))
        invalid(returns("array_slice", mapOf("of" to emptyList<Any?>())))
        invalid(returns("either", emptyList<Any?>()))
        invalid(returns("item", listOf("a", -1)))
        invalid(returns("text", mapOf("number" to mapOf("number" to 1, "fraction_digits" to mapOf("maximum" to 21)))))
        invalid(returns("math", mapOf("divide" to listOf(1))))
        invalid(returns("math", mapOf("round" to mapOf("value" to 1, "places" to 21))))
        invalid(returns("string", mapOf("pad_start" to mapOf("of" to "1", "length" to -1))))
        // An expression in their place is checked when it runs instead.
        valid(returns("array_group", mapOf("array" to listOf(1), "into" to mapOf("counts" to returns("this", mapOf("value" to listOf(0)))))))
        valid(returns("array_subscript", mapOf("index" to returns("count", mapOf("of" to listOf(1))), "of" to listOf(1, 2))))
    }

    @Test
    fun `an expression kept by literal is still checked`() {
        valid(returns("literal", returns("item", emptyList<Any>())))
        valid(returns("literal", mapOf("to" to returns("math", mapOf("add" to listOf(1, 2))))))
        invalid(returns("literal", returns("shout", "hi")))
    }

    @Test
    fun `defaults are values`() {
        invalid(returns("yes", emptyMap<String, Any?>(), default = returns("nope", null)))
    }

    @Test
    fun `custom keywords without a signature accept any spec`() {
        val schema = factory.getSchema(Schema.json(Compute.standard + ("greet" to Keyword { "hi" })), InputFormat.JSON, SchemaValidatorsConfig.builder().build())
        assertEquals(emptyList(), schema.validate(Json.write(returns("greet", mapOf("anything" to 1))), InputFormat.JSON).map { it.message })
    }
}
