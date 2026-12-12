package playground

/**
 * What every watched route should be, worked out in plain Kotlin from the data, to check the expressions against.
 * A null in the data means nothing is there, as it does to `from`.
 */
@Suppress("UNCHECKED_CAST")
object Oracle {

    private fun Any?.map(): Map<String, Any?> = this as? Map<String, Any?> ?: emptyMap()
    private fun Map<String, Any?>.at(path: String): Any? = route(path).fold(this as Any?) { v, k -> (v as? Map<String, Any?>)?.get(k as String) }

    fun expected(data: Map<String, Any?>): Map<String, Any?> {
        val user = data["user"].map()
        val config = data["config"].map()
        val items = (data.at("catalog.items") as List<Map<String, Any?>>)
        val entitlements = user["entitlements"].map()
        val history = user["history"].map()
        val genres = user.at("preferences.genres").map()
        val now = (config["now"] as Number).toLong()

        val entitled = items.filter { entitlements[it["entitlement"]] != null && (it["region"] == user["region"] || it["region"] == "ALL") }
        val unwatched = entitled.filter { history[it["id"]] == null }
        val continueWatching = entitled
            .filter { (history[it["id"]].map()["progress"] as? Number)?.toDouble()?.let { p -> p < 0.95 } == true }
            .map { it + ("watchedAt" to history[it["id"]].map()["at"]) }
            .sortedByDescending { (it["watchedAt"] as Number).toLong() }
            .take(10)
        val forYou = unwatched.filter { genres[it["genre"]] != null }.sortedByDescending { (it["popularity"] as Number).toLong() }.take(20)
        val trending = entitled.sortedByDescending { (it["popularity"] as Number).toLong() }.take(20)
        val newReleases = entitled.filter { now - (it["released"] as Number).toLong() < 30 * App.DAY }
            .sortedByDescending { (it["released"] as Number).toLong() }.take(20)
        val kids = entitled.filter { it["kids"] == true }.take(20)

        val derived = mapOf("continueWatching" to continueWatching, "forYou" to forYou, "trending" to trending, "newReleases" to newReleases, "kids" to kids)
        fun rail(id: String, title: String, visible: Any? = true) = mapOf("id" to id, "title" to title, "items" to derived[id], "visible" to visible)
        val order = if (data.at("config.experiments.railOrder") == "B")
            listOf(rail("trending", "Trending"), rail("forYou", "For you"), rail("continueWatching", "Continue watching"), rail("newReleases", "New"), rail("kids", "For kids", data.at("config.flags.kidsRail")))
        else
            listOf(rail("continueWatching", "Continue watching"), rail("forYou", "For you"), rail("trending", "Trending"), rail("newReleases", "New"), rail("kids", "For kids", data.at("config.flags.kidsRail")))
        val rails = order.filter { it["visible"] == true && (it["items"] as List<*>).isNotEmpty() }

        val banner = if (data.at("config.flags.upsell") == true && user["tier"] != "premium") mapOf("title" to "Go premium", "action" to "upsell") else null

        val analytics = mapOf(
            "tier" to user["tier"],
            "rails" to rails.size,
            "firstRail" to (rails.firstOrNull()?.get("id") ?: "none"),
            "forYou" to forYou.size,
            "continueWatching" to continueWatching.size,
            "banner" to (banner != null),
        )

        return mapOf("screens.home.rails" to rails, "screens.home.banner" to banner, "analytics.home" to analytics)
    }
}
