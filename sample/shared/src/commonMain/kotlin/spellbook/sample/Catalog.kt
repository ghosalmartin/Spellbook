package spellbook.sample

import kotlin.random.Random

/**
 * The fake backend's data and the content that turns it into screens. Everything below `derived`, `screens` and
 * `analytics` is an expression stored in the store; the app only reads `screens.*` and writes `user.*` and `session.*`.
 */
object Catalog {

    val genres = listOf("drama", "comedy", "thriller", "documentary", "kids", "sport", "horror", "romance", "scifi", "crime", "music", "history")
    val entitlements = listOf("basic", "movies", "sports", "kids", "premium")
    val regions = listOf("GB", "IE", "DE", "IT")
    const val NOW = 1_780_000_000L // fixed, so the catalogue is the same every run
    const val DAY = 86_400L

    private val openers = listOf("The", "A Night of", "Return to", "Beyond", "Under", "The Last", "Inside", "After", "Notes from", "Chasing")
    private val nouns = listOf("Harbour", "Signal", "Orchard", "Frontier", "Lighthouse", "Glass City", "Winter", "Machine", "Riverbank", "Echo",
        "Kingdom", "Station", "Archive", "Comet", "Stone Wall", "Velvet Hour", "North Road", "Paper Moon", "Iron Bay", "Low Tide")

    fun id(i: Int) = "i" + i.toString().padStart(5, '0')

    /** What a backend would send, as plain values. */
    fun data(items: Int = 2_000, history: Int = 120, seed: Int = 7): Map<String, Any?> {
        val random = Random(seed)
        val catalog = (0 until items).map { i ->
            val genre = genres[random.nextInt(genres.size)]
            mapOf(
                "id" to id(i),
                "title" to "${openers[random.nextInt(openers.size)]} ${nouns[random.nextInt(nouns.size)]}" + if (random.nextInt(3) == 0) " ${random.nextInt(2, 5)}" else "",
                "genre" to genre,
                "entitlement" to if (genre == "kids") "kids" else entitlements[random.nextInt(entitlements.size)],
                "region" to if (random.nextInt(4) == 0) regions[random.nextInt(regions.size)] else "ALL",
                "popularity" to random.nextInt(100_000),
                "released" to NOW - random.nextLong(400) * DAY,
                "minutes" to random.nextInt(22, 150),
                "kids" to (genre == "kids"),
            )
        }
        val watched = (0 until items).shuffled(random).take(history).associate { i ->
            id(i) to mapOf("progress" to random.nextInt(5, 95) / 100.0, "at" to NOW - random.nextLong(60) * DAY)
        }
        return mapOf(
            "catalog" to mapOf("items" to catalog),
            "user" to mapOf(
                "name" to "Alex",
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
            "session" to mapOf("query" to "", "search" to ""),
        )
    }

    /** The content: expressions, by the route they are stored at. */
    val content: Map<String, Any?> = run {
        val entitled = filter(from("catalog.items"), all(
            exists(fromParts("user", "entitlements", item("entitlement"))),
            any(eq(item("region"), "ALL"), eq(item("region"), from("user.region"))),
        ))
        val unwatched = filter(from("derived.entitled"), none(exists(fromParts("user", "history", item("id")))))
        val continueWatching = first(10, sortByValue(
            filter(from("derived.entitled"), lt(fromParts("user", "history", item("id"), "progress"), 0.95, default = false)),
            fromParts("user", "history", item("id"), "at"),
        ))
        val forYou = first(20, sortBy(filter(from("derived.unwatched"), exists(fromParts("user", "preferences", "genres", item("genre")))), "popularity"))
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

        val rails = filter(
            choose(
                eq(from("config.experiments.railOrder"), "B") to listOf(trendingRail, forYouRail, continueRail, newRail, kidsRail),
                true to listOf(continueRail, forYouRail, trendingRail, newRail, kidsRail),
            ),
            all(item("visible"), gt(count(item("items")), 0)),
        )

        val banner = choose(
            all(from("config.flags.upsell"), none(from("derived.isPremium"))) to mapOf("title" to "Go premium", "subtitle" to "Every film, every match, no ads", "action" to "upsell"),
            true to null,
        )

        // The detail page reads inside the selected item, which is itself computed.
        val selected = at(0, filter(from("catalog.items"), eq(item("id"), from("session.selected"))))
        val detail = obj(
            "item" to from("derived.selected"),
            "entitled" to exists(fromParts("user", "entitlements", from("derived.selected.entitlement"))),
            "progress" to fromParts("user", "history", from("derived.selected.id"), "progress", default = 0),
            "more" to first(12, filter(from("derived.entitled"), all(
                eq(item("genre"), from("derived.selected.genre")),
                none(eq(item("id"), from("derived.selected.id"))),
            ))),
        )

        val search = obj(
            "query" to from("session.query", default = ""),
            "results" to first(40, filter(from("derived.entitled"), matching(item("title"), from("session.search", default = "")))),
        )

        val profile = obj(
            "name" to from("user.name"),
            "tier" to from("user.tier"),
            "premium" to from("derived.isPremium"),
            "region" to from("user.region"),
            "entitlements" to from("user.entitlements", default = emptyMap<String, Any?>()),
            "genres" to from("user.preferences.genres", default = emptyMap<String, Any?>()),
            "watching" to count(from("derived.continueWatching")),
            "available" to count(from("derived.entitled")),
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
            "derived.selected" to selected,
            "screens.home.rails" to rails,
            "screens.home.banner" to banner,
            "screens.detail" to detail,
            "screens.search" to search,
            "screens.profile" to profile,
        )
    }
}
