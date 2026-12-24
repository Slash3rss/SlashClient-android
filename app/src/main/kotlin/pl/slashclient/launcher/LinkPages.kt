package pl.slashclient.launcher

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// What a message points at, shown under it, and links to one's own screenshots and clips.

/** The community an invite link in a message leads to, with a button to join; nothing when communities are off. */
@Composable
internal fun MainActivity.CommunityLink(text: String) {
    val s = social ?: return
    val now = s.communities.state.collectAsState().value ?: return
    val code = remember(text) { communityCode(text, s.server) } ?: return
    val found = asked(code) { it.communities.link(code) }
    val c = found.value ?: return Note(found.trouble ?: t("Wczytuję…", "Loading…"))
    val mine = now.list.find { it.id == c.id }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Emblem(c.logo, Icon.COMMUNITY)
        Names(c.name, people(c.members) + if (c.public) "" else t(" · prywatna", " · private"))
    }
    if (c.description.isNotEmpty()) Note(c.description.take(200))
    if (mine != null) TextButton({ mine.channels.firstOrNull()?.let { openRoom(mine.id, it.id) } }) { Text(t("Otwórz", "Open")) }
    else if (c.state == "banned") Note(t("Masz tu bana", "You are banned here"))
    else if (c.state == "full") Note(t("Pełna", "Full"))
    else Primary(t("Dołącz", "Join"), Modifier.fillMaxWidth()) {
        talk { it.communities.act("POST", "/links/$code/join"); it.communities.community(c.id)?.channels?.firstOrNull()?.let { ch -> openRoom(c.id, ch.id) } }
    }
}

@Composable
internal fun MainActivity.WaypointCard(w: Waypoint, mine: Boolean) {
    Text((if (mine) t("Wysłano punkt: ", "Sent a waypoint: ") else t("Punkt: ", "Waypoint: ")) + w.name, fontWeight = FontWeight.Bold)
    Text(w.where)
    if (!mine) Note(t("Pojawi się w grze na liście punktów.", "It shows up in the game, on the list of waypoints."))
    TextButton({ copy(w.coords) }) { Text(t("Kopiuj współrzędne", "Copy the coordinates")) }
}

/** Who reacted to a community's message with this emoji. */
@Composable
internal fun MainActivity.Reactors(p: Post, emoji: String, close: () -> Unit) {
    val who = asked(p.id, emoji) { reactors(it.communities.get("/${p.community}/channels/${p.channel}/messages/${p.id}/reactions"), emoji) }
    Dialog(emoji, who.trouble ?: who.value ?: t("Wczytuję…", "Loading…"), "OK", close)
}

/** In the gallery: puts the screenshot or the clip on the website and copies its address. */
@Composable
internal fun MainActivity.LinkTool(shot: Shot) {
    val s = social ?: return
    val state by s.state.collectAsState()
    if (!state.signedIn || "media" in state.off) return
    var open by remember(shot) { mutableStateOf(false) }
    Tool(Icon.LINK, t("Udostępnij linkiem", "Share by link"), Ink) { open = true }
    if (!open) return
    var title by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var link by remember { mutableStateOf<MediaLink?>(null) }
    fun send() {
        sending = true
        trouble = null
        lifecycleScope.launch {
            try {
                link = withContext(Dispatchers.IO) { MediaLinks.send(s, shot.file, title) }.also { copy(it.url) }
            } catch (e: Problem) {
                trouble = e.message
            } finally {
                sending = false
            }
        }
    }
    val done = link
    // cannot be left while the file goes: the player would not learn how it ended
    AlertDialog(
        { if (!sending) open = false }, containerColor = Panel,
        title = { Text(if (shot.clip) t("Udostępnić klip?", "Share the clip?") else t("Udostępnić zrzut ekranu?", "Share the screenshot?"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                if (done != null) {
                    Text(done.url, color = look.light)
                    Note(t("Link jest już w schowku. Działa do ${date(done.expiresAt)}, a usuniesz go w „Moje linki”.", "The link is on the clipboard. It works until ${date(done.expiresAt)}; delete it under “My links”."))
                } else {
                    Note(t("Plik trafi na stronę SlashClient. Każdy, kto dostanie link, zobaczy go bez logowania. Usuniesz go w „Moje linki”.", "The file goes to the SlashClient website. Everyone with the link sees it without signing in. You can delete it under “My links”."))
                    if (sending) Text(t("Wysyłam…", "Sending…"), color = look.light) else Field(title, t("Tytuł (opcjonalnie)", "Title (optional)")) { title = it.take(80) }
                    trouble?.let { Text(it, color = Bad) }
                }
            }
        },
        confirmButton = { if (!sending) TextButton({ if (done == null) send() else open = false }) { Text(if (done == null) t("Udostępnij", "Share") else "OK") } },
        dismissButton = { if (!sending && done == null) TextButton({ open = false }) { Text(t("Anuluj", "Cancel"), color = Muted) } },
    )
}

private fun date(at: Long) = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))

/** In the gallery: what the player has shared so far, to copy again or take down. */
@Composable
internal fun MainActivity.MyLinks() {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }) { Text(t("Moje linki", "My links")) }
    if (!open) return
    val links = asked { MediaLinks.list(it) }
    var sure by remember { mutableStateOf<Sure?>(null) }
    AlertDialog(
        { open = false }, containerColor = Panel, title = { Text(t("Moje linki", "My links"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Waiting(links, links.value?.isEmpty() == true, t("Nie masz jeszcze udostępnionych zrzutów ani klipów.", "You have not shared any screenshots or clips yet."))
                for (m in links.value.orEmpty()) Column {
                    val name = m.title.ifEmpty { if (m.clip) t("Klip", "Clip") else t("Zrzut ekranu", "Screenshot") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        Tool(Icon.WEB, t("Otwórz w przeglądarce: $name", "Open in the browser: $name")) { open(m.url) }
                        Tool(Icon.COPY, t("Kopiuj link: $name", "Copy the link: $name")) { copy(m.url) }
                        Tool(Icon.DELETE, t("Usuń link: $name", "Delete the link: $name")) {
                            sure = Sure(t("Usunąć ten link?", "Delete this link?"), t("Nikt już go nie otworzy. Plik w telefonie zostaje.", "Nobody will open it any more. The file on the phone stays."), t("Usuń", "Delete")) { talk(after = { links.again() }) { MediaLinks.remove(it, m) } }
                        }
                    }
                    Note("${Formatter.formatShortFileSize(this@MyLinks, m.size)} · " + t("wyświetleń: ${m.views} · do ${date(m.expiresAt)}", "views: ${m.views} · until ${date(m.expiresAt)}"))
                }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(t("Zamknij", "Close")) } },
    )
    Ask(sure) { sure = null }
}
