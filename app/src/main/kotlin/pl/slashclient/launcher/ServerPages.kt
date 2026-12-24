package pl.slashclient.launcher

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** What a server answered; without a status it did not. */
private class Live(val status: Status?, val icon: ImageBitmap?) {
    val at = System.currentTimeMillis()
}

private object Lives {
    val all = mutableStateMapOf<String, Live>()
    /** A few at a time, so a long list does not choke a phone's connection. */
    val turn = Semaphore(6)
}

/** The server's answer, asked for when it comes on screen and again after a minute. */
@Composable
private fun MainActivity.live(ip: String, round: Int): Live? {
    LaunchedEffect(ip, round) {
        if (System.currentTimeMillis() - (Lives.all[ip]?.at ?: 0) < 60_000) return@LaunchedEffect
        delay(400) // the list may be just rushing by
        Lives.turn.withPermit {
            Lives.all[ip] = withContext(Dispatchers.IO) {
                try {
                    Status.of(ip, Dns.servers(this@live)).let { Live(it, it.icon?.let(Pictures::decode)) }
                } catch (e: IOException) {
                    Live(null, null)
                }
            }
        }
    }
    return Lives.all[ip]
}

private fun words(motd: List<Status.Words>, lines: Int) = buildAnnotatedString {
    for (w in motd) withStyle(SpanStyle(w.color?.let { Color(0xFF000000 or it.toLong()) } ?: Color.Unspecified, fontWeight = if (w.bold) FontWeight.Bold else null, fontStyle = if (w.italic) FontStyle.Italic else null)) { append(w.text) }
}.let { all -> all.text.split('\n').take(lines).sumOf { it.length + 1 }.let { all.subSequence(0, minOf(it, all.length)) } }

internal fun day(iso: String) = Servers.time(iso)?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }.orEmpty()

@Composable
internal fun MainActivity.ServersPage() {
    var list by remember { mutableStateOf<List<Server>?>(null) }
    var trouble by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("") }
    var sort by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<Server?>(null) }
    var unknown by remember { mutableStateOf<String?>(null) }
    val place = rememberLazyListState()
    LaunchedEffect(round) {
        trouble = false
        try {
            list = withContext(Dispatchers.IO) { Servers.list(cacheDir) }
        } catch (e: IOException) {
            trouble = true
        }
    }
    open?.let {
        BackHandler { open = null }
        ServerPage(it)
        return
    }
    val any = t("Wszystkie tryby", "All modes")
    val sorts = listOf(t("Głosy", "Votes"), t("Gracze", "Players"), t("Nazwa", "Name"))
    val modes = remember(list) { list.orEmpty().flatMap { it.modes }.distinct().sortedBy { it.lowercase() } }
    val shown = remember(list, query, mode, sort) {
        val q = query.trim()
        val order = when (sort) { 0 -> compareByDescending<Server> { it.votes }; 1 -> compareByDescending { it.players }; else -> compareBy { it.name.lowercase() } }
        // promoted servers stay on top, like on the website
        list.orEmpty().filter { (it.name.contains(q, true) || it.ip.contains(q, true)) && (mode.isEmpty() || mode in it.modes) }.sortedWith(compareByDescending<Server> { it.promoted }.then(order))
    }
    Rows(t("Serwery", "Servers"), place) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(query, t("Nazwa albo adres", "Name or address"), Modifier.weight(1f)) { query = it }
                    Tool(Icon.REFRESH, t("Odśwież", "Refresh")) { Lives.all.clear(); round++ }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Pick(t("Tryb", "Mode"), mode.ifEmpty { any }, Modifier.weight(1f), listOf(any to { mode = "" }) + modes.map { m -> m to { mode = m } })
                    Pick(t("Kolejność", "Order"), sorts[sort], Modifier.weight(1f), sorts.mapIndexed { i, s -> s to { sort = i } })
                }
                if (trouble) Text(t("Nie udało się pobrać listy serwerów. Sprawdź internet i odśwież.", "The server list could not be loaded. Check your connection and refresh."), color = Bad)
                else if (list == null) Text(t("Wczytuję…", "Loading…"), color = Muted)
                else if (shown.isEmpty()) Text(t("Żaden serwer nie pasuje.", "No server fits."), color = Muted)
            }
        }
        item {
            if (query.isBlank()) PopularServers(list.orEmpty(), round) { at -> list.orEmpty().firstOrNull { Servers.key(it.ip) == at }?.let { open = it } ?: run { unknown = at } }
            Ask(unknown?.let { at -> Sure(t("Zagrać na $at?", "Play on $at?"), t("Tego serwera nie ma na naszej liście, ale grają na nim znajomi. Gra uruchomi się z wybranym profilem.", "This server is not on our list, but friends play on it. The game starts with the chosen profile."), t("Dołącz", "Join")) { join(at) } }) { unknown = null }
        }
        items(shown, { it.id }) { s -> ServerRow(s, round) { open = s } }
    }
}

/** A server on the list; `who` of the friends plays there. */
@Composable
internal fun MainActivity.ServerRow(s: Server, round: Int, who: String = "", open: () -> Unit) {
    val live = live(s.ip, round)
    Row(
        Modifier.fillMaxWidth().glass(edge = if (s.promoted) Gold.copy(alpha = .35f) else GlassEdge).clickable(role = Role.Button, onClick = open).padding(14.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        ServerIcon(s, live, 48)
        Column(Modifier.weight(1f)) {
            Text(s.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.ip, color = look.light, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Motd(s, live)
            if (who.isNotEmpty()) Text(who, color = look.light, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) { Players(s, live) }
    }
}

@Composable
private fun ServerIcon(s: Server, live: Live?, size: Int) {
    val m = Modifier.size(size.dp).clip(RoundedCornerShape(8.dp))
    if (live?.icon != null) Image(live.icon, null, m) else Shot(s.icon, m)
}

@Composable
private fun Motd(s: Server, live: Live?) {
    val status = live?.status
    if (status != null && status.motd.isNotEmpty()) Text(remember(status) { words(status.motd, 2) }, color = Muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    else if (s.motd.isNotBlank()) Text(s.motd, color = Muted, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Players and the answer time; a server the list sees but this phone cannot reach is not called offline. */
@Composable
private fun Players(s: Server, live: Live?) {
    val status = live?.status
    if (status == null && live != null && !s.online) return Text("Offline", color = Bad, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Text("${status?.players ?: s.players} / ${status?.most ?: s.most}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
    if (status != null) Text("${status.ping} ms", fontSize = 12.sp, color = if (status.ping < 80) Color(0xFF4ADE80) else if (status.ping < 200) Gold else Bad)
    else Text(if (live == null) "…" else t("bez pingu", "no ping"), fontSize = 12.sp, color = Muted)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MainActivity.ServerPage(first: Server) {
    // the list says most of it at once; the rest comes from the server's own page
    val s by produceState(first) { more { value = Servers.page(cacheDir, first.id) } }
    val history by produceState<List<Pair<Long, Int>>?>(null) { more({ value = emptyList() }) { value = Servers.history(cacheDir, first.id) } }
    val reviews by produceState<List<Review>?>(null) { more({ value = emptyList() }) { value = Servers.reviews(cacheDir, first.id) } }
    val live = live(first.ip, 0)
    val profiles = remember(chosen) { Profiles.visible(this) }
    var span by remember { mutableIntStateOf(1) }
    val site = "https://lista.slash3rss.dev/server/${first.id}"
    Page(first.name) {
        if (s.banner.isNotEmpty()) Shot(s.banner, Modifier.fillMaxWidth().aspectRatio(468 / 60f).clip(RoundedCornerShape(10.dp)))
        Card {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ServerIcon(first, live, 56)
                Column(Modifier.weight(1f)) {
                    Text(first.ip, color = look.light, fontWeight = FontWeight.Bold)
                    if (s.promoted) Text(t("Promowany", "Promoted"), color = Gold, fontSize = 12.sp)
                }
                Tool(Icon.COPY, t("Kopiuj adres", "Copy the address")) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ip", first.ip)) }
                Column(horizontalAlignment = Alignment.End) { Players(s, live) }
            }
            Motd(s, live)
            Pick(t("Profil", "Profile"), profile.name, Modifier.fillMaxWidth(), profiles.map { p -> (p.name + if (p.version in s.versions) t(" · pasuje", " · fits") else "") to { choose(p) } })
            if (s.versions.isNotEmpty() && version !in s.versions) Text(t("Serwer nie podaje, że działa z Minecraftem $version. Może nie wpuścić.", "The server does not say it works with Minecraft $version. It may not let you in."), color = Gold, fontSize = 13.sp)
            Primary(t("GRAJ", "PLAY"), Modifier.fillMaxWidth()) {
                if (!busy()) {
                    screen = MainActivity.Screen.HOME // it shows the download and the start
                    play(LastPlace(first.ip, null).arguments)
                }
            }
        }
        Item(Icon.ADD, t("Dodaj do gry", "Add to the game"), t("Do listy serwerów profilu „${profile.name}”", "To the server list of the profile “${profile.name}”")) {
            var added: Boolean? = null
            work(null, after = {
                added?.let { message = if (it) t("Serwer jest na liście w grze.", "The server is on the game's list.") else t("Ten serwer jest już na liście w grze.", "This server is already on the game's list.") }
            }) { added = Servers.add(this@ServerPage, profile, first.name, first.ip) }
        }
        VoteItem(first, s.votes, site)
        s.website?.let { url -> Item(Icon.WEB, t("Strona serwera", "The server's website"), url) { open(url) } }
        s.discord?.let { url -> Item(Icon.DISCORD, "Discord", url) { open(url) } }
        Card {
            Heading(Icon.SERVERS, t("O serwerze", "About the server"))
            if (s.description.isNotBlank()) Text(s.description)
            if (s.modes.isNotEmpty()) Text(t("Tryby: ", "Modes: ") + s.modes.joinToString(), color = Muted, fontSize = 13.sp)
            if (s.versions.isNotEmpty()) Text(t("Wersje: ", "Versions: ") + s.versions.take(40).joinToString(), color = Muted, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((name, value) in listOf(t("Rekord graczy", "Most players") to "${s.record}", t("Wyświetlenia", "Views") to "${s.views}", t("Na liście od", "On the list since") to day(s.since))) if (value.isNotEmpty() && value != "0") Column {
                    Text(name, color = Muted, fontSize = 12.sp)
                    Text(value, fontWeight = FontWeight.Bold)
                }
            }
        }
        Card {
            Heading(Icon.FPS, t("Gracze", "Players"))
            Chips(listOf(1 to t("24 godziny", "24 hours"), 7 to t("7 dni", "7 days"), 30 to t("30 dni", "30 days")), span) { span = it }
            val h = history
            if (h == null) Text(t("Wczytuję…", "Loading…"), color = Muted)
            else if (h.isEmpty()) Text(t("Nie ma historii graczy tego serwera.", "There is no history of this server's players."), color = Muted)
            else {
                val bars = remember(h, span) { Servers.bars(h, System.currentTimeMillis(), span * 86_400_000L, if (span == 1) 24 else if (span == 7) 42 else 30) }
                val top = maxOf(1f, bars.max())
                val color = look.accent
                Canvas(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = t("Wykres liczby graczy, najwięcej średnio ${top.toInt()}", "Chart of players, at most ${top.toInt()} on average") }) {
                    val step = size.width / bars.size
                    bars.forEachIndexed { i, n -> maxOf(2 * density, size.height * n / top).let { drawRect(if (n > 0) color else Faint.copy(alpha = .3f), Offset(i * step, size.height - it), Size(step * .8f, it)) } }
                }
                Text(t("Najwięcej na wykresie: ${top.toInt()}", "Highest bar: ${top.toInt()}"), color = Muted, fontSize = 12.sp)
            }
        }
        Card {
            val r = reviews
            Heading(Icon.STAR, t("Opinie", "Reviews") + if (r.isNullOrEmpty()) "" else " (${r.size})")
            if (r == null) Text(t("Wczytuję…", "Loading…"), color = Muted)
            else if (r.isEmpty()) Text(t("Nie ma jeszcze opinii o tym serwerze.", "There are no reviews of this server yet."), color = Muted)
            for (o in r.orEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Shot(o.picture, Modifier.size(36.dp).clip(RoundedCornerShape(18.dp)))
                Column(Modifier.weight(1f)) {
                    Text(o.user, fontWeight = FontWeight.Bold)
                    Row(Modifier.semantics { contentDescription = t("Ocena ${o.rating} na 5", "Rated ${o.rating} of 5") }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Icon(Icon.STAR.repeat(o.rating), Gold, 11.sp)
                        Text(day(o.date), color = Muted, fontSize = 12.sp)
                    }
                    Text(o.text, fontSize = 14.sp)
                }
            }
            Item(Icon.EDIT, t("Napisz opinię na stronie listy", "Write a review on the list's website"), "lista.slash3rss.dev") { open(site) }
        }
    }
}

/** Something extra from the internet: the page is fine without it. */
private suspend fun more(without: () -> Unit = {}, load: () -> Unit) = try {
    withContext(Dispatchers.IO) { load() }
} catch (e: IOException) {
    without()
}

/** On the first screen: straight back to the last server or world of the chosen profile. */
@Composable
internal fun MainActivity.ComeBack() {
    var round by remember { mutableIntStateOf(0) }
    // the last game may have just ended
    LifecycleResumeEffect(Unit) { round++; onPauseOrDispose {} }
    val place by produceState<LastPlace?>(null, chosen, round) {
        value = withContext(Dispatchers.IO) {
            try {
                if (Game.running(this@ComeBack)) null else LastPlace.of(profile.dir)
            } catch (e: IOException) {
                null
            }
        }
    }
    val p = place ?: return
    if (account == null || !ready || starting) return
    // the server's own icon or the world's picture; the usual icon until it comes and when there is none
    val picture = key(chosen, p.server, p.world) {
        if (p.server != null) live(p.server, 0)?.icon
        else produceState<ImageBitmap?>(null, round) {
            value = withContext(Dispatchers.IO) {
                try {
                    File(profile.dir, "saves/${p.world}/icon.png").takeIf { it.exists() }?.readBytes()?.let(Pictures::decode)
                } catch (e: IOException) {
                    null
                }
            }
        }.value
    }
    Item(if (p.server != null) Icon.SERVERS else Icon.WORLDS, t("Wróć do gry", "Back to the game"), if (p.server != null) t("${p.server} · serwer", "${p.server} · server") else t("${p.world} · świat", "${p.world} · world"), picture) { play(p.arguments) }
}
