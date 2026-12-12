package spellbook.sample

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import spellbook.compose.Spellbook
import spellbook.compose.SpellbookProvider
import spellbook.compose.clickable
import spellbook.compose.computedAt
import spellbook.compose.inspectable
import spellbook.compose.rememberWrite
import spellbook.compose.valueAt
import spellbook.reactive.Computed

private val Ink = Color(0xFF0B0D12)
private val Panel = Color(0xFF151922)
private val Dim = Color(0xFF8A93A6)
private val Accent = Color(0xFF8AB4FF)

private val genreColours = Catalog.genres.withIndex().associate { (i, genre) -> genre to Color.hsv((i * 360f / Catalog.genres.size + 200f) % 360f, 0.55f, 0.6f) }

/**
 * The app. It starts the fake backend, then every screen is whatever the content computes: the app decides only how
 * things look, and writes what the user does to `user.*` and `session.*`. [debug] turns on the inspector: a long press
 * on a rail, card or banner shows what the store holds behind it.
 */
@Composable
fun SampleApp(debug: Boolean) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Ink, surface = Panel)) {
        Surface(Modifier.fillMaxSize(), color = Ink) {
            // The computing runs off the main thread, for as long as the app is showing.
            val work = remember { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
            DisposableEffect(work) { onDispose { work.cancel() } }
            val spellbook by produceState<Spellbook?>(null, work) { value = startSpellbook(work) }
            when (val ready = spellbook) {
                null -> Centred { CircularProgressIndicator() }
                else -> SpellbookProvider(ready, debug) { Screens() }
            }
        }
    }
}

private enum class Tab(val label: String, val glyph: String) { Home("Home", "⌂"), Search("Search", "⌕"), Profile("You", "☺") }

@Composable
private fun Screens() {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var showing by remember { mutableStateOf(false) }
    val write = rememberWrite()
    val open: (String) -> Unit = { id -> write("session.selected", id); showing = true }
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Ink,
            bottomBar = {
                NavigationBar(containerColor = Panel) {
                    for (t in Tab.entries) NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Text(t.glyph, fontSize = 20.sp) }, label = { Text(t.label) },
                    )
                }
            },
        ) { padding ->
            // The scaffold's padding already keeps clear of the system bars.
            Box(Modifier.padding(padding)) {
                when (tab) {
                    Tab.Home -> Home(open) { tab = Tab.Profile }
                    Tab.Search -> Search(open)
                    Tab.Profile -> Profile()
                }
            }
        }
        AnimatedVisibility(showing, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
            Detail(open) { showing = false; write("session.selected", null) }
        }
    }
}

@Composable
private fun Centred(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }

@Composable
private fun Problem(computed: Computed?) {
    when (computed) {
        null, is Computed.Value -> Centred { CircularProgressIndicator() }
        is Computed.Loading -> Centred { CircularProgressIndicator() }
        is Computed.Failed -> Centred { Text(computed.exception.message, color = Color(0xFFFF6B6B), modifier = Modifier.padding(24.dp)) }
    }
}

// Home.

@Composable
private fun Home(open: (String) -> Unit, upsell: () -> Unit) {
    val rails = computedAt("screens.home.rails")
    val banner = valueAt("screens.home.banner") as? Map<*, *>
    if (rails !is Computed.Value) return Problem(rails)
    LazyColumn(contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item {
            Text("Tonight", fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (banner != null) item { Banner(banner, upsell) }
        items((rails.value as? List<*>).orEmpty().map { it as Map<*, *> }, key = { it["id"].toString() }) { rail -> Rail(rail, open) }
    }
}

@Composable
private fun Banner(banner: Map<*, *>, onTap: () -> Unit) {
    Box(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(Color(0xFF6D4AFF), Color(0xFFFF7A59))), RoundedCornerShape(16.dp))
            .clickable("screens.home.banner", onTap)
            .padding(20.dp),
    ) {
        Column {
            Text(banner["title"].toString(), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(banner["subtitle"]?.toString().orEmpty(), color = Color.White.copy(alpha = 0.85f))
        }
    }
}

@Composable
private fun Rail(rail: Map<*, *>, open: (String) -> Unit) {
    val items = (rail["items"] as? List<*>).orEmpty().map { it as Map<*, *> }
    Column {
        Text(
            rail["title"].toString(), fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp).inspectable("derived.${rail["id"]}"),
        )
        Spacer(Modifier.height(8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items, key = { it["id"].toString() }) { Poster(it, Modifier.size(width = 120.dp, height = 172.dp), open) }
        }
    }
}

@Composable
private fun Poster(item: Map<*, *>, modifier: Modifier, open: (String) -> Unit) {
    val id = item["id"].toString()
    val colour = genreColours[item["genre"]] ?: Dim
    val progress = valueAt("user.history.$id.progress") as? Number
    Box(
        modifier
            .background(Brush.verticalGradient(listOf(colour, colour.copy(alpha = 0.2f))), RoundedCornerShape(10.dp))
            .clickable("catalog.items.${id.drop(1).toInt()}") { open(id) }
            .padding(10.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Text(item["genre"].toString(), fontSize = 10.sp, color = Color.White.copy(alpha = 0.75f))
            Spacer(Modifier.weight(1f))
            Text(item["title"].toString(), fontWeight = FontWeight.Bold, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (progress != null) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth().height(3.dp), color = Color.White)
            }
        }
    }
}

// Detail: what `screens.detail` computes for the item in `session.selected`.

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Detail(open: (String) -> Unit, close: () -> Unit) {
    val write = rememberWrite()
    val detail = computedAt("screens.detail")
    Surface(Modifier.fillMaxSize(), color = Ink) {
        if (detail !is Computed.Value) return@Surface Problem(detail)
        val screen = detail.value as Map<*, *>
        val item = screen["item"] as Map<*, *>
        val id = item["id"].toString()
        val colour = genreColours[item["genre"]] ?: Dim
        val entitled = screen["entitled"] == true
        val progress = (screen["progress"] as? Number)?.toDouble() ?: 0.0
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).inspectable("screens.detail")) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).background(Brush.verticalGradient(listOf(colour, Ink)))) {
                TextButton(onClick = close, modifier = Modifier.safeDrawingPadding().padding(8.dp)) { Text("✕  Close", color = Color.White) }
                Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                    Text(item["genre"].toString().uppercase(), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp, letterSpacing = 1.5.sp)
                    Text(item["title"].toString(), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("${item["minutes"]} min", color = Dim)
                    Text("♥ ${((item["popularity"] as? Number)?.toInt() ?: 0) / 1000}k", color = Dim)
                    Text(item["entitlement"].toString(), color = Dim)
                    if (item["region"] != "ALL") Text("only in ${item["region"]}", color = Dim)
                }
                if (entitled) {
                    Button(onClick = {
                        write("user.history.$id", mapOf("progress" to minOf(1.0, progress + 0.25), "at" to Catalog.NOW + 1))
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (progress > 0) "Resume · ${(progress * 100).toInt()}%" else "Play")
                    }
                    if (progress > 0) LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth())
                } else {
                    Button(
                        onClick = { write("user.entitlements.${item["entitlement"]}", true) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF7A59)),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Add ${item["entitlement"]} to watch") }
                }
                val more = (screen["more"] as? List<*>).orEmpty().map { it as Map<*, *> }
                if (more.isNotEmpty()) {
                    Text("More like this", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(more, key = { it["id"].toString() }) { Poster(it, Modifier.size(width = 110.dp, height = 158.dp), open) }
                    }
                }
            }
        }
    }
}

// Search: the query goes into `session.*`, and `screens.search` filters what the user can watch.

@Composable
private fun Search(open: (String) -> Unit) {
    val write = rememberWrite()
    val screen = valueAt("screens.search") as? Map<*, *>
    var query by remember { mutableStateOf(screen?.get("query")?.toString().orEmpty()) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                write("session.query", it)
                write("session.search", if (it.isBlank()) "" else "(?i)" + Regex.escape(it.trim()))
            },
            placeholder = { Text("Titles you can watch") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().inspectable("screens.search"),
        )
        Spacer(Modifier.height(12.dp))
        val results = (screen?.get("results") as? List<*>).orEmpty().map { it as Map<*, *> }
        Text(if (query.isBlank()) "Everything you can watch" else "${results.size} found", color = Dim, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        LazyVerticalGrid(GridCells.Adaptive(110.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(results, key = { it["id"].toString() }) { Poster(it, Modifier.aspectRatio(0.7f), open) }
        }
    }
}

// Profile: `screens.profile`, and the switches that change the user.

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun Profile() {
    val write = rememberWrite()
    val computed = computedAt("screens.profile")
    if (computed !is Computed.Value) return Problem(computed)
    val profile = computed.value as Map<*, *>
    val premium = profile["premium"] == true
    val entitlements = profile["entitlements"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
    val genres = profile["genres"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).inspectable("screens.profile"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Hi ${profile["name"]}", fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text("${if (premium) "Premium" else "Basic"} · ${profile["region"]} · ${profile["available"]} titles to watch · ${profile["watching"]} on the go", color = Dim)
        Button(onClick = {
            write("user.tier", if (premium) "basic" else "premium")
            write("user.entitlements.premium", if (premium) null else true)
        }) { Text(if (premium) "Go back to basic" else "Go premium") }

        Section("Region")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (region in Catalog.regions) FilterChip(selected = profile["region"] == region, onClick = { write("user.region", region) }, label = { Text(region) })
        }
        Section("Your packs")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (e in Catalog.entitlements) {
                val on = entitlements[e] == true
                FilterChip(selected = on, onClick = { write("user.entitlements.$e", if (on) null else true) }, label = { Text(e) })
            }
        }
        Section("Genres you like")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (g in Catalog.genres) {
                val on = genres[g] != null
                FilterChip(selected = on, onClick = { write("user.preferences.genres.$g", if (on) null else 2) }, label = { Text(g) })
            }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(text.uppercase(), color = Dim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, modifier = Modifier.padding(top = 10.dp))
}
