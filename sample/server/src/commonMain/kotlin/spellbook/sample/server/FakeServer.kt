package spellbook.sample.server

import anysubscripts.Route
import anysubscripts.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import spellbook.compose.Analytics
import spellbook.compose.Spellbook
import spellbook.compose.parseJson
import spellbook.compose.route
import spellbook.reactive.Reactive
import spellbook.reactive.Source
import kotlin.random.Random

/**
 * Fills an AnySubscripts store as a server would: the data, made up here, and the content, the JSON in ../content,
 * one file per route. Only the content's routes may hold expressions; data from users and backends is only ever data.
 */
suspend fun startFakeServer(scope: CoroutineScope): Spellbook {
    val store = Store(Dispatchers.Default)
    for ((key, value) in FakeData.make()) store.set(Route(key), value)
    for ((path, json) in content) store.set(Route(*route(path).toTypedArray()), parseJson(json))
    val source = Source { route -> flow { emitAll(store.stream(Route(*route.toTypedArray()))) } }
    val reactive = Reactive(source, expressionsAt = { it.firstOrNull() in setOf("derived", "ux") }, scope = scope)
    return Spellbook(reactive, source::stream, write = { route, value -> store.set(Route(*route.toTypedArray()), value) }, analytics = FakeAnalytics(store, scope))
}

/**
 * Where tracked events go, standing in for an analytics backend: printed, and kept in the store at `analytics.events`,
 * the latest [keep] of them, newest first, with the count of all at `analytics.count`, for the inspector and the
 * overlay to show.
 */
class FakeAnalytics(private val store: Store, private val scope: CoroutineScope, private val keep: Int = 50) : Analytics {
    private val events = Channel<Map<String, Any?>>(Channel.UNLIMITED)
    private val recent = ArrayDeque<Map<String, Any?>>()
    private var count = 0

    init {
        scope.launch {
            for (event in events) {
                recent.addFirst(event)
                while (recent.size > keep) recent.removeLast()
                count++
                store.set(Route("analytics"), mapOf("events" to recent.toList(), "count" to count))
            }
        }
    }

    override fun track(event: String, properties: Map<String, Any?>) {
        println("analytics: $event $properties")
        events.trySend(mapOf("event" to event) + properties)
    }
}

/** What a backend would send: a catalogue, a user, config and the session, as plain values. Made up, the same every run. */
object FakeData {
    private val genres = listOf("drama", "comedy", "thriller", "documentary", "kids", "sport", "horror", "romance", "scifi", "crime", "music", "history")
    private val packs = listOf("basic", "movies", "sports", "kids", "premium")
    private val regions = listOf("GB", "IE", "DE", "IT")
    private const val NOW = 1_780_000_000L
    private const val DAY = 86_400L
    private val openers = listOf("The", "A Night of", "Return to", "Beyond", "Under", "The Last", "Inside", "After", "Notes from", "Chasing")
    private val nouns = listOf("Harbour", "Signal", "Orchard", "Frontier", "Lighthouse", "Glass City", "Winter", "Machine", "Riverbank", "Echo",
        "Kingdom", "Station", "Archive", "Comet", "Stone Wall", "Velvet Hour", "North Road", "Paper Moon", "Iron Bay", "Low Tide")

    private fun id(i: Int) = "i" + i.toString().padStart(5, '0')

    fun make(items: Int = 2_000, history: Int = 120, seed: Int = 7): Map<String, Any?> {
        val random = Random(seed)
        val catalog = (0 until items).map { i ->
            val genre = genres[random.nextInt(genres.size)]
            mapOf(
                "id" to id(i),
                "title" to "${openers[random.nextInt(openers.size)]} ${nouns[random.nextInt(nouns.size)]}" + if (random.nextInt(3) == 0) " ${random.nextInt(2, 5)}" else "",
                "genre" to genre,
                "entitlement" to if (genre == "kids") "kids" else packs[random.nextInt(packs.size)],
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
                "regions" to regions,
                "packs" to packs,
                "genres" to genres,
            ),
            "session" to mapOf("tab" to "home", "screen" to "home", "stack" to emptyList<String>(), "query" to ""),
        )
    }
}
