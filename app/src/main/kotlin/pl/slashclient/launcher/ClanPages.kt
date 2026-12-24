package pl.slashclient.launcher

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

private fun clanRole(role: String) = when (role) { "owner" -> t("Założyciel", "Founder"); "officer" -> t("Oficer", "Officer"); else -> t("Członek", "Member") }

@Composable
internal fun MainActivity.ClanPage() = Page(t("Klan", "Clan")) {
    val s = social ?: return@Page
    val state by s.state.collectAsState()
    val clans by s.clans.state.collectAsState()
    var sure by remember { mutableStateOf<Sure?>(null) }
    val now = clans ?: return@Page Note(t("Klany są teraz niedostępne.", "Clans are not available now."))
    val clan = now.clan
    fun act(method: String, path: String, body: JSONObject? = null, done: String? = null) = talk(done) { it.clans.act(method, path, body) }
    if (now.invites.isNotEmpty()) Card {
        Heading(Icon.INVITE, t("Zaproszenia do klanu", "Clan invitations"))
        for (i in now.invites) {
            val c = Clan(i.getJSONObject("clan"))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Emblem(c.logo, Icon.CLAN)
                Names("[${c.tag}] ${c.name}", t("Zaprasza: ", "Invited by: ") + i.optJSONObject("by")?.optString("name"))
                if (clan == null) Tool(Icon.DONE, t("Przyjmij: ${c.name}", "Accept: ${c.name}"), look.light) { act("POST", "/${c.id}/accept") }
                Tool(Icon.CLOSE, t("Odrzuć: ${c.name}", "Decline: ${c.name}")) { act("POST", "/${c.id}/decline") }
            }
        }
        if (clan != null) Note(t("Żeby przyjąć zaproszenie, najpierw opuść obecny klan.", "To accept an invitation, leave your present clan first."))
    }
    if (clan == null) {
        var tag by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        Card {
            Heading(Icon.CLAN, t("Załóż klan", "Start a clan"))
            Note(t("Klan ma tag przy nicku, własny czat i role. Wchodzi się do niego na zaproszenie: założyciel albo oficer wpisuje Twój nick.", "A clan has a tag by the nick, a chat of its own and roles. One joins by invitation: the founder or an officer types your nick."))
            Field(tag, t("Tag (2–5 liter lub cyfr)", "Tag (2–5 letters or digits)")) { v -> tag = v.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.take(5) }
            Field(name, t("Nazwa klanu", "Clan name")) { name = it.take(32) }
            Primary(t("Załóż klan", "Start the clan"), Modifier.fillMaxWidth()) { act("POST", "", JSONObject().put("tag", tag).put("name", name.trim())) }
        }
        return@Page
    }
    val owner = clan.role == "owner"
    Card {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Emblem(clan.logo, Icon.CLAN)
            Names("[${clan.tag}] ${clan.name}", "${clanRole(clan.role)} · ${t("osób: ${clan.members.size}", "people: ${clan.members.size}")}")
            Tool(Icon.COPY, t("Kopiuj tag", "Copy the tag")) { copy(clan.tag) }
        }
        if (state.groups.any { it.id == clan.chat }) Primary(t("Czat klanu", "Clan chat"), Modifier.fillMaxWidth()) { openChat(clan.chat, true) }
        Toggle(t("Pokazuj tag przy moim nicku", "Show the tag by my nick"), !clan.tagHidden) { on -> act("POST", "/mine/hide-tag", JSONObject().put("hidden", !on)) }
    }
    if (clan.invites) Card {
        var nick by remember { mutableStateOf("") }
        Heading(Icon.INVITE, t("Zaproś do klanu", "Invite to the clan"))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(nick, t("Nick w SlashClient", "A SlashClient nick"), Modifier.weight(1f)) { nick = it.take(32) }
            Tool(Icon.SEND, t("Zaproś", "Invite"), look.light) { if (nick.isNotBlank()) talk(t("Wysłano zaproszenie.", "Invitation sent.")) { it.clans.act("POST", "/invites", JSONObject().put("handle", nick.trim().removePrefix("@"))); nick = "" } }
        }
        for (p in clan.invited) PersonRow(p, t("czeka na odpowiedź", "waits for an answer")) { Tool(Icon.CLOSE, t("Cofnij: ${p.name}", "Take back: ${p.name}")) { act("DELETE", "/invites/${p.id}") } }
    }
    Card {
        Heading(Icon.GROUP, t("Członkowie", "Members"))
        for (j in clan.members) {
            val p = Person(j)
            val role = j.optString("role")
            PersonRow(p, clanRole(role) + if (j.optBoolean("online")) " · online" else "") {
                if (p.id != state.me?.id) More(p.name, listOfNotNull(
                    if (owner && role == "member") Option(t("Awansuj na oficera", "Make an officer")) { act("POST", "/members/${p.id}/role", JSONObject().put("role", "officer")) } else null,
                    if (owner && role == "officer") Option(t("Zdejmij z oficera", "Take the officer role away")) { act("POST", "/members/${p.id}/role", JSONObject().put("role", "member")) } else null,
                    if (owner) Option(t("Przekaż klan", "Hand the clan over")) {
                        sure = Sure(t("Przekazać klan: ${p.name}?", "Hand the clan over to ${p.name}?"), t("${p.name} zostanie założycielem, a Ty oficerem.", "${p.name} becomes the founder and you an officer."), t("Przekaż", "Hand over")) { act("POST", "/owner", JSONObject().put("user", p.id)) }
                    } else null,
                    if (clan.kicks(role)) Option(t("Wyrzuć z klanu", "Remove from the clan"), true) { sure = Sure(t("Wyrzucić ${p.name}?", "Remove ${p.name}?"), clan.name, t("Wyrzuć", "Remove")) { act("DELETE", "/members/${p.id}") } } else null,
                ))
            }
        }
    }
    if (owner) {
        var tag by remember(clan.tag) { mutableStateOf(clan.tag) }
        var name by remember(clan.name) { mutableStateOf(clan.name) }
        Card {
            Heading(Icon.EDIT, t("Nazwa i logo", "Name and logo"))
            Field(tag, "Tag") { tag = it.trim().take(5) }
            Field(name, t("Nazwa klanu", "Clan name")) { name = it.take(32) }
            if (tag != clan.tag || name.trim() != clan.name) Primary(t("Zapisz", "Save"), Modifier.fillMaxWidth()) { act("POST", "/rename", JSONObject().put("tag", tag).put("name", name.trim())) }
            Logo(clan.logo != null, { act("DELETE", "/mine/logo") }) { s, png -> s.clans.setLogo(png) }
        }
        Item(Icon.DELETE, t("Usuń klan", "Delete the clan"), t("Razem z czatem, dla wszystkich", "With its chat, for everyone")) {
            sure = Sure(t("Usunąć klan „${clan.name}”?", "Delete the clan “${clan.name}”?"), t("Klan i jego czat znikną dla wszystkich (osób: ${clan.members.size}). Tego nie da się cofnąć.", "The clan and its chat disappear for everyone (people: ${clan.members.size}). This cannot be undone."), t("Usuń", "Delete")) { act("DELETE", "/mine") }
        }
    } else Item(Icon.SIGN_OUT, t("Opuść klan", "Leave the clan"), t("Wrócisz tylko na zaproszenie", "You can come back only by invitation")) {
        sure = Sure(t("Opuścić klan „${clan.name}”?", "Leave the clan “${clan.name}”?"), t("Wrócisz tylko, gdy ktoś Cię znowu zaprosi.", "You come back only when someone invites you again."), t("Opuść", "Leave")) { act("POST", "/leave") }
    }
    Ask(sure) { sure = null }
}

/** Buttons that change or take off a logo. */
@Composable
internal fun MainActivity.Logo(has: Boolean, remove: () -> Unit, set: (Social, ByteArray) -> Unit) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) talk { set(it, logo(uri)) } }
    Row {
        TextButton({ pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(if (has) t("Zmień logo", "Change the logo") else t("Dodaj logo", "Add a logo")) }
        if (has) TextButton(remove) { Text(t("Usuń logo", "Remove the logo"), color = Bad) }
    }
}

// ---- parties

/** Parties one is in, and inviting a few friends to a server at once. */
@Composable
internal fun MainActivity.PartyCard(state: SocialState) {
    val s = social ?: return
    val parties by s.parties.state.collectAsState()
    var picking by remember { mutableStateOf(false) }
    if (parties.isEmpty() && state.friends.isEmpty()) return
    val me = state.me?.id
    Card {
        Heading(Icon.PARTY, t("Drużyna", "Party"))
        for (p in parties) {
            val mine = p.leader.id == me
            val answer = p.members.find { it.first.id == me }?.second
            Text(if (mine) t("Twoja drużyna · ${p.server}", "Your party · ${p.server}") else "${p.leader.name} · ${p.server}", fontWeight = FontWeight.Bold)
            Note(p.members.filter { it.first.id != p.leader.id }.joinToString { (who, status) ->
                "${who.name} (" + when (status) { "accepted" -> t("jest w drużynie", "in the party"); "declined" -> t("odmówił(a)", "declined"); "left" -> t("odszedł/odeszła", "left"); else -> t("zaproszony(-a)", "invited") } + ")"
            } + t(" · do ", " · until ") + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(p.expiresAt)))
            Row {
                if (mine || answer == "accepted") TextButton({ join(p.server) }) { Text(t("Wejdź na serwer", "Join the server")) }
                if (mine) TextButton({ talk { it.parties.disband(p) } }) { Text(t("Rozwiąż", "Disband"), color = Bad) }
                else if (answer == "accepted") TextButton({ talk { it.parties.answer(p.id, "leave") } }) { Text(t("Odejdź", "Leave"), color = Muted) }
                else if (answer == "invited") {
                    TextButton({ var yes = false; talk(after = { if (yes) join(p.server) }) { it.parties.answer(p.id, "accept"); yes = true } }) { Text(t("Dołącz", "Join")) }
                    TextButton({ talk { it.parties.answer(p.id, "decline") } }) { Text(t("Odmów", "Decline"), color = Muted) }
                }
            }
        }
        if (picking) {
            var picked by remember { mutableStateOf(emptySet<String>()) }
            var server by remember { mutableStateOf("") }
            // where this player was last, as the launcher on a PC suggests
            LaunchedEffect(Unit) { withContext(Dispatchers.IO) { try { LastPlace.of(profile.dir)?.server } catch (e: IOException) { null } }?.let { if (server.isEmpty()) server = it } }
            Note(t("Zaproś kilku znajomych naraz na jeden serwer (najwyżej ${Parties.MOST}).", "Invite a few friends at once to one server (${Parties.MOST} at most)."))
            Picks(state.friends.sortedBy { it.offline }, picked) { if (it.size <= Parties.MOST) picked = it }
            Field(server, t("Adres serwera", "Server address")) { server = it.trim().lowercase().take(260) }
            Primary(t("Zaproś drużynę", "Invite the party"), Modifier.fillMaxWidth()) {
                if (picked.isEmpty()) message = t("Wybierz przynajmniej jednego znajomego.", "Pick at least one friend.")
                else talk(t("Wysłano zaproszenia do drużyny.", "Party invitations sent.")) { it.parties.start(picked, server); picking = false }
            }
            TextButton({ picking = false }) { Text(t("Anuluj", "Cancel"), color = Muted) }
        } else if (state.friends.isNotEmpty()) TextButton({ picking = true }) { Text(t("Zaproś kilku znajomych na serwer", "Invite a few friends to a server")) }
    }
}

// ---- one's own Twitch and Kick channels

@Composable
internal fun MainActivity.StreamsCard(s: Social) {
    val mine = asked(s) { it.call("GET", "/v1/me/streams") }
    var state by remember { mutableStateOf<String?>(null) }
    val j = mine.value?.takeIf { it.optBoolean("enabled") } ?: return
    // the browser is in front meanwhile: the server says when the channel is linked
    LaunchedEffect(state) {
        val wait = state ?: return@LaunchedEffect
        repeat(100) {
            delay(3000)
            try {
                if (!withContext(Dispatchers.IO) { s.call("GET", "/v1/me/streams/poll?state=${WebText.enc(wait)}") }.optBoolean("pending")) { state = null; return@LaunchedEffect mine.again() }
            } catch (e: SocialError) {
                // no connection for a moment: once more
                if (e.code != "offline") { state = null; message = if (e.code == "already_linked") t("Ten kanał jest połączony z innym kontem SlashClient.", "This channel is linked to another SlashClient account.") else t("Nie udało się połączyć kanału.", "The channel could not be linked."); return@LaunchedEffect }
            }
        }
        state = null
    }
    fun name(p: String) = if (p == "kick") "Kick" else "Twitch"
    val accounts = j.optJSONArray("accounts").rows()
    Card {
        Heading(Icon.LIVE, t("Transmisje", "Streams"))
        Note(t("Gdy nadajesz, znajomi widzą przy Tobie LIVE.", "While you stream, friends see LIVE by your name."))
        for (a in accounts) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${name(a.optString("platform"))}: ${a.text("name").ifEmpty { a.optString("login") }}", Modifier.weight(1f))
            Tool(Icon.CLOSE, t("Odłącz ${name(a.optString("platform"))}", "Unlink ${name(a.optString("platform"))}")) { talk { it.call("DELETE", "/v1/me/streams/${a.optString("platform")}"); mine.again() } }
        }
        for (p in j.optJSONArray("platforms").words().filter { it == "twitch" || it == "kick" }) if (accounts.none { it.optString("platform") == p }) TextButton({
            talk { val r = it.call("POST", "/v1/me/streams/$p/start"); state = r.getString("state"); r.getString("url").let { u -> if (u.startsWith("https://")) runOnUiThread { open(u) } } }
        }) { Text(if (state != null) t("Czekam na przeglądarkę…", "Waiting for the browser…") else t("Połącz ${name(p)}", "Link ${name(p)}")) }
        if (accounts.isNotEmpty()) {
            val prefs = j.optJSONObject("prefs") ?: JSONObject()
            fun set(what: String, on: Boolean) = talk { it.call("POST", "/v1/me/streams/prefs", JSONObject().put(what, on)); mine.again() }
            Toggle(t("Pokazuj znajomym, że nadaję", "Show friends that I am live"), !prefs.optBoolean("hide")) { set("hide", !it) }
            Toggle(t("Powiadamiaj znajomych o początku transmisji", "Tell friends when I go live"), prefs.optBoolean("notify", true)) { set("notify", it) }
        }
    }
}
