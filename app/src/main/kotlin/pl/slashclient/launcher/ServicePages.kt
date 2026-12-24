package pl.slashclient.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The nick as the lists show it. */
internal val Account.label get() = if (offline) "$name (offline)" else name

@Composable
private fun Small(text: String, color: Color, onClick: () -> Unit) =
    Text(text, Modifier.glass(10.dp, Well).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), color = color, fontSize = 14.sp, fontWeight = FontWeight.Bold)

/** One more account: signed in, or only a nick. */
@Composable
internal fun MainActivity.AddAccounts() {
    var nick by remember { mutableStateOf("") }
    Card {
        Heading(Icon.MICROSOFT, t("Konto Microsoft", "Microsoft account"))
        Text(t("Oficjalne logowanie. Pozwala grać na serwerach premium.", "The official sign-in. Lets you play on premium servers."), color = Muted, fontSize = 13.sp)
        Primary(t("Zaloguj przez Microsoft", "Sign in with Microsoft"), Modifier.fillMaxWidth()) { signIn() }
    }
    Card {
        Heading(Icon.OFFLINE, t("Konto offline", "Offline account"))
        Text(t("Tylko nick. Działa w trybie jednego gracza i na serwerach offline.", "Only a nick. Works in singleplayer and on offline servers."), color = Muted, fontSize = 13.sp)
        Field(nick, "Nick") { nick = it.take(16) }
        Primary(t("Dodaj", "Add"), Modifier.fillMaxWidth()) {
            if (!starting) work(t("Dodano konto offline.", "The offline account was added."), always = true, after = ::readAccounts) { Accounts.add(this@AddAccounts, Account.offline(nick.trim())); nick = "" }
        }
    }
}

/** Everyone who can play on this phone, as on a PC: who plays, one more, one less. */
@Composable
internal fun MainActivity.AccountsPage() = Page(t("Konta", "Accounts")) {
    var remove by remember { mutableStateOf<Account?>(null) }
    if (accounts.isEmpty()) Text(t("Nie dodano jeszcze żadnego konta.", "No account has been added yet."), color = Muted, fontSize = 13.sp)
    for (a in accounts) {
        val on = a.uuid == account?.uuid
        Column(
            Modifier.fillMaxWidth().glass(edge = if (on) look.accent.copy(alpha = .5f) else GlassEdge).clickable(enabled = !on, role = Role.RadioButton, onClickLabel = t("Przełącz na to konto", "Switch to this account")) { chooseAccount(a) }.padding(16.dp),
            Arrangement.spacedBy(14.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                PlayerHead(a, Modifier.size(40.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(a.uuid, color = Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    if (a.offline) "Offline" else "Microsoft", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (a.offline) Muted else Color.White,
                    modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(if (a.offline) SolidColor(Well) else Brush.linearGradient(look.button)).padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                if (on) Text(t("✓ W użyciu", "✓ In use"), color = Online, fontSize = 14.sp, fontWeight = FontWeight.Bold) else Small(t("Użyj", "Use"), Ink) { chooseAccount(a) }
                Small(t("Usuń", "Remove"), Bad) { remove = a }
            }
        }
    }
    AddAccounts()
    remove?.let { a ->
        Dialog(
            t("Usunąć konto ${a.name} z telefonu?", "Remove ${a.name} from the phone?"),
            if (a.offline) t("Światy i ustawienia zostają. To konto dodasz znów, wpisując ten sam nick.", "Worlds and settings stay. Type the same nick to add this account again.")
            else t("Światy i ustawienia zostają. Żeby znów grać na tym koncie, trzeba się będzie zalogować.", "Worlds and settings stay. To play on this account again, you will have to sign in."),
            t("Usuń z telefonu", "Remove"), { remove = null; removeAccount(a) }, t("Anuluj", "Cancel"), { remove = null },
        )
    }
}

@Composable
internal fun MainActivity.StatsPage() = Page(t("Statystyki", "Statistics")) {
    val days by produceState<List<PlayTime.Day>?>(null) { value = withContext(Dispatchers.IO) { PlayTime.days(filesDir) } }
    val names = remember { Profiles.all(filesDir, Install.versions(this@StatsPage)).associate { it.key(filesDir) to it.name } }
    val list = days ?: return@Page
    if (list.isEmpty()) {
        Text(t("Jeszcze nic tu nie ma. Czas gry liczy się sam, bez konta SlashClient, i zostaje w telefonie.", "Nothing here yet. Play time is counted by itself, without a SlashClient account, and stays on the phone."), color = Muted)
        return@Page
    }
    val today = LocalDate.now()
    val byDate = list.associate { it.date to it.ms }
    fun last(n: Long) = (n - 1 downTo 0).map { today.minusDays(it) }
    @Composable
    fun Line(what: String, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Text(what, Modifier.weight(1f), color = Muted)
        Text(value, fontWeight = FontWeight.Bold)
    }
    Card {
        Heading(Icon.STATS, t("Czas gry", "Play time"))
        Line(t("Dzisiaj", "Today"), PlayTime.text(byDate[today] ?: 0))
        Line(t("Ostatnie 7 dni", "Last 7 days"), PlayTime.text(last(7).sumOf { byDate[it] ?: 0 }))
        Line(t("Razem na tym telefonie", "In all on this phone"), PlayTime.text(list.sumOf { it.ms }))
        Line(t("Dni z rzędu", "Days in a row"), "${PlayTime.streak(list, today)}")
    }
    Card {
        Text(t("Ostatnie 14 dni", "Last 14 days"), fontWeight = FontWeight.Bold)
        val shown = last(14)
        val most = shown.maxOf { byDate[it] ?: 0 }.coerceAtLeast(1)
        Text(t("Najdłuższy dzień: ${PlayTime.text(shown.maxOf { byDate[it] ?: 0 })}", "Longest day: ${PlayTime.text(shown.maxOf { byDate[it] ?: 0 })}"), color = Muted, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            for (d in shown) {
                val ms = byDate[d] ?: 0
                Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = "$d: ${PlayTime.text(ms)}" }, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(110.dp), Alignment.BottomCenter) {
                        Box(Modifier.fillMaxWidth().fillMaxHeight(if (ms == 0L) .015f else (ms.toFloat() / most).coerceAtLeast(.04f)).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(if (ms == 0L) GlassEdge else look.accent))
                    }
                    Text("${d.dayOfMonth}", color = if (d == today) Ink else Muted, fontSize = 11.sp)
                }
            }
        }
    }
    Card {
        Heading(Icon.PROFILES, t("Profile", "Profiles"))
        for ((key, p) in PlayTime.byProfile(list)) Line(names[key] ?: p.name, PlayTime.text(p.ms) + t(" · gier: ${p.games}", " · games: ${p.games}"))
    }
    LastSessions()
}

/** The log of the last game, without sign-in data. */
@Composable
internal fun MainActivity.ConsolePage() = Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp).padding(top = 22.dp), Arrangement.spacedBy(12.dp)) {
    var query by remember { mutableStateOf("") }
    var round by remember { mutableIntStateOf(0) }
    // only its end, where the trouble is: a mod can write hundreds of thousands of lines
    val lines by produceState<List<String>?>(null, round) { value = withContext(Dispatchers.IO) { Game.readLog(this@ConsolePage).lines().dropLastWhile { it.isBlank() }.takeLast(20_000) } }
    val found = remember(lines, query) { lines?.filter { query.isBlank() || it.contains(query.trim(), true) } }
    val place = rememberLazyListState()
    LaunchedEffect(found) { if (!found.isNullOrEmpty()) place.scrollToItem(found.lastIndex) }
    PageTitle(t("Konsola", "Console"))
    cause?.let { Card { Text(t("Dlaczego gra się zamknęła", "Why the game closed"), fontWeight = FontWeight.Bold); Text(it, color = Muted) } }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Field(query, t("Szukaj w logu", "Search the log"), Modifier.weight(1f)) { query = it }
        Tool(Icon.REFRESH, t("Wczytaj ponownie", "Load again")) { round++ }
        Tool(Icon.SHARE, t("Udostępnij log", "Share the log"), look.light) { shareLog() }
    }
    Text(
        when {
            found == null -> t("Wczytuję…", "Loading…")
            lines!!.isEmpty() -> t("Log pojawi się po pierwszym uruchomieniu gry.", "The log will be here after the first start of the game.")
            query.isBlank() -> t("Linie: ${found.size}. Bez danych logowania.", "Lines: ${found.size}. Without sign-in data.")
            else -> t("Znalezione linie: ${found.size}", "Lines found: ${found.size}")
        },
        color = Muted, fontSize = 13.sp,
    )
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), place) {
        items(found.orEmpty()) { Text(it, color = if ("ERROR" in it || "Exception" in it) Bad else Muted, style = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace)) }
    }
}

@Composable
internal fun MainActivity.StoragePage() = Page(t("Miejsce w telefonie", "Space on the phone")) {
    var round by remember { mutableIntStateOf(0) }
    var ask by remember { mutableStateOf(false) }
    val use by produceState<Storage.Use?>(null, round) { value = withContext(Dispatchers.IO) { Storage.use(this@StoragePage) } }
    val u = use
    if (u == null) {
        Text(t("Liczę…", "Counting…"), color = Muted)
        return@Page
    }
    fun mb(b: Long) = if (b >= 1L shl 30) "%.1f GB".format(b / 1073741824.0) else "${(b + (1 shl 19)) shr 20} MB"
    Card {
        for ((what, size) in listOf(
            t("Gra i Java", "The game and Java") to u.game, t("Światy", "Worlds") to u.worlds, t("Mody", "Mods") to u.mods, t("Kopie światów", "Copies of worlds") to u.copies,
            t("Reszta: ustawienia, paczki, logi", "The rest: settings, packs, logs") to u.other,
        )) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            Text(what, Modifier.weight(1f), color = Muted)
            Text(mb(size), fontWeight = FontWeight.Bold)
        }
        Text(t("Wolne w telefonie: ${mb(filesDir.usableSpace)}", "Free on the phone: ${mb(filesDir.usableSpace)}"), color = Muted, fontSize = 13.sp)
    }
    if (u.free > 1 shl 20) Item(Icon.DELETE, t("Usuń nieużywane wersje gry", "Delete versions of the game you do not use"), t("Zwolni ${mb(u.free)}. Światy, mody i ustawienia zostają.", "Frees ${mb(u.free)}. Worlds, mods and settings stay.")) { ask = true }
    else Text(t("Nie ma tu nic zbędnego.", "There is nothing to clean up."), color = Muted)
    if (ask) Dialog(
        t("Usunąć nieużywane wersje?", "Delete unused versions?"),
        t("Znikną pliki gry, których nie używa żaden z Twoich profili (${mb(u.free)}). Gdy będą potrzebne, launcher pobierze je sam. Światy, mody i ustawienia zostają.", "Files of the game that none of your profiles uses will go (${mb(u.free)}). The launcher downloads them again when they are needed. Worlds, mods and settings stay."),
        t("Usuń", "Delete"),
        // counted anew: a profile may have been added since the page was opened
        { ask = false; work(null, after = { round++ }) { Storage.use(this@StoragePage).unused.forEach { it.delete() } } }, t("Anuluj", "Cancel"), { ask = false },
    )
}
