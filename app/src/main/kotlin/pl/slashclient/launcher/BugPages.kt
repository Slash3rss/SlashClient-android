package pl.slashclient.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope

private fun statusOf(s: String) = when (s) {
    "confirmed" -> t("Potwierdzone", "Confirmed")
    "fixed" -> t("Naprawione", "Fixed")
    "closed" -> t("Zamknięte", "Closed")
    "duplicate" -> t("Duplikat", "Duplicate")
    else -> t("Otwarte", "Open")
}

private const val TITLE = "bug title"
private const val BODY = "bug text"

private fun who(handle: String) = if (handle.isEmpty()) t("usunięte konto", "deleted account") else "@$handle"

/** In the settings; not there when the server takes no reports. */
@Composable
internal fun MainActivity.BugsItem() {
    val state = social?.state?.collectAsState()?.value ?: return
    // before the session starts nobody asked the server for this yet
    LaunchedEffect(Unit) { launch(Dispatchers.IO) { social?.loadFeatures() } }
    if (state.bugs == "site" || state.bugs == "discord") Item(Icon.BUG, t("Zgłoś błąd", "Report a bug"), t("Napisz, co nie działa, i zobacz odpowiedzi", "Say what does not work and see the answers")) { screen = MainActivity.Screen.BUGS }
}

@Composable
internal fun MainActivity.BugsPage() {
    val s = social ?: return
    val state by s.state.collectAsState()
    var opened by remember { mutableIntStateOf(0) }
    var mine by remember { mutableStateOf(true) }
    // kept while the player looks at the log
    val title = drafts[TITLE].orEmpty()
    val body = drafts[BODY].orEmpty()
    var withLog by remember { mutableStateOf(false) }
    val log by produceState("") { value = withContext(Dispatchers.IO) { Game.readLog(this@BugsPage) } }
    if (opened != 0) {
        BackHandler { opened = 0 }
        return BugPage(opened, state)
    }
    val list = asked(mine, state.me?.id) { if (mine && it.me() == null) emptyList() else Bugs.list(it, mine) }
    Page(t("Zgłoś błąd", "Report a bug")) {
        if (state.bugs == "discord") {
            Note(t("Błędy zgłaszamy teraz na naszym Discordzie.", "We take bug reports on our Discord now."))
            Item(Icon.CHAT, "Discord", t("Otwórz miejsce na zgłoszenia", "Open the place for reports")) { open("${s.server}/zgloszenia") }
            if (log.isNotEmpty()) Item(Icon.CONSOLE, t("Wyślij log i otwórz Discorda", "Send the log and open Discord"), t("Log ostatniej gry bez danych logowania. Każdy, kto ma link, może go przeczytać", "The last game's log without sign-in data. Anyone with the link can read it")) {
                talk { val id = Bugs.sendLog(it, log); runOnUiThread { open("${s.server}/zgloszenia?nowe=1&wersja=${WebText.enc("Android ${BuildConfig.VERSION_NAME}")}&log=$id") } }
            }
        } else if (!state.signedIn) {
            Note(t("Żeby zgłosić błąd i zobaczyć odpowiedzi, zaloguj się do konta SlashClient.", "To report a bug and see the answers, sign in to your SlashClient account."))
            Primary(t("Zaloguj się", "Sign in"), Modifier.fillMaxWidth()) { screen = MainActivity.Screen.FRIENDS }
        } else Card {
            Heading(Icon.BUG, t("Nowe zgłoszenie", "New report"))
            Field(title, t("Krótko: co nie działa?", "In short: what does not work?")) { drafts[TITLE] = it.take(120) }
            Field(body, t("Co robiłeś, co się stało, a co powinno się stać?", "What were you doing, what happened, and what should have?"), lines = 10) { drafts[BODY] = it.take(8000) }
            if (log.isNotEmpty()) {
                Toggle(t("Dołącz log ostatniej gry", "Attach the last game's log"), withLog) { withLog = it }
                Note(t("Log pomaga znaleźć przyczynę. Usuwamy z niego dane logowania, ale może zawierać nick, adresy serwerów i czat z gry.", "The log helps find the cause. We remove sign-in data, but it can hold your nick, server addresses and the game's chat."))
                TextButton({ screen = MainActivity.Screen.CONSOLE }) { Text(t("Zobacz log", "See the log")) }
            }
            Text(t("Zgłoszenie i log widzi każdy na stronie SlashClient.", "Everyone can see the report and the log on the SlashClient website."), color = Gold, fontSize = 13.sp)
            Primary(if (working) t("Wysyłanie…", "Sending…") else t("Wyślij zgłoszenie", "Send the report"), Modifier.fillMaxWidth()) {
                talk { val id = Bugs.send(it, title, body, if (withLog) log else null); drafts.remove(TITLE); drafts.remove(BODY); withLog = false; list.again(); opened = id }
            }
        }
        if (state.bugs == "site") {
            Chips(listOf(true to t("Moje zgłoszenia", "My reports"), false to t("Ostatnie wszystkich", "Everyone's latest")), mine) { mine = it }
            Waiting(list, list.value?.isEmpty() == true, if (mine) t("Nie masz jeszcze zgłoszeń.", "You have no reports yet.") else t("Nie ma jeszcze zgłoszeń.", "There are no reports yet."))
            for (b in list.value.orEmpty()) Item(Icon.BUG, b.title, "#${b.id} · ${statusOf(b.status)} · ${ago(b.at)} · ${t("odpowiedzi: ${b.answers}", "answers: ${b.answers}")}") { opened = b.id }
        }
    }
}

@Composable
private fun MainActivity.BugPage(id: Int, state: SocialState) = Page(t("Zgłoszenie", "Report") + " #$id") {
    val a = asked(id) { Bugs.one(it, id) }
    var text by remember { mutableStateOf("") }
    Waiting(a)
    val (bug, answers) = a.value ?: return@Page
    Card {
        Text(bug.title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Note("${statusOf(bug.status)} · ${who(bug.by)} · ${ago(bug.at)}")
        Text(linked(bug.body))
    }
    for (c in answers) Card {
        Text(who(c.by) + if (c.staff) t(" · Zespół", " · Team") else "", color = if (c.staff) look.light else Ink, fontWeight = FontWeight.Bold)
        Text(linked(c.body))
        Note(ago(c.at))
    }
    if (answers.isEmpty()) Note(t("Nikt jeszcze nie odpowiedział.", "Nobody has answered yet."))
    if (state.signedIn && state.bugs == "site") Card {
        Field(text, t("Odpowiedz", "Reply"), lines = 6) { text = it.take(4000) }
        if (text.isNotBlank()) Primary(t("Wyślij", "Send"), Modifier.fillMaxWidth()) { talk { Bugs.answer(it, id, text); text = ""; a.again() } }
    }
}

// ---- voting on the server list

/** One tap with the SlashClient account, as on a PC; without it, the list's website. */
@Composable
internal fun MainActivity.VoteItem(server: Server, votes: Int, site: String) {
    val state = social?.state?.collectAsState()?.value
    var round by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf<Int?>(null) }
    val v by produceState<Votes?>(null, state?.signedIn, account, round) { value = social?.let { s -> withContext(Dispatchers.IO) { Votes.of(s, server.id, account?.name) } } }
    val now = v
    val count = t("Głosy: ${more ?: votes}. Jeden głos dziennie.", "Votes: ${more ?: votes}. One vote a day.")
    if (now == null) return Item(Icon.VOTE, t("Głosuj na stronie listy", "Vote on the list's website"), count) { open(site) }
    val left = now.next()
    if (left > 0) return Item(Icon.DONE, t("Dziś już głosowano na ten serwer", "You have voted for this server today"), t("Kolejny głos za ${left / 3_600_000} h ${left / 60_000 % 60} min. Głosy: ${more ?: votes}.", "The next vote in ${left / 3_600_000} h ${left / 60_000 % 60} min. Votes: ${more ?: votes}.")) {}
    Item(Icon.VOTE, if (working) t("Głosuję…", "Voting…") else t("Głosuj", "Vote"), count) {
        talk { s ->
            try {
                val (nick, all) = Votes.vote(s, server.id) { Accounts.fresh(this) }
                more = all ?: (votes + 1)
                message = t("Zagłosowano na ${server.name} jako $nick. Dzięki!", "Voted for ${server.name} as $nick. Thanks!")
            } catch (e: SocialError) {
                throw Problem(Votes.trouble(e))
            } finally {
                round++
            }
        }
    }
    TextButton({ open(site) }) { Text(t("Głosuj na stronie", "Vote on the website")) }
}
