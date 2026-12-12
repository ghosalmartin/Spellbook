package playground

import kotlin.random.Random

/**
 * A fake streaming app: a catalogue, a user, config, and the content that turns them into screens and analytics.
 *
 * Everything below `derived`, `screens` and `analytics` is an expression stored in the store, and each reads the
 * layers below it with `from`, so the screens are several layers of computation away from the data.
 */
object App {

    val genres = listOf("drama", "comedy", "thriller", "documentary", "kids", "sport", "horror", "romance", "scifi", "crime", "music", "history")
    val entitlements = listOf("basic", "movies", "sports", "kids", "premium")
    val regions = listOf("GB", "IE", "DE", "IT")
    const val NOW = 1_780_000_000L // fixed, so runs are repeatable
    const val DAY = 86_400L

    /** The data: what a backend would send as plain values. */
    fun data(items: Int = 5_000, history: Int = 300, seed: Int = 7): Map<String, Any?> {
        val random = Random(seed)
        val catalog = (0 until items).map { i ->
            val genre = genres[random.nextInt(genres.size)]
            mapOf(
                "id" to id(i),
                "title" to "Title ${i + 1}",
                "genre" to genre,
                "entitlement" to if (genre == "kids") "kids" else entitlements[random.nextInt(entitlements.size)],
                "region" to if (random.nextInt(4) == 0) regions[random.nextInt(regions.size)] else "ALL",
                "popularity" to random.nextInt(100_000),
                "released" to NOW - random.nextLong(400) * DAY,
                "kids" to (genre == "kids"),
            )
        }
        val watched = (0 until items).shuffled(random).take(history).associate { i ->
            id(i) to mapOf("progress" to random.nextInt(100) / 100.0, "at" to NOW - random.nextLong(60) * DAY)
        }
        return mapOf(
            "catalog" to mapOf("items" to catalog),
            "user" to mapOf(
                "tier" to "basic",
                "region" to "GB",
                "entitlements" to mapOf("basic" to true, "movies" to true),
                "preferences" to mapOf("genres" to mapOf("drama" to 3, "comedy" to 2)),
                "history" to watched,
            ),
            "config" to mapOf(
                "now" to NOW,
                "flags" to mapOf("upsell" to true, "kidsRail" to true),
                "experiments" to mapOf("railOrder" to "A"),
                "trendingBy" to "popularity",
            ),
        )
    }

    fun id(i: Int) = "i" + i.toString().padStart(5, '0')

    /** The content: expressions, by the route they are stored at. */
    val content: Map<String, Any?> = run {
        val entitled = filter(from("catalog.items"), all(
            exists(fromParts("user", "entitlements", item("entitlement"))),
            any(eq(item("region"), from("user.region")), eq(item("region"), "ALL")),
        ))

        // Reading history by each item's id means a route per item: as many subscriptions as there are items.
        val unwatched = filter(from("derived.entitled"), none(exists(fromParts("user", "history", item("id")))))

        // Sorted by when each was watched, which is in the history, not the item.
        val continueWatching = first(10, sortByValue(
            filter(from("derived.entitled"), lt(fromParts("user", "history", item("id"), "progress"), 0.95, default = false)),
            fromParts("user", "history", item("id"), "at"),
        ))

        val forYou = first(20, sortBy(filter(from("derived.unwatched"), exists(fromParts("user", "preferences", "genres", item("genre")))), "popularity"))
        // Config chooses what trending means: the field to sort by is a key read from the store.
        val trending = first(20, sortByValue(from("derived.entitled"), itemParts(from("config.trendingBy"))))
        val newReleases = first(20, sortBy(
            filter(from("derived.entitled"), lt(r("seconds", mapOf("from" to item("released"), "to" to from("config.now"))), 30 * DAY)),
            "released",
        ))
        val kids = first(20, filter(from("derived.entitled"), eq(item("kids"), true)))

        fun rail(id: String, title: String, visible: Any? = true) =
            obj("id" to id, "title" to title, "items" to from("derived.$id"), "visible" to visible)

        val continueRail = rail("continueWatching", "Continue watching")
        val forYouRail = rail("forYou", "For you")
        val trendingRail = rail("trending", "Trending")
        val newRail = rail("newReleases", "New")
        val kidsRail = rail("kids", "For kids", visible = from("config.flags.kidsRail"))

        // The experiment chooses an order; the screen shows the rails that are visible and not empty.
        val rails = filter(
            choose(
                eq(from("config.experiments.railOrder"), "B") to listOf(trendingRail, forYouRail, continueRail, newRail, kidsRail),
                true to listOf(continueRail, forYouRail, trendingRail, newRail, kidsRail),
            ),
            all(item("visible"), gt(count(item("items")), 0)),
        )

        val banner = choose(
            all(from("config.flags.upsell"), none(from("derived.isPremium"))) to mapOf("title" to "Go premium", "action" to "upsell"),
            true to null,
        )

        val analytics = obj(
            "tier" to from("user.tier"),
            "rails" to count(from("screens.home.rails")),
            // Inside other stored expressions' values.
            "firstRail" to from("screens.home.rails.0.id", default = "none"),
            "forYou" to count(from("derived.forYou")),
            "continueWatching" to count(from("derived.continueWatching")),
            "banner" to exists(from("screens.home.banner.title")),
        )

        mapOf(
            "derived.entitled" to entitled,
            "derived.unwatched" to unwatched,
            "derived.continueWatching" to continueWatching,
            "derived.forYou" to forYou,
            "derived.trending" to trending,
            "derived.newReleases" to newReleases,
            "derived.kids" to kids,
            "derived.isPremium" to eq(from("user.tier"), "premium"),
            "screens.home.rails" to rails,
            "screens.home.banner" to banner,
            "analytics.home" to analytics,
        )
    }

    /** What a client would watch. */
    val watched = listOf("screens.home.rails", "screens.home.banner", "analytics.home")
}
