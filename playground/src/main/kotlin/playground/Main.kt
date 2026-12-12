package playground

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.random.Random

/**
 * `stress` (the default) pushes the stack hard and reports what it measured; `watch` streams the screens and takes
 * `set <route> <json>` commands from the keyboard; `dump <dir>` writes the data and content as JSON files.
 */
fun main(args: Array<String>) = runBlocking {
    when (args.firstOrNull() ?: "stress") {
        "stress" -> stress(items = args.getOrNull(1)?.toInt() ?: 5_000)
        "watch" -> watch()
        "dump" -> dump(File(args.getOrNull(1) ?: "content"))
        else -> println("Usage: stress [items] | watch | dump [dir]")
    }
}

private fun dump(dir: File) {
    dir.mkdirs()
    for ((key, value) in App.data()) File(dir, "$key.json").writeText(value.pretty())
    File(dir, "content.json").writeText(App.content.pretty())
    println("Wrote ${dir.listFiles()?.size} files to ${dir.absolutePath}")
}

private suspend fun watch() {
    val lab = Lab()
    lab.load()
    lab.watch()
    val printing = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
    for ((path, state) in lab.latest) printing.launch {
        state.collect { (computed, _) -> if (computed != null) println("$path → ${computed.toString().take(300)}") }
    }
    println("Watching ${lab.watched}. Type: set <route> <json>, or quit.")
    while (true) {
        val line = readlnOrNull()?.trim() ?: break
        if (line == "quit") break
        val parts = line.split(' ', limit = 3)
        if (parts.size == 3 && parts[0] == "set") {
            runCatching { lab.set(parts[1], parse(parts[2])) }.onFailure { println("! ${it.message}") }
        } else {
            println("? set <route> <json>")
        }
    }
    printing.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    lab.close()
}

private suspend fun stress(items: Int) {
    println("== Spellbook playground: $items items, ${App.content.size} stored expressions, watching ${App.watched.size} routes")
    val lab = Lab(App.data(items = items))
    val random = Random(1)

    // Cold start: load everything, start watching, and time until every screen is right.
    lab.load()
    var start = System.nanoTime()
    lab.watch()
    check(lab.converged(120_000)) { "Cold start never converged:\n${lab.differences()}" }
    report("cold start", System.nanoTime() - start)
    println("   store subscriptions: ${lab.subscriptions.get()} (peak ${lab.peakSubscriptions.get()}), values delivered: ${lab.deliveries.get()}")
    println("   emissions per route: ${lab.emissions.mapValues { it.value.get() }}")

    // Latency: a change every screen depends on, one at a time.
    val latencies = mutableListOf<Long>()
    repeat(30) { i ->
        val before = System.nanoTime()
        lab.set("user.tier", if (i % 2 == 0) "premium" else "basic")
        val arrived = lab.emittedAfter("analytics.home", before) ?: error("No update for tier change $i")
        latencies += arrived - before
        check(lab.converged()) { lab.differences() }
    }
    percentiles("tier change → analytics", latencies)

    // Dependencies switching: the experiment reorders the rails.
    latencies.clear()
    repeat(20) { i ->
        val before = System.nanoTime()
        lab.set("config.experiments.railOrder", if (i % 2 == 0) "B" else "A")
        lab.emittedAfter("screens.home.rails", before)?.let { latencies += it - before }
        check(lab.converged()) { lab.differences() }
    }
    percentiles("experiment flip → rails", latencies)

    // Storms: many changes as fast as they can be made, then time until everything is right again.
    storm(lab, "popularity storm", 1_000) { lab.set("catalog.items.${random.nextInt(items)}.popularity", random.nextInt(200_000)) }
    storm(lab, "history storm", 1_000) {
        val id = App.id(random.nextInt(items))
        lab.set("user.history.$id", mapOf("progress" to random.nextInt(100) / 100.0, "at" to App.NOW - random.nextLong(60) * App.DAY))
    }
    storm(lab, "mixed storm", 2_000) { mutate(lab, random, items) }

    println("   store subscriptions now: ${lab.subscriptions.get()} (peak ${lab.peakSubscriptions.get()}), values delivered: ${lab.deliveries.get()}")
    println("   emissions per route: ${lab.emissions.mapValues { it.value.get() }}")
    lab.close()
}

private suspend fun storm(lab: Lab, name: String, changes: Int, change: suspend () -> Unit) {
    val emitted = lab.emissions.values.sumOf { it.get() }
    val start = System.nanoTime()
    repeat(changes) { change() }
    val sent = System.nanoTime()
    check(lab.converged(120_000)) { "$name never converged:\n${lab.differences()}" }
    val done = System.nanoTime()
    println(String.format("%-34s %6d changes sent in %7.1f ms, right again after %7.1f ms; %d emissions",
        name, changes, (sent - start) / 1e6, (done - start) / 1e6, lab.emissions.values.sumOf { it.get() } - emitted))
}

/** One random change of any kind, as a user, a backend and an operator would make. */
suspend fun mutate(lab: Lab, random: Random, items: Int) {
    when (random.nextInt(11)) {
        0 -> lab.set("user.tier", if (random.nextBoolean()) "premium" else "basic")
        1 -> lab.set("user.entitlements.${App.entitlements.random(random)}", if (random.nextBoolean()) true else null)
        2 -> lab.set("user.region", App.regions.random(random))
        3 -> lab.set("user.history.${App.id(random.nextInt(items))}", mapOf("progress" to random.nextInt(100) / 100.0, "at" to App.NOW - random.nextLong(60) * App.DAY))
        4 -> lab.set("user.history.${App.id(random.nextInt(items))}", null)
        5 -> lab.set("catalog.items.${random.nextInt(items)}.popularity", random.nextInt(200_000))
        6 -> lab.set("user.preferences.genres.${App.genres.random(random)}", if (random.nextBoolean()) random.nextInt(1, 5) else null)
        7 -> lab.set("config.flags.${listOf("upsell", "kidsRail").random(random)}", random.nextBoolean())
        8 -> lab.set("config.experiments.railOrder", if (random.nextBoolean()) "A" else "B")
        9 -> lab.set("config.trendingBy", if (random.nextBoolean()) "popularity" else "released")
        else -> lab.set("catalog.items.${random.nextInt(items)}.released", App.NOW - random.nextLong(400) * App.DAY)
    }
}

private fun report(name: String, nanos: Long) = println(String.format("%-34s %9.1f ms", name, nanos / 1e6))

private fun percentiles(name: String, nanos: List<Long>) {
    if (nanos.isEmpty()) return println("$name: no samples")
    val sorted = nanos.sorted()
    fun p(q: Double) = sorted[((sorted.size - 1) * q).toInt()] / 1e6
    println(String.format("%-34s p50 %7.1f ms   p95 %7.1f ms   max %7.1f ms   (%d samples)", name, p(0.5), p(0.95), sorted.last() / 1e6, sorted.size))
}
