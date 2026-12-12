package playground.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import playground.App
import playground.Lab
import playground.from
import playground.mutate
import playground.parse
import playground.pretty
import playground.route
import spellbook.reactive.Computed
import kotlin.random.Random

/** A window onto the playground: the app's home screen as the content computes it, with the controls to change its data. */
fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Spellbook playground", state = rememberWindowState(width = 1600.dp, height = 1000.dp)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF8AB4FF), secondary = Color(0xFFFFB86B), background = Ink, surface = Panel)) {
            Surface(Modifier.fillMaxSize(), color = Ink) { Playground() }
        }
    }
}

private val Ink = Color(0xFF0E1015)
private val Panel = Color(0xFF171A21)
private val Line = Color(0xFF2A2F3A)
private val Dim = Color(0xFF8A93A6)
private val Good = Color(0xFF5BD69A)
private val Warn = Color(0xFFFFC857)
private val Bad = Color(0xFFFF6B6B)
private val Mono = FontFamily.Monospace

private val genreColours = App.genres.withIndex().associate { (i, genre) -> genre to Color.hsv((i * 360f / App.genres.size + 200f) % 360f, 0.55f, 0.55f) }

private const val ITEMS = 5_000

/** A tapped component: its route, and others that explain it, each with a label. */
private class Tap(val title: String, val route: String, val related: List<Pair<String, String>>)

/** One change and how long each watched route took to show it. */
private class Change(val label: String, val at: Long) {
    val arrived = mutableStateListOf<Pair<String, Long>>()
}

/** Everything the window shows, and the changes it makes. */
private class State(val lab: Lab) {
    var version by mutableIntStateOf(0)
    var coldStart by mutableStateOf<Long?>(null)
    val log = mutableStateListOf<Change>()
    var busy by mutableStateOf<String?>(null)

    /** The route of the component last tapped, to show what the store holds there. */
    var tapped by mutableStateOf<Tap?>(null)

    /** The stored expression the Content tab is editing. */
    var editing by mutableStateOf(App.content.keys.first())

    fun tap(title: String, route: String, vararg related: Pair<String, String>) {
        tapped = Tap(title, route, related.toList())
    }

    /** What the store holds at [path], before anything is computed: data, or an expression. */
    fun raw(path: String): Any? = model(path) ?: App.content[path]
    var result by mutableStateOf<String?>(null)
    val random = Random(System.nanoTime())

    fun model(path: String): Any? = route(path).fold(lab.model as Any?) { v, k -> (v as? Map<*, *>)?.get(k) }

    private fun record(label: String): Change {
        val change = Change(label, System.nanoTime())
        log.add(0, change)
        while (log.size > 14) log.removeAt(log.lastIndex)
        return change
    }

    suspend fun set(path: String, value: Any?) {
        record("$path = ${value.toString().take(40)}")
        lab.set(path, value)
        version++
    }

    suspend fun storm(name: String, changes: Int, change: suspend () -> Unit) {
        busy = name
        val start = System.nanoTime()
        record("$name: $changes changes")
        repeat(changes) { change() }
        val sent = System.nanoTime()
        val right = lab.converged(120_000)
        val done = System.nanoTime()
        version++
        result = if (right) "$name: $changes changes sent in ${ms(sent - start)}, right again after ${ms(done - start)}" else "$name never converged"
        busy = null
    }

    fun emitted(path: String, at: Long) {
        val latest = log.firstOrNull() ?: return
        if (at > latest.at && latest.arrived.none { it.first == path }) latest.arrived += path to (at - latest.at)
    }
}

private fun ms(nanos: Long) = if (nanos < 10_000_000) "%.2f ms".format(nanos / 1e6) else "%.0f ms".format(nanos / 1e6)

@Composable
private fun Playground() {
    val state = remember { State(Lab(App.data(items = ITEMS))) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            state.lab.load()
            val start = System.nanoTime()
            state.lab.watch()
            state.lab.converged(120_000)
            state.coldStart = System.nanoTime() - start
        }
    }
    if (state.coldStart == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(16.dp))
                Text("Loading $ITEMS items and ${App.content.size} stored expressions…", color = Dim)
            }
        }
        return
    }
    for (path in state.lab.watched) {
        val latest by state.lab.latest.getValue(path).collectAsState()
        LaunchedEffect(latest.second) { state.emitted(path, latest.second) }
    }
    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Pane(Modifier.width(330.dp)) { Controls(state) }
        Pane(Modifier.weight(1f)) { Home(state) }
        Pane(Modifier.width(470.dp)) { Inside(state) }
    }
}

@Composable
private fun Pane(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxHeight().background(Panel, RoundedCornerShape(14.dp)).border(1.dp, Line, RoundedCornerShape(14.dp)).padding(16.dp)) { content() }
}

@Composable
private fun Heading(text: String) {
    Text(text.uppercase(), color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
}

// Controls: the data, as a user, a backend and an operator would change it.

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Controls(state: State) {
    val scope = rememberCoroutineScope()
    @Suppress("UNUSED_EXPRESSION") state.version // read so that the controls follow every change
    fun set(path: String, value: Any?) = scope.launch { state.set(path, value) }

    @Composable
    fun choice(path: String, options: List<String>) = FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in options) FilterChip(selected = state.model(path) == option, onClick = { set(path, option) }, label = { Text(option) })
    }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("Data", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("Every change goes into the AnySubscripts store; the screens follow on their own.", color = Dim, fontSize = 12.sp)

        Heading("User tier"); choice("user.tier", listOf("basic", "premium"))
        Heading("Region"); choice("user.region", App.regions)
        Heading("Entitlements")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (e in App.entitlements) {
                val on = state.model("user.entitlements.$e") == true
                FilterChip(selected = on, onClick = { set("user.entitlements.$e", if (on) null else true) }, label = { Text(e) })
            }
        }
        Heading("Favourite genres")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (g in App.genres) {
                val on = state.model("user.preferences.genres.$g") != null
                FilterChip(selected = on, onClick = { set("user.preferences.genres.$g", if (on) null else 2) }, label = { Text(g) })
            }
        }
        Heading("Config")
        for (flag in listOf("upsell", "kidsRail")) Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = state.model("config.flags.$flag") == true, onCheckedChange = { set("config.flags.$flag", it) })
            Spacer(Modifier.width(10.dp)); Text("flags.$flag")
        }
        Heading("Rail order experiment"); choice("config.experiments.railOrder", listOf("A", "B"))
        Heading("Trending by"); choice("config.trendingBy", listOf("popularity", "released"))

        HorizontalDivider(Modifier.padding(vertical = 16.dp), color = Line)
        Text("Chaos", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        val busy = state.busy
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(enabled = busy == null, onClick = { scope.launch { state.storm("random change", 1) { mutate(state.lab, state.random, ITEMS) } } }) { Text("1 random") }
            Button(enabled = busy == null, onClick = { scope.launch { state.storm("mixed storm", 2_000) { mutate(state.lab, state.random, ITEMS) } } }) { Text("Storm ×2000") }
        }
        OutlinedButton(enabled = busy == null, modifier = Modifier.padding(top = 8.dp), onClick = {
            scope.launch {
                state.storm("popularity storm", 1_000) {
                    state.lab.set("catalog.items.${state.random.nextInt(ITEMS)}.popularity", state.random.nextInt(200_000))
                }
            }
        }) { Text("Popularity storm ×1000") }
        if (busy != null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        state.result?.let { Text(it, color = Good, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }

        var running by remember { mutableStateOf(false) }
        var rate by remember { mutableStateOf(20f) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            Switch(checked = running, onCheckedChange = { running = it })
            Spacer(Modifier.width(10.dp)); Text("Continuous: ${rate.toInt()} changes/s")
        }
        Slider(value = rate, onValueChange = { rate = it }, valueRange = 1f..500f)
        LaunchedEffect(running, rate.toInt()) {
            while (running) {
                mutate(state.lab, state.random, ITEMS)
                state.version++
                delay((1000 / rate).toLong().coerceAtLeast(1))
            }
        }
    }
}

// The home screen, as the content computes it.

@Composable
private fun Home(state: State) {
    val rails by state.lab.latest.getValue("screens.home.rails").collectAsState()
    val banner by state.lab.latest.getValue("screens.home.banner").collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Home", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            Text("screens.home.rails · screens.home.banner", color = Dim, fontFamily = Mono, fontSize = 12.sp)
        }
        Text("Built entirely by expressions stored in the store, several layers above the data.", color = Dim, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        when (val b = banner.first) {
            is Computed.Value -> (b.value as? Map<*, *>)?.let { Banner(it, banner.second) { state.tap("Banner", "screens.home.banner", "whether the user is premium" to "derived.isPremium", "the flag" to "config.flags.upsell") } }
            else -> Status(b)
        }
        when (val r = rails.first) {
            is Computed.Value -> for (rail in r.value as? List<*> ?: emptyList<Any?>()) Rail(state, rail as Map<*, *>)
            else -> Status(r)
        }
    }
}

@Composable
private fun Status(computed: Computed?) {
    val (text, colour) = when (computed) {
        null -> "Waiting…" to Dim
        is Computed.Loading -> "Loading: ${computed.exception.message}" to Warn
        is Computed.Failed -> "Failed: ${computed.exception.message}" to Bad
        is Computed.Value -> "" to Dim
    }
    Text(text, color = colour, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.padding(8.dp))
}

/** A border that flashes whenever [key] changes, to show what an update touched. */
@Composable
private fun flash(key: Any?): Float {
    val glow = remember { Animatable(0f) }
    LaunchedEffect(key) {
        glow.snapTo(1f)
        glow.animateTo(0f, tween(900))
    }
    return glow.value
}

@Composable
private fun Banner(banner: Map<*, *>, key: Any?, onTap: () -> Unit) {
    val glow = flash(banner)
    Box(
        Modifier.fillMaxWidth().padding(bottom = 16.dp)
            .clickable(onClick = onTap)
            .background(Brush.horizontalGradient(listOf(Color(0xFF6D4AFF), Color(0xFFFF7A59))), RoundedCornerShape(12.dp))
            .border(2.dp, Color.White.copy(alpha = glow), RoundedCornerShape(12.dp))
            .padding(20.dp),
    ) {
        Column {
            Text(banner["title"].toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("action: ${banner["action"]}", color = Color.White.copy(alpha = 0.8f), fontFamily = Mono, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Rail(state: State, rail: Map<*, *>) {
    val items = rail["items"] as? List<*> ?: emptyList<Any?>()
    val glow = flash(items)
    Column(
        Modifier.fillMaxWidth().padding(bottom = 14.dp)
            .border(1.dp, Color(0xFF8AB4FF).copy(alpha = glow), RoundedCornerShape(10.dp))
            .padding(6.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.clickable {
            state.tap("Rail: ${rail["title"]}", "derived.${rail["id"]}", "where the rails are put together" to "screens.home.rails", "what it filters" to "derived.entitled")
        }) {
            Text(rail["title"].toString(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text("derived.${rail["id"]} · ${items.size}", color = Dim, fontFamily = Mono, fontSize = 11.sp)
        }
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { (it as Map<*, *>)["id"].toString() }) { Card(state, it as Map<*, *>) }
        }
    }
}

@Composable
private fun Card(state: State, item: Map<*, *>) {
    val genre = item["genre"].toString()
    val colour = genreColours[genre] ?: Dim
    val progress = (state.model("user.history.${item["id"]}") as? Map<*, *>)?.get("progress") as? Number
    val id = item["id"].toString()
    Box(
        Modifier.size(width = 128.dp, height = 168.dp)
            .clickable { state.tap(item["title"].toString(), "catalog.items.${id.drop(1).toInt()}", "the user's history of it" to "user.history.$id") }
            .background(Brush.verticalGradient(listOf(colour, colour.copy(alpha = 0.25f))), RoundedCornerShape(8.dp))
            .padding(8.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Text(genre, fontSize = 10.sp, color = Color.White.copy(alpha = 0.75f))
            Spacer(Modifier.weight(1f))
            Text(item["title"].toString(), fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("♥ %.1fk".format(((item["popularity"] as? Number)?.toDouble() ?: 0.0) / 1000), fontSize = 11.sp, color = Color.White.copy(alpha = 0.85f))
            Text(item["entitlement"].toString() + if (item["region"] != "ALL") " · ${item["region"]}" else "", fontSize = 10.sp, color = Color.White.copy(alpha = 0.6f))
            if (progress != null) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth().height(3.dp), color = Color.White)
            }
        }
    }
}

// Inside: what the stack is doing.

@Composable
private fun Inside(state: State) {
    var tab by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.tapped) { if (state.tapped != null) tab = 2 }
    Column(Modifier.fillMaxSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((i, name) in listOf("Live", "Content", "Tapped").withIndex()) {
                FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(name) })
            }
        }
        when (tab) {
            0 -> Live(state)
            1 -> Content(state)
            else -> Tapped(state) { route -> state.editing = route; tab = 1 }
        }
    }
}

@Composable
private fun Live(state: State) {
    val lab = state.lab
    var subscriptions by remember { mutableIntStateOf(0) }
    var peak by remember { mutableIntStateOf(0) }
    var deliveries by remember { mutableStateOf(0L) }
    var oracle by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            subscriptions = lab.subscriptions.get()
            peak = lab.peakSubscriptions.get()
            deliveries = lab.deliveries.get()
            oracle = withContext(Dispatchers.Default) { lab.differences().isEmpty() }
            delay(250)
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Heading("Oracle")
        val (text, colour) = when (oracle) {
            true -> "✓ Every screen matches the plain-Kotlin oracle" to Good
            false -> "… catching up with the latest changes" to Warn
            null -> "checking…" to Dim
        }
        Text(text, color = colour, fontWeight = FontWeight.SemiBold)

        Heading("Store")
        Metric("cold start", ms(state.coldStart ?: 0))
        Metric("store subscriptions", "$subscriptions (peak $peak)")
        Metric("values delivered", "%,d".format(deliveries))
        for (path in lab.watched) Metric("emissions · $path", lab.emissions.getValue(path).get().toString())

        Heading("Changes · time until each screen showed them")
        for (change in state.log) {
            Column(Modifier.padding(vertical = 3.dp)) {
                Text(change.label, fontFamily = Mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (change.arrived.isEmpty()) "no screen changed" else change.arrived.joinToString("   ") { (path, nanos) -> "${path.substringAfterLast('.')} ${ms(nanos)}" },
                    color = if (change.arrived.isEmpty()) Dim else Good, fontFamily = Mono, fontSize = 11.sp,
                )
            }
        }

        Heading("Shared stored values")
        for (path in App.content.keys.filter { it.startsWith("derived.") }) Derived(state, path)

        Heading("analytics.home")
        val analytics by lab.latest.getValue("analytics.home").collectAsState()
        val value = (analytics.first as? Computed.Value)?.value
        Text(value.pretty(), fontFamily = Mono, fontSize = 12.sp, color = Color(0xFFCFD6E4), modifier = Modifier.clickable { state.tap("Analytics", "analytics.home") }.border(flash(value).let { 1.dp }, Color(0xFF8AB4FF).copy(alpha = flash(value)), RoundedCornerShape(6.dp)).padding(8.dp))
    }
}

@Composable
private fun Metric(name: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(name, color = Dim, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, fontFamily = Mono, fontSize = 13.sp)
    }
}

/** A stored value, read through the same shared graph: watching it costs nothing extra. */
@Composable
private fun Derived(state: State, path: String) {
    var computed by remember { mutableStateOf<Computed?>(null) }
    var count by remember { mutableIntStateOf(0) }
    LaunchedEffect(path) {
        state.lab.reactive.stream(from(path)).collect { computed = it; count++ }
    }
    val glow = flash(count)
    val summary = when (val c = computed) {
        is Computed.Value -> (c.value as? List<*>)?.let { "${it.size} items" } ?: c.value.toString()
        is Computed.Loading -> "loading"
        is Computed.Failed -> "failed: ${c.exception.message}"
        null -> "…"
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable { state.tap(path, path) }.background(Color(0xFF8AB4FF).copy(alpha = 0.18f * glow), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(path, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(summary, fontFamily = Mono, fontSize = 12.sp, color = if (computed is Computed.Failed) Bad else Color(0xFFCFD6E4))
        Text("  ×$count", fontFamily = Mono, fontSize = 11.sp, color = Dim)
    }
}

// Content: the expressions themselves, editable live.

@Composable
private fun Content(state: State) {
    val scope = rememberCoroutineScope()
    var selected by remember(state.editing) { mutableStateOf(state.editing) }
    var text by remember(selected) { mutableStateOf((state.model(selected) ?: App.content[selected]).pretty()) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        Heading("Stored expressions")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (path in App.content.keys) FilterChip(selected = path == selected, onClick = { selected = path; error = null }, label = { Text(path, fontSize = 11.sp) })
        }
        Text("Edit and apply: the new expression goes into the store, and everything that reads it follows.", color = Dim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 8.dp))
        OutlinedTextField(
            value = text, onValueChange = { text = it },
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono, fontSize = 12.sp),
            modifier = Modifier.fillMaxWidth().weight(1f),
        )
        error?.let { Text(it, color = Bad, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(onClick = {
                val parsed = runCatching { parse(text) }
                parsed.onFailure { error = "Not JSON: ${it.message}" }
                parsed.onSuccess { value -> error = null; scope.launch { state.set(selected, value) } }
            }) { Text("Apply") }
            OutlinedButton(onClick = {
                val original = App.content[selected]
                text = original.pretty(); error = null
                scope.launch { state.set(selected, original) }
            }) { Text("Restore original") }
        }
    }
}

// Tapped: what the store holds behind a component, before anything is computed.

@Composable
private fun Tapped(state: State, edit: (String) -> Unit) {
    val tap = state.tapped
    if (tap == null) {
        Text("Tap a banner, a rail's title, a card, the analytics or a shared value to see what the store holds behind it.", color = Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp))
        return
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(tap.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))
        Stored(state, tap.route, edit)
        for ((label, route) in tap.related) {
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = Line)
            Text(label, color = Dim, fontSize = 12.sp)
            Stored(state, route, edit)
        }
    }
}

/** The raw value at [route] and, when it is an expression, what it computes to now. */
@Composable
private fun Stored(state: State, route: String, edit: (String) -> Unit) {
    @Suppress("UNUSED_EXPRESSION") state.version // follows every change
    val raw = state.raw(route)
    val expression = raw is Map<*, *> && "{returns}" in raw
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(route, fontFamily = Mono, fontSize = 13.sp, color = Color(0xFF8AB4FF), modifier = Modifier.weight(1f))
        if (route in App.content) OutlinedButton(onClick = { edit(route) }) { Text("Edit") }
    }
    Heading(if (expression) "In the store: an expression" else "In the store")
    Code(raw?.pretty() ?: "nothing")
    if (expression) {
        var computed by remember(route) { mutableStateOf<Computed?>(null) }
        LaunchedEffect(route) { state.lab.reactive.stream(from(route)).collect { computed = it } }
        Heading("Computes to, live")
        Code(when (val c = computed) {
            is Computed.Value -> c.value.pretty().let { if (it.length > 3_000) it.take(3_000) + "\n…" else it }
            is Computed.Loading -> "loading: ${c.exception.message}"
            is Computed.Failed -> "failed: ${c.exception.message}"
            null -> "…"
        }, flash(computed))
    }
}

@Composable
private fun Code(text: String, glow: Float = 0f) {
    Text(
        text, fontFamily = Mono, fontSize = 12.sp, color = Color(0xFFCFD6E4),
        modifier = Modifier.fillMaxWidth().background(Ink, RoundedCornerShape(6.dp))
            .border(1.dp, Color(0xFF8AB4FF).copy(alpha = glow), RoundedCornerShape(6.dp)).padding(10.dp),
    )
}
