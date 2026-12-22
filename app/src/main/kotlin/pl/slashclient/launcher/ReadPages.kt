package pl.slashclient.launcher

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pictures from the internet, the last ones kept in memory: a list scrolled back shows them at once. */
internal object Pictures {
    private val kept = object : LruCache<String, ImageBitmap>(24 shl 20) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun kept(url: String): ImageBitmap? = kept.get(url)

    fun load(url: String): ImageBitmap? = kept(url) ?: decode(WebText.bytes(url, 8 shl 20))?.also { kept.put(url, it) }

    /** Not bigger than a phone's screen needs. */
    fun decode(data: ByteArray): ImageBitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        o.inJustDecodeBounds = false
        o.inSampleSize = 1
        while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > 1600) o.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(data, 0, data.size, o)?.asImageBitmap()
    }
}

@Composable
private fun picture(url: String): ImageBitmap? {
    val p by produceState(Pictures.kept(url), url) {
        value = Pictures.kept(url)
        if (value == null && url.isNotEmpty()) value = withContext(Dispatchers.IO) {
            try {
                Pictures.load(url)
            } catch (e: IOException) {
                null
            }
        }
    }
    return p
}

/** A picture from the internet; an empty place without one. `alt` is read out loud. */
@Composable
internal fun Shot(url: String, modifier: Modifier, alt: String? = null) {
    val p = picture(url)
    // the game's small pictures stay sharp squares
    if (p != null) Image(p, alt?.ifEmpty { null }, modifier, filterQuality = if (p.width <= 64) FilterQuality.None else FilterQuality.Low)
    else Box(modifier.glass(4.dp, Well))
}

/** A page with a long list, drawn as it scrolls. */
@Composable
internal fun MainActivity.Rows(title: String, state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) =
    LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp), state, PaddingValues(top = 22.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { PageTitle(title) }
        content()
    }

@Composable
internal fun <T> MainActivity.Chips(options: List<Pair<T, String>>, chosen: T, pick: (T) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
    for ((value, label) in options) {
        val on = value == chosen
        Text(
            label, color = if (on) Ink else Muted, fontWeight = FontWeight.Bold,
            modifier = Modifier.glass(24.dp, if (on) look.accent.copy(alpha = .25f) else Glass, if (on) look.accent.copy(alpha = .6f) else GlassEdge)
                .clickable(role = Role.RadioButton) { pick(value) }.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

/** What is being read; it keeps its place, so going back returns to it. */
private class Reading(val title: String, val wiki: Wiki?, val anchor: String?, val load: () -> WikiPage) {
    var page by mutableStateOf<WikiPage?>(null)
    var trouble by mutableStateOf<String?>(null)
    val place = LazyListState()
    val tables = HashMap<Article.Table, ScrollState>()
}

private enum class Part { MINECRAFT, OURS, WIKI }

@Composable
internal fun MainActivity.ReadPage() {
    val opened = remember { mutableStateListOf<Reading>() }
    var chosen by remember { mutableStateOf<Pair<Part, Wiki?>>(Part.MINECRAFT to null) }
    // an older server has no changelog or wiki, or its owner switched them off
    var ours by remember { mutableStateOf<Pair<List<Release>, Boolean>?>(null) }
    var noOurs by remember { mutableStateOf(false) }
    var noWiki by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round) {
        withContext(Dispatchers.IO) {
            try { ours = News.ours(cacheDir, null) } catch (e: NotThere) { noOurs = true } catch (e: IOException) { }
            try { Wiki.SLASHCLIENT.contents(cacheDir) } catch (e: NotThere) { noWiki = true } catch (e: IOException) { }
        }
    }
    val lists = remember { HashMap<Pair<Part, Wiki?>, LazyListState>() }
    val queries = remember { mutableStateOf(emptyMap<Wiki, String>()) }
    opened.lastOrNull()?.let { r ->
        BackHandler { opened.removeAt(opened.lastIndex) }
        ReadingPage(r) { page, anchor -> r.wiki?.let { w -> opened.add(reading(w, page, page, anchor)) } }
        return
    }
    val parts = listOfNotNull(Part.MINECRAFT to null, (Part.OURS to null).takeIf { !noOurs }) + Wiki.all().filter { it != Wiki.SLASHCLIENT || !noWiki }.map { Part.WIKI to it }
    if (chosen !in parts) chosen = parts[0]
    val (part, wiki) = chosen
    val chips = @Composable {
        Chips(parts.map { p -> p to when (p.first) { Part.MINECRAFT -> t("Nowości: Minecraft", "News: Minecraft"); Part.OURS -> t("Nowości: SlashClient", "News: SlashClient"); Part.WIKI -> "Wiki: ${p.second!!.title}" } }, chosen) { chosen = it }
    }
    val state = lists.getOrPut(chosen) { LazyListState() }
    when (part) {
        Part.MINECRAFT -> MinecraftNews(state, chips) { opened.add(it) }
        Part.OURS -> OurNews(state, chips, ours, { round++ }, { ours = it }) { opened.add(it) }
        Part.WIKI -> WikiList(wiki!!, state, chips, queries.value[wiki].orEmpty(), { queries.value += wiki to it }) { h -> opened.add(reading(wiki, h.title, h.page, h.anchor)) }
    }
}

private fun MainActivity.reading(w: Wiki, title: String, page: String, anchor: String?) = Reading(title, w, anchor) { w.article(cacheDir, page) }

private val offline get() = t("Nie udało się wczytać. Sprawdź internet.", "This could not be loaded. Check your connection.")

@Composable
private fun MainActivity.MinecraftNews(state: LazyListState, chips: @Composable () -> Unit, open: (Reading) -> Unit) {
    var all by remember { mutableStateOf<List<Story>?>(null) }
    var trouble by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    var kind by remember { mutableIntStateOf(0) }
    LaunchedEffect(round) {
        trouble = false
        try { all = withContext(Dispatchers.IO) { News.minecraft(cacheDir) } } catch (e: IOException) { trouble = true }
    }
    Rows(t("Nowości i wiki", "News and wiki"), state) {
        item { chips() }
        item { Chips(listOf(0 to t("Wszystkie", "All"), 1 to t("Wydania", "Releases"), 2 to t("Testowe", "Snapshots")), kind) { kind = it } }
        if (trouble) item { Item(Icon.UNDO, t("Spróbuj jeszcze raz", "Try again"), offline) { round++ } }
        else if (all == null) item { Text(t("Wczytuję…", "Loading…"), color = Muted) }
        items(all.orEmpty().filter { kind == 0 || it.release == (kind == 1) }) { s ->
            Row(
                Modifier.fillMaxWidth().glass().clickable(role = Role.Button, enabled = s.path != null) { open(Reading(s.title, null, null) { WikiPage(s.title, "", News.article(cacheDir, s)) }) }.padding(14.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                Shot(s.picture.orEmpty(), Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)))
                Column(Modifier.weight(1f)) {
                    Text(s.title, fontWeight = FontWeight.Bold)
                    Text(day(s.date), color = Muted, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun MainActivity.OurNews(state: LazyListState, chips: @Composable () -> Unit, list: Pair<List<Release>, Boolean>?, again: () -> Unit, more: (Pair<List<Release>, Boolean>) -> Unit, open: (Reading) -> Unit) = Rows(t("Nowości i wiki", "News and wiki"), state) {
    item { chips() }
    item { Text(t("Zmiany w launcherze na komputer i w modzie SlashClient.", "Changes in the launcher for computers and in the SlashClient mod."), color = Muted, fontSize = 13.sp) }
    if (list == null) item { Item(Icon.UNDO, t("Spróbuj jeszcze raz", "Try again"), t("Wczytuję… Jeśli to trwa długo, sprawdź internet.", "Loading… If it takes long, check your connection.")) { again() } }
    items(list?.first.orEmpty()) { r ->
        Column(
            Modifier.fillMaxWidth().glass().clickable(role = Role.Button) {
                open(Reading("SlashClient ${r.version}", null, null) { WikiPage("SlashClient ${r.version}", "https://slashclient.pl/" + t("zmiany", "changelog") + "#${r.version}", News.notes(r)) })
            }.padding(14.dp),
        ) {
            Text("SlashClient ${r.version}", fontWeight = FontWeight.Bold)
            if (r.title.isNotEmpty()) Text(r.title, color = look.light, fontSize = 14.sp)
            Text(day(r.date), color = Muted, fontSize = 13.sp)
        }
    }
    if (list != null && list.second && list.first.isNotEmpty()) item {
        Item(Icon.DOWN, t("Pokaż starsze", "Show older"), "") {
            work(null, always = true) {
                val (older, left) = News.ours(cacheDir, list.first.last().version)
                more((list.first + older).distinctBy { it.version } to left)
            }
        }
    }
}

@Composable
private fun MainActivity.WikiList(wiki: Wiki, state: LazyListState, chips: @Composable () -> Unit, query: String, ask: (String) -> Unit, open: (Hit) -> Unit) {
    var list by remember(wiki) { mutableStateOf<List<Pair<String, List<Hit>>>?>(null) }
    var trouble by remember(wiki) { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(wiki, query, round) {
        trouble = false
        if (query.isNotBlank()) delay(400) // still typing
        try {
            list = withContext(Dispatchers.IO) { if (query.isBlank()) wiki.contents(cacheDir) else listOf("" to wiki.search(cacheDir, query)) }
        } catch (e: IOException) {
            trouble = true
        }
    }
    Rows(t("Nowości i wiki", "News and wiki"), state) {
        item { chips() }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(query, t("Szukaj w wiki", "Search the wiki")) { ask(it) }
                val from = when (wiki) { Wiki.POLISH -> "minecraft.fandom.com/pl"; Wiki.ENGLISH -> "minecraft.wiki"; else -> null }
                if (from != null) Text(t("Treści z $from, licencja CC BY-NC-SA 3.0.", "Content from $from, licence CC BY-NC-SA 3.0."), color = Muted, fontSize = 12.sp)
                if (trouble) Item(Icon.UNDO, t("Spróbuj jeszcze raz", "Try again"), offline) { round++ }
                else if (list == null) Text(t("Wczytuję…", "Loading…"), color = Muted)
                else if (list!!.all { it.second.isEmpty() }) Text(if (wiki == Wiki.SKYUP && query.trim().length < 3) t("Wpisz co najmniej 3 litery.", "Type at least 3 letters.") else t("Nic nie znaleziono.", "Nothing found."), color = Muted)
            }
        }
        for ((group, hits) in list.orEmpty()) {
            if (group.isNotEmpty()) item { Text(group, Modifier.padding(top = 8.dp).semantics { heading() }, fontWeight = FontWeight.Bold, fontSize = 17.sp) }
            items(hits) { h ->
                Row(Modifier.fillMaxWidth().glass().clickable(role = Role.Button) { open(h) }.padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    h.picture?.let { Shot(it, Modifier.size(40.dp)) }
                    Column(Modifier.weight(1f)) {
                        Text(h.title, fontWeight = FontWeight.Bold)
                        if (h.text.isNotEmpty()) Text(h.text, color = Muted, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun MainActivity.ReadingPage(r: Reading, article: (String, String?) -> Unit) {
    var round by remember(r) { mutableIntStateOf(0) }
    var contents by remember(r) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    /** Above the first block: the title and the tools. */
    val above = 2
    fun spot(p: WikiPage, anchor: String) = p.blocks.indexOfFirst { it is Article.Head && it.anchor == anchor }
    LaunchedEffect(r, round) {
        if (r.page != null) return@LaunchedEffect
        r.trouble = null
        try {
            val p = withContext(Dispatchers.IO) { r.load() }
            r.page = p
            val i = r.anchor?.let { spot(p, it) } ?: -1
            if (i >= 0) {
                delay(50) // once the list has them
                r.place.scrollToItem(i + above)
            }
        } catch (e: NotThere) {
            r.trouble = t("Nie ma takiej strony.", "There is no such page.")
        } catch (e: IOException) {
            r.trouble = offline
        }
    }
    val page = r.page
    val go = { link: Article.Link ->
        val i = if (link.page == null && link.anchor != null && page != null) spot(page, link.anchor) else -1
        when {
            i >= 0 -> scope.launch { r.place.scrollToItem(i + above) }
            link.page != null -> article(link.page, link.anchor)
            link.url != null -> open(link.url)
        }
        Unit
    }
    Rows(page?.title ?: r.title, r.place) {
        item {
            r.trouble?.let { Item(Icon.UNDO, t("Spróbuj jeszcze raz", "Try again"), it) { round++ } } ?: if (page == null) Text(t("Wczytuję…", "Loading…"), color = Muted) else Row {
                val heads = page.blocks.withIndex().filter { (_, b) -> b is Article.Head && b.level <= 3 }
                if (heads.size > 2) Box {
                    Tool(Icon.LIST, t("Spis treści", "Contents"), look.light) { contents = true }
                    DropdownMenu(contents, { contents = false }, containerColor = Panel) {
                        for ((i, b) in heads) DropdownMenuItem({ Text((b as Article.Head).text, color = if (b.level < 3) Ink else Muted) }, { contents = false; scope.launch { r.place.scrollToItem(i + above) } })
                    }
                }
                if (page.url.isNotEmpty()) Tool(Icon.WEB, t("Otwórz w przeglądarce", "Open in the browser"), look.light) { open(page.url) }
            }
        }
        items(page?.blocks.orEmpty()) { b ->
            when (b) {
                is Article.Head -> Text(b.text, Modifier.padding(top = 10.dp).semantics { heading() }, fontWeight = FontWeight.Bold, fontSize = if (b.level <= 2) 21.sp else if (b.level == 3) 18.sp else 16.sp)
                is Article.Para -> if (b.depth == 0) Rich(b.spans, 15.sp, Modifier, go) else Row(Modifier.padding(start = (12 * (b.depth - 1)).dp), Arrangement.spacedBy(8.dp)) {
                    Text(b.mark, Modifier.widthIn(min = 14.dp), color = look.light, fontSize = 15.sp)
                    Rich(b.spans, 15.sp, Modifier.weight(1f), go)
                }
                is Article.Shot -> {
                    val p = b.pic
                    val loaded = picture(p.url)
                    val shape = if (p.w > 0 && p.h > 0) p.w.toFloat() / p.h else if (loaded != null) loaded.width.toFloat() / loaded.height else 16 / 9f
                    Shot(p.url, Modifier.widthIn(max = (if (p.w > 0) p.w else 720).dp).fillMaxWidth().aspectRatio(shape), p.alt)
                }
                is Article.Row -> Row(Modifier.horizontalScroll(r.tables.getOrPut(b.table) { ScrollState(0) }).glass(6.dp, Well), verticalAlignment = Alignment.CenterVertically) {
                    var col = 0
                    for (c in b.cells) {
                        val wide = b.table.widths.slice(col until col + c.cols).sum()
                        col += c.cols
                        Box(Modifier.width(wide.dp).padding(horizontal = 8.dp, vertical = 6.dp)) { Rich(c.spans, 13.sp, Modifier, go) }
                    }
                }
            }
        }
    }
}

/** Text with its bold parts, links and small pictures. */
@Composable
private fun MainActivity.Rich(spans: List<Article.Span>, size: TextUnit, modifier: Modifier, go: (Article.Link) -> Unit) {
    val density = LocalDensity.current
    val blue = look.light
    val pictures = HashMap<String, InlineTextContent>()
    val text = buildAnnotatedString {
        spans.forEachIndexed { i, s ->
            val put = {
                val p = s.pic
                if (p != null) {
                    val (w, h) = Article.inline(p)
                    pictures["$i"] = InlineTextContent(with(density) { Placeholder(w.dp.toSp(), h.dp.toSp(), PlaceholderVerticalAlign.Center) }) { Shot(p.url, Modifier.size(w.dp, h.dp), p.alt) }
                    appendInlineContent("$i", p.alt.ifEmpty { " " })
                } else withStyle(
                    SpanStyle(
                        fontWeight = if (s.bold) FontWeight.Bold else null, fontStyle = if (s.italic) FontStyle.Italic else null, textDecoration = if (s.struck) TextDecoration.LineThrough else null,
                        fontFamily = if (s.code) FontFamily.Monospace else null, background = if (s.code) Color.White.copy(alpha = .08f) else Color.Unspecified,
                    ),
                ) { append(s.text) }
            }
            if (s.link != null) withLink(LinkAnnotation.Clickable("$i", TextLinkStyles(SpanStyle(color = blue))) { go(s.link) }) { put() } else put()
        }
    }
    Text(text, modifier, fontSize = size, lineHeight = size * 1.45f, inlineContent = pictures)
}
