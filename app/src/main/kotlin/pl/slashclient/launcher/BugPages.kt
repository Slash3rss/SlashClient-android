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
import org.json.JSONObject

private fun statusOf(s: String) = when (s) {
    "confirmed" -> t("Potwierdzone", "Confirmed")
    "fixed" -> t("Naprawione", "Fixed")
    "closed" -> t("Zamknięte", "Closed")
    "duplicate" -> t("Duplikat", "Duplicate")
    else -> t("Otwarte", "Open")
}

private fun who(handle: String) = if (handle.isEmpty()) t("usunięte konto", "deleted account") else "@$handle"

/** In the settings; not there when the server takes no reports. */
@Composable
internal fun MainActivity.BugsItem() {
    val state = social?.state?.collectAsState()?.value ?: return
    // before the session starts nobody asked the server for this yet
    LaunchedEffect(Unit) { launch(Dispatchers.IO) { social?.loadFeatures() } }
    if (state.bugs == "site" || state.bugs == "discord") Item(Icon.BUG, t("Zgłoś błąd", "Report a bug"), t("Opisz, co nie działa, i zobacz odpowiedzi", "Say what does not work and see the answers")) { screen = MainActivity.Screen.BUGS }
}

@Composable
internal fun MainActivity.BugsPage() {
    val s = social ?: return
    val state by s.state.collectAsState()
    var opened by remember { mutableIntStateOf(0) }
    var mine by remember { mutableStateOf(true) }
    if (opened != 0) {
        BackHandler { opened = 0 }
        return BugPage(opened, state)
    }
    val list = asked(mine, state.me?.id) { if (mine && it.me() == null) emptyList() else Bugs.list(it, mine) }
    Page(t("Zgłoś błąd", "Report a bug")) {
        if (state.bugs == "discord") Note(t("Błędy zgłaszamy teraz na naszym Discordzie.", "We take bug reports on our Discord now."))
        Primary(t("Zgłoś błąd", "Report a bug"), Modifier.fillMaxWidth()) { askReport() }
        Note(t("Najpierw pokażemy, co wyślemy z telefonu.", "First we show what we send from the phone.") + if (state.bugs == "discord") "" else t(" Zgłoszenie piszesz na stronie SlashClient.", " You write the report on the SlashClient website."))
        if (state.bugs == "site") {
            if (!state.signedIn) TextButton({ screen = MainActivity.Screen.FRIENDS }) { Text(t("Zaloguj się, żeby zobaczyć swoje zgłoszenia", "Sign in to see your reports")) }
            Chips(listOf(true to t("Moje zgłoszenia", "My reports"), false to t("Publiczne", "Public")), mine) { mine = it }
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
    if (!bug.open) Note(t("Zgłoszenie jest zamknięte. Problem wrócił? Załóż nowe.", "The report is closed. Is the problem back? Write a new one."))
    else if (state.signedIn && state.bugs == "site") Card {
        Field(text, t("Odpowiedz", "Reply"), lines = 6) { text = it.take(4000) }
        if (text.isNotBlank()) Primary(t("Wyślij", "Send"), Modifier.fillMaxWidth()) { talk { Bugs.answer(it, id, text); text = ""; a.again() } }
    }
}

/** Shows what a report takes along and, once the player agrees, sends it and opens the website. Asked for with askReport. */
@Composable
internal fun MainActivity.ReportDialog(details: JSONObject, log: String) {
    fun of(k: String) = details.optString(k)
    val mods = details.getJSONArray("mods").let { a -> List(a.length()) { a.getString(it) } }
    val rows = listOf(
        "Launcher" to of("launcher"), "Minecraft" to "${of("game")}, ${of("loader")}", "System" to of("os"), t("Procesor", "Processor") to of("cpu"), t("Grafika", "Graphics") to of("gpu"),
        "RAM" to t("${of("ram")}, dla gry ${of("memory")}", "${of("ram")}, ${of("memory")} for the game"), "Java" to of("java"), t("Ekran", "Screen") to of("screen"),
        t("Mody", "Mods") to mods.take(6).joinToString(", ") + if (mods.size > 6) " +${mods.size - 6}" else "",
    ).filter { it.second.isNotEmpty() }
    Dialog(
        t("Zgłosić błąd?", "Report a bug?"),
        (if (social?.state?.collectAsState()?.value?.bugs == "discord") t("Otworzy się strona z miejscem na zgłoszenia na naszym Discordzie. Te dane pomogą znaleźć przyczynę.", "The page with the place for reports on our Discord will open. These details help find the cause.")
        else t("Otworzy się strona SlashClient. Zaloguj się na niej i opisz, co się stało. Te dane będą już czekać, a przed wysłaniem możesz je usunąć.", "The SlashClient website will open. Sign in there and say what happened. These details will be waiting, and you can remove them before sending.")) +
            rows.joinToString("\n", "\n\n", "") { "${it.first}: ${it.second}" } +
            if (log.isBlank()) "" else "\n\n" + t(
                "Wyślemy też log ostatniej gry. Leży na serwerze 90 dni i zobaczy go każdy, kto ma link. Usuwamy z niego dane logowania, ale może zawierać nick, adresy serwerów i czat z gry. Zobaczysz go w Konsoli.",
                "We also send the last game's log. It stays on the server for 90 days and anyone with the link can read it. We remove sign-in data, but it can hold your nick, server addresses and the game's chat. You can read it in the Console.",
            ),
        t("Dalej na stronie", "Go on to the website"), { report = null; talk { val url = Bugs.start(it, log, details); runOnUiThread { open(url) } } }, t("Anuluj", "Cancel"), { report = null },
    )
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
