package spellbook

import kotlin.test.Test

class MapTest {

    private val item = { path: List<Any?> -> returns("item", path) }

    @Test
    fun `implied identity`() {
        assertJson(4, compute(returns("map", mapOf("src" to 4))))
    }

    @Test
    fun `declared identity`() {
        val value = returns("map", mapOf(
            "src" to 4,
            "copy" to listOf(mapOf("value" to item(listOf()), "to" to listOf<Any?>())),
        ))
        assertJson(4, compute(value))
    }

    @Test
    fun `explicitly declared identity`() {
        val value = returns("map", mapOf(
            "src" to 4,
            "copy" to listOf(mapOf("value" to item(listOf()), "to" to listOf<Any?>())),
        ))
        assertJson(4, compute(value))
    }

    @Test
    fun `nesting identity`() {
        val value = returns("map", mapOf(
            "src" to 4,
            "dst" to mapOf<String, Any?>(),
            "copy" to listOf(mapOf("value" to item(listOf()), "to" to listOf("int"))),
        ))
        assertJson(mapOf("int" to 4), compute(value))
    }

    @Test
    fun `nested identity`() {
        val value = returns("map", mapOf(
            "src" to mapOf("nested" to mapOf("int" to 4)),
            "dst" to mapOf<String, Any?>(),
            "copy" to listOf(mapOf("value" to item(listOf("nested", "int")), "to" to listOf("int"))),
        ))
        assertJson(mapOf("int" to 4), compute(value))
    }

    @Test
    fun `on empty`() {
        val value = returns("map", mapOf(
            "src" to mapOf<String, Any?>(),
            "copy" to listOf(
                mapOf("value" to 1, "to" to listOf("one")),
                mapOf("value" to 2, "to" to listOf("two")),
            ),
        ))
        assertJson(mapOf("one" to 1, "two" to 2), compute(value))
    }

    @Test
    fun `compute count`() {
        val ints = (1..5).toList()
        val value = returns("map", mapOf(
            "src" to mapOf("nested" to mapOf("ints" to ints)),
            "copy" to listOf(mapOf(
                "value" to returns("count", mapOf("of" to item(listOf("nested", "ints")))),
                "to" to listOf("count"),
            )),
        ))
        assertJson(mapOf("nested" to mapOf("ints" to ints), "count" to 5), compute(value))
    }

    @Test
    fun `compute exist`() {
        val value = returns("map", mapOf(
            "src" to mapOf("nested" to mapOf("thing" to 5)),
            "copy" to listOf(mapOf(
                "value" to returns("exists", mapOf("value" to item(listOf("nested", "thing")))),
                "to" to listOf("is", "a", "thing"),
            )),
        ))
        assertJson(
            mapOf("nested" to mapOf("thing" to 5), "is" to mapOf("a" to mapOf("thing" to true))),
            compute(value),
        )
    }

    @Test
    fun `multiple copy actions`() {
        val value = returns("map", mapOf(
            "src" to mapOf("rectangle" to listOf(1, 2, 3, 4)),
            "dst" to mapOf<String, Any?>(),
            "copy" to listOf(
                mapOf("value" to item(listOf("rectangle", 0)), "to" to listOf("origin", "x")),
                mapOf("value" to item(listOf("rectangle", 1)), "to" to listOf("origin", "y")),
                mapOf("value" to item(listOf("rectangle", 2)), "to" to listOf("size", "width")),
                mapOf("value" to item(listOf("rectangle", 3)), "to" to listOf("size", "height")),
            ),
        ))
        assertJson(
            mapOf("origin" to mapOf("x" to 1, "y" to 2), "size" to mapOf("width" to 3, "height" to 4)),
            compute(value),
        )
    }

    @Test
    fun `map array to dictionary`() {
        val data = listOf(
            mapOf("key" to "a", "value" to 1),
            mapOf("key" to "b", "value" to 2),
            mapOf("key" to "c", "value" to 3),
        )
        val copy = returns("array_map", mapOf(
            "over" to data,
            "copy" to listOf(
                mapOf("value" to item(listOf("value")), "to" to listOf("value")),
                mapOf("value" to item(listOf("key")), "to" to listOf("to", 0)),
            ),
        ))
        val value = returns("map", mapOf(
            "src" to mapOf<String, Any?>(),
            "dst" to mapOf<String, Any?>(),
            "copy" to copy,
        ))
        assertJson(mapOf("a" to 1, "b" to 2, "c" to 3), compute(value))
    }

    @Test
    fun `map array to dictionary from one up`() {
        val data = listOf(
            mapOf("key" to "a", "value" to 1),
            mapOf("key" to "b", "value" to 2),
            mapOf("key" to "c", "value" to 3),
        )
        val copy = returns("array_map", mapOf(
            "over" to item(listOf()),
            "copy" to listOf(
                mapOf("value" to item(listOf("value")), "to" to listOf("value")),
                mapOf("value" to item(listOf("key")), "to" to listOf("to", 0)),
            ),
        ))
        val value = returns("map", mapOf(
            "src" to data,
            "dst" to mapOf<String, Any?>(),
            "copy" to copy,
        ))
        assertJson(mapOf("a" to 1, "b" to 2, "c" to 3), compute(value))
    }

    @Test
    fun `copy paste then edit`() {
        val y = mapOf(
            "summary" to mapOf("name" to "y", "image" to mapOf("url" to "y")),
            "detail" to mapOf(
                "description" to "y",
                "heading" to "y",
                "subheading" to "y",
                "image" to mapOf("url" to "y"),
            ),
        )
        // "{app.package[y].detail}" in x is a placeholder, so y's detail is substituted.
        val x = mapOf(
            "summary" to mapOf("name" to "x", "image" to mapOf("url" to "x")),
            "detail" to y["detail"],
        )
        // "{app.package[x]}" is a placeholder, so x is substituted.
        val z = returns("map", mapOf(
            "src" to x,
            "copy" to listOf(mapOf("value" to "z", "to" to listOf("detail", "image", "alt"))),
        ))
        val json = compute(z)
        assertJson("x", json.lookup(listOf("summary", "name")))
        assertJson("y", json.lookup(listOf("detail", "image", "url")))
        assertJson("z", json.lookup(listOf("detail", "image", "alt")))
    }
}
