package pl.slashclient.launcher

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

// Pages of one community besides its channels: people, and what its moderators and founder look after.

@Composable
internal fun MainActivity.CommunityPart(c: Community, channel: String, limits: JSONObject, part: String, go: (String) -> Unit) = when (part) {
    "members" -> Members(c)
    "pins" -> Pins(c, channel, go)
    "poll" -> NewPoll(c, channel, limits.optInt("pollOptions"), go)
    "requests" -> Requests(c)
    "reports" -> Reports(c)
    "links" -> Links(c)
    "slow" -> SlowMode(c, channel, go)
    "settings" -> CommunitySettings(c, limits)
    "channels" -> Channels(c)
    "roles" -> Roles(c)
    "bans" -> Bans(c)
    "log" -> ModerationLog(c)
    else -> AboutPage(c)
}

@Composable
private fun MainActivity.AboutPage(c: Community) = Page(c.name) {
    var sure by remember { mutableStateOf<Sure?>(null) }
    Card {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Emblem(c.logo, Icon.GROUP)
            Names(if (c.tag.isEmpty()) c.name else "#${c.tag}", "${roleName(c.role)} · ${people(c.members)}")
        }
        if (c.description.isNotEmpty()) Text(linked(c.description))
    }
    if (Parties.ADDRESS.matches(c.server)) Item(Icon.SERVERS, t("Serwer społeczności", "The community's server"), listOf(c.server, c.version, if (c.playing > 0) t("gra: ${c.playing}", "playing: ${c.playing}") else "").filter { it.isNotEmpty() }.joinToString(" · ") + t(" · dotknij, żeby zagrać", " · tap to play")) { join(c.server) }
    Choice(
        Icon.MUTED, t("Powiadomienia", "Notifications"), null,
        listOf("all" to t("Wszystkie wiadomości", "All messages"), "mentions" to t("Tylko wzmianki (@nick)", "Only mentions (@nick)"), "none" to t("Bez powiadomień", "None")), c.notify,
    ) { v -> talk { it.communities.act("POST", "/${c.id}/notify", JSONObject().put("notify", v)) } }
    // only a public one can be on a profile
    if (c.public) Card { Toggle(t("Pokazuj na moim profilu", "Show on my profile"), c.onProfile) { on -> talk { it.communities.act("POST", "/${c.id}/profile", JSONObject().put("show", on)) } } }
    if (c.role != "owner") Item(Icon.SIGN_OUT, t("Opuść społeczność", "Leave the community"), c.name) {
        sure = Sure(t("Opuścić społeczność „${c.name}”?", "Leave the community “${c.name}”?"), if (c.public) t("Możesz wrócić później.", "You can come back later.") else t("Wrócisz tylko na zaproszenie.", "You can come back only by invitation."), t("Opuść", "Leave")) {
            talk { it.communities.act("POST", "/${c.id}/leave"); screen = MainActivity.Screen.COMMUNITIES }
        }
    }
    Ask(sure) { sure = null }
}

@Composable
private fun MainActivity.Members(c: Community) = Page(t("Członkowie", "Members")) {
    val me = social?.me()
    var typed by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var most by remember { mutableStateOf(50) }
    var nick by remember { mutableStateOf("") }
    var sure by remember { mutableStateOf<Sure?>(null) }
    var ban by remember { mutableStateOf<Person?>(null) }
    LaunchedEffect(typed) { delay(350); query = typed.trim() }
    // pages of 50, one after another, so a big community does not come at once
    val found = asked(c.id, query, most) { s ->
        val all = mutableListOf<JSONObject>()
        var total: Int
        do {
            val res = s.communities.get("/${c.id}/members?q=${WebText.enc(query)}&offset=${all.size}&limit=50")
            total = res.optInt("total")
            val page = res.optJSONArray("members").rows()
            all += page
        } while (page.isNotEmpty() && all.size < minOf(total, most))
        all.distinctBy { it.optString("id") } to total
    }
    fun act(p: Person, method: String, what: String, body: JSONObject? = null, done: String? = null) = talk(done, { found.again() }) { it.communities.act(method, "/${c.id}/members/${p.id}$what", body) }
    if (c.can("invite")) Card {
        val sent = asked(c.id) { it.communities.get("/${c.id}/invites").optJSONArray("invites").rows().map(::Person) }
        Heading(Icon.INVITE, t("Zaproś do społeczności", "Invite to the community"))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Field(nick, t("Nick w SlashClient", "A SlashClient nick"), Modifier.weight(1f)) { nick = it.take(32) }
            Tool(Icon.SEND, t("Zaproś", "Invite"), look.light) {
                if (nick.isNotBlank()) talk(t("Wysłano zaproszenie.", "Invitation sent."), { sent.again() }) { it.communities.act("POST", "/${c.id}/invites", JSONObject().put("handle", nick.trim().removePrefix("@"))); nick = "" }
            }
        }
        for (p in sent.value.orEmpty()) PersonRow(p, t("czeka na odpowiedź", "waits for an answer")) { Tool(Icon.CLOSE, t("Cofnij: ${p.name}", "Take back: ${p.name}")) { talk(after = { sent.again() }) { it.communities.act("DELETE", "/${c.id}/invites/${p.id}") } } }
    }
    Field(typed, t("Szukaj członka", "Search members")) { typed = it.take(40); most = 50 }
    Waiting(found, found.value?.first?.isEmpty() == true, t("Nic nie pasuje.", "Nothing fits."))
    val (list, total) = found.value ?: return@Page
    Card {
        for (j in list) {
            val p = Person(j)
            val role = j.optString("role", "member")
            val custom = j.optJSONObject("customRole")
            val muted = j.optLong("mutedUntil").takeIf { it > System.currentTimeMillis() }
            val line = listOfNotNull(custom?.optString("name"), roleName(role), if (j.optBoolean("online")) "online" else null, muted?.let { t("wyciszony do ", "muted until ") + moment(it) }).joinToString(" · ")
            PersonRow(p, line) {
                if (p.id == me) return@PersonRow
                val roles = if (c.can("manageRoles", role, custom)) c.roles.orEmpty().filter(c::manages) else emptyList()
                More(p.name, buildList {
                    for (r in c.gives(role)) if (r != role) add(Option(t("Rola: ", "Role: ") + roleName(r)) { act(p, "POST", "/role", JSONObject().put("role", r)) })
                    for (r in roles) if (r.optString("id") != custom?.optString("id")) add(Option(t("Własna rola: ", "Own role: ") + r.optString("name")) { act(p, "POST", "/custom-role", JSONObject().put("role", r.optString("id"))) })
                    if (custom != null && roles.any { it.optString("id") == custom.optString("id") }) add(Option(t("Zabierz rolę: ", "Take the role: ") + custom.optString("name")) { act(p, "POST", "/custom-role", JSONObject().put("role", JSONObject.NULL)) })
                    if (c.can("mute", role, custom)) {
                        if (muted != null) add(Option(t("Zdejmij wyciszenie", "Unmute")) { act(p, "POST", "/mute", JSONObject().put("minutes", 0)) })
                        else for ((minutes, name) in listOf(5 to t("5 minut", "5 minutes"), 60 to t("1 godzinę", "1 hour"), 1440 to t("1 dzień", "1 day"), 10080 to t("1 tydzień", "1 week"))) add(Option(t("Wycisz na ", "Mute for ") + name) { act(p, "POST", "/mute", JSONObject().put("minutes", minutes)) })
                    }
                    if (c.role == "owner") add(Option(t("Przekaż społeczność", "Hand the community over")) {
                        sure = Sure(t("Przekazać społeczność: ${p.name}?", "Hand the community over to ${p.name}?"), t("${p.name} zostanie założycielem, a Ty administratorem.", "${p.name} becomes the founder and you an admin."), t("Przekaż", "Hand over")) { talk(after = { found.again() }) { it.communities.act("POST", "/${c.id}/owner", JSONObject().put("user", p.id)) } }
                    })
                    if (c.can("kick", role, custom)) add(Option(t("Wyrzuć", "Remove"), true) { sure = Sure(t("Wyrzucić ${p.name}?", "Remove ${p.name}?"), t("Może wrócić później. Żeby nie mógł, zbanuj.", "They can come back later. To prevent that, ban them."), t("Wyrzuć", "Remove")) { act(p, "DELETE", "") } })
                    if (c.can("ban", role, custom)) add(Option(t("Zbanuj", "Ban"), true) { ban = p })
                })
            }
        }
        if (list.size < total) TextButton({ most += 50 }) { Text(t("Pokaż więcej (${list.size} z $total)", "Show more (${list.size} of $total)")) }
    }
    ban?.let { p ->
        var why by remember { mutableStateOf("") }
        Form(t("Zbanować ${p.name}?", "Ban ${p.name}?"), t("Zbanuj", "Ban"), { ban = null; talk(after = { found.again() }) { it.communities.act("POST", "/${c.id}/bans", JSONObject().put("user", p.id).put("reason", why.trim())) } }, { ban = null }) {
            Note(t("Wypadnie ze społeczności i nie wróci, dopóki nie zdejmiesz bana.", "They leave the community and cannot come back until you lift the ban."))
            Field(why, t("Powód (widzą go moderatorzy)", "Reason (moderators see it)")) { why = it.take(200) }
        }
    }
    Ask(sure) { sure = null }
}

@Composable
private fun MainActivity.Pins(c: Community, channel: String, go: (String) -> Unit) = Page(t("Przypięte wiadomości", "Pinned messages")) {
    val pins = asked(channel) { it.communities.get("/${c.id}/channels/$channel/pins").optJSONArray("pins").rows() }
    Waiting(pins, pins.value?.isEmpty() == true, t("Nic tu nie przypięto.", "Nothing is pinned here."))
    for (pin in pins.value.orEmpty()) {
        val p = Post(pin.getJSONObject("message"))
        Card {
            Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = t("Pokaż wiadomość", "Show the message")) { jump = channel to p.id; go("") }, Arrangement.spacedBy(4.dp)) {
                Text("${p.name} · ${moment(p.at)}", fontWeight = FontWeight.Bold)
                Text(p.short(), maxLines = 6, overflow = TextOverflow.Ellipsis)
                Note(t("Przypięte przez: ", "Pinned by: ") + pin.optJSONObject("by")?.optString("name"))
            }
            if (c.can("pin")) TextButton({ talk(after = { pins.again() }) { it.communities.change(p, "POST", "/pin", JSONObject().put("pinned", false)) } }) { Text(t("Odepnij", "Unpin")) }
        }
    }
}

@Composable
private fun MainActivity.NewPoll(c: Community, channel: String, most: Int, go: (String) -> Unit) = Page(t("Nowa ankieta", "New poll")) {
    var question by remember { mutableStateOf("") }
    val answers = remember { mutableStateListOf("", "") }
    var multiple by remember { mutableStateOf(false) }
    var hours by remember { mutableStateOf(0) }
    Card {
        Field(question, t("Pytanie", "Question")) { question = it.take(200) }
        answers.forEachIndexed { i, a ->
            Field(a, t("Odpowiedź ${i + 1}", "Answer ${i + 1}")) { v ->
                answers[i] = v.take(80)
                // a new empty line comes as the last one is filled
                if (i == answers.lastIndex && v.isNotBlank() && answers.size < most) answers.add("")
            }
        }
        Toggle(t("Można wybrać kilka", "Several can be picked"), multiple) { multiple = it }
        Note(t("Koniec", "End"))
        Chips(listOf(0 to t("bez terminu", "no end"), 1 to "1 h", 6 to "6 h", 24 to t("1 dzień", "1 day"), 72 to t("3 dni", "3 days"), 168 to t("7 dni", "7 days")), hours) { hours = it }
        Primary(t("Wyślij ankietę", "Send the poll"), Modifier.fillMaxWidth()) {
            val list = answers.map { it.trim() }.filter { it.isNotEmpty() }
            if (question.isBlank() || list.size < 2 || list.distinctBy { it.lowercase() }.size < list.size) message = t("Wpisz pytanie i co najmniej dwie różne odpowiedzi.", "Type a question and at least two different answers.")
            else talk {
                val poll = JSONObject().put("question", question.trim()).put("options", JSONArray(list)).put("multiple", multiple)
                if (hours > 0) poll.put("endsAt", System.currentTimeMillis() + hours * 3_600_000L)
                it.communities.send(Room(c.id, channel), JSONObject().put("poll", poll).put("lang", t("pl", "en")))
                go("")
            }
        }
    }
}

@Composable
private fun MainActivity.Requests(c: Community) = Page(t("Prośby o dołączenie", "Requests to join")) {
    val asks = asked(c.id, c.pending) { it.communities.get("/${c.id}/requests").optJSONArray("requests").rows() }
    Waiting(asks, asks.value?.isEmpty() == true, t("Nikt nie czeka.", "Nobody waits."))
    if (!asks.value.isNullOrEmpty()) Card {
        for (j in asks.value.orEmpty()) {
            val p = Person(j)
            fun answer(what: String) = talk(after = { asks.again() }) { it.communities.act("POST", "/${c.id}/requests/${p.id}/$what") }
            PersonRow(p, "@${p.handle} · ${ago(j.optLong("at"))}") {
                Tool(Icon.DONE, t("Przyjmij: ${p.name}", "Accept: ${p.name}"), look.light) { answer("accept") }
                Tool(Icon.CLOSE, t("Odrzuć: ${p.name}", "Decline: ${p.name}")) { answer("decline") }
            }
        }
    }
}

@Composable
private fun MainActivity.Reports(c: Community) = Page(t("Zgłoszenia wiadomości", "Reported messages")) {
    val reports = asked(c.id, c.reports) { it.communities.get("/${c.id}/reports").optJSONArray("reports").rows() }
    Note(t("Zgłoszenia widzą też administratorzy SlashClient.", "SlashClient's admins see the reports too."))
    Waiting(reports, reports.value?.isEmpty() == true, t("Brak zgłoszeń.", "No reports."))
    for (r in reports.value.orEmpty()) Card {
        val m = r.getJSONObject("message")
        val there = m.optJSONObject("current")?.optBoolean("deleted") == false
        Text("${m.optJSONObject("author")?.optString("name") ?: "?"}: ${gifless(m.text("text"))}")
        Note(t("Zgłasza: ", "Reported by: ") + r.optJSONObject("reporter")?.optString("name") + (r.optInt("count") - 1).let { if (it > 0) t(" (i $it innych)", " (and $it more)") else "" } + " · " + r.text("reason").ifEmpty { t("bez powodu", "no reason") })
        fun solve(action: String) = talk(after = { reports.again() }) { it.communities.act("POST", "/${c.id}/reports/${r.optString("id")}/resolve", JSONObject().put("action", action)) }
        Row {
            TextButton({ solve("dismiss") }) { Text(t("Odrzuć zgłoszenie", "Dismiss")) }
            if (there) TextButton({ solve("delete") }) { Text(t("Usuń wiadomość", "Delete the message"), color = Bad) }
        }
    }
}

@Composable
private fun MainActivity.Links(c: Community) = Page(t("Linki zaproszeń", "Invite links")) {
    val links = asked(c.id) { it.communities.get("/${c.id}/links") }
    var minutes by remember { mutableStateOf(10080) }
    var uses by remember { mutableStateOf(0) }
    Waiting(links)
    val now = links.value ?: return@Page
    Card {
        Heading(Icon.LINK, t("Nowy link", "New link"))
        Note(t("Kto go dostanie, dołącza od razu, także do prywatnej społeczności.", "Whoever gets it joins at once, also a private community."))
        Pick(t("Ważny", "Works for"), life(minutes), Modifier.fillMaxWidth(), now.optJSONArray("expiries").words().mapNotNull { it.toIntOrNull() }.map { m -> life(m) to { minutes = m } })
        Pick(t("Ile osób", "How many people"), if (uses == 0) t("bez limitu", "no limit") else "$uses", Modifier.fillMaxWidth(), now.optJSONArray("uses").words().mapNotNull { it.toIntOrNull() }.map { n -> (if (n == 0) t("bez limitu", "no limit") else "$n") to { uses = n } })
        Primary(t("Utwórz link", "Make the link"), Modifier.fillMaxWidth()) { talk(after = { links.again() }) { it.communities.act("POST", "/${c.id}/links", JSONObject().put("minutes", minutes).put("uses", uses)) } }
    }
    for (l in now.optJSONArray("links").rows()) Card {
        Text(l.optString("url"), color = look.light)
        Note(t("Użyto: ", "Used: ") + l.optInt("uses") + (if (l.optInt("maxUses") > 0) " / ${l.optInt("maxUses")}" else "") + (if (l.optLong("expiresAt") > 0) t(" · do ", " · until ") + moment(l.optLong("expiresAt")) else ""))
        Row {
            TextButton({ copy(l.optString("url")) }) { Text(t("Kopiuj", "Copy")) }
            TextButton({ talk(after = { links.again() }) { it.communities.act("DELETE", "/${c.id}/links/${l.optString("code")}") } }) { Text(t("Wyłącz link", "Turn the link off"), color = Bad) }
        }
    }
}

private fun life(minutes: Int) = if (minutes == 0) t("bez terminu", "for good") else if (minutes < 1440) wait(minutes * 60) else t("${minutes / 1440} dni", "${minutes / 1440} days")

@Composable
private fun MainActivity.SlowMode(c: Community, channel: String, go: (String) -> Unit) = Page(t("Tryb powolny", "Slow mode")) {
    val ch = c.channels.find { it.id == channel } ?: return@Page
    Choice(Icon.CHANNEL, ch.name, t("Co ile każdy członek może napisać na tym kanale. Moderatorów to nie dotyczy.", "How often each member can write in this channel. Moderators are not held."), listOf(0, 5, 10, 30, 60, 300, 900, 3600).map { it to if (it == 0) t("Wyłączony", "Off") else wait(it) }, ch.slowMode) { v ->
        talk { it.communities.act("POST", "/${c.id}/channels/$channel/slowmode", JSONObject().put("seconds", v)); go("") }
    }
}

@Composable
private fun MainActivity.CommunitySettings(c: Community, limits: JSONObject) = Page(t("Ustawienia społeczności", "Community settings")) {
    var sure by remember { mutableStateOf<Sure?>(null) }
    var server by remember(c.server) { mutableStateOf(c.server) }
    var hint by remember(c.server) { mutableStateOf(c.version) }
    Card { About(c, limits, t("Zapisz", "Save")) { body -> talk(t("Zapisano.", "Saved.")) { it.communities.act("POST", "/${c.id}/settings", body) } } }
    Card {
        Heading(Icon.IMAGE, "Logo")
        Logo(c.logo != null, { talk { it.communities.act("DELETE", "/${c.id}/logo") } }) { s, png -> s.communities.setLogo(c.id, png) }
    }
    Card {
        Heading(Icon.SERVERS, t("Serwer społeczności", "The community's server"))
        Field(server, t("Adres (puste: bez serwera)", "Address (empty: no server)")) { server = it.trim().take(260) }
        Field(hint, t("Wersja gry (opcjonalnie)", "Game version (optional)")) { hint = it.take(10) }
        if (server != c.server || hint != c.version) Primary(t("Zapisz serwer", "Save the server"), Modifier.fillMaxWidth()) { talk { it.communities.act("POST", "/${c.id}/server", JSONObject().put("address", server).put("version", hint.trim())) } }
    }
    if (c.role == "owner") Item(Icon.DELETE, t("Usuń społeczność", "Delete the community"), t("Razem z całym czatem, dla wszystkich", "With all its chat, for everyone")) {
        sure = Sure(t("Usunąć „${c.name}”?", "Delete “${c.name}”?"), t("Społeczność i cały jej czat znikną dla wszystkich (osób: ${c.members}). Żeby odejść bez usuwania, przekaż ją komuś na liście członków. Usunięcia nie da się cofnąć.", "The community and all its chat disappear for everyone (people: ${c.members}). To leave without deleting, hand it over to someone in the member list. Deleting cannot be undone."), t("Usuń", "Delete")) {
            talk { it.communities.act("DELETE", "/${c.id}"); screen = MainActivity.Screen.COMMUNITIES }
        }
    }
    Ask(sure) { sure = null }
}

/** Things to tick; what they are called by the ids. */
@Composable
private fun Ticks(list: List<Pair<String, String>>, on: Set<String>, set: (Set<String>) -> Unit) {
    for ((id, name) in list) Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { set(if (id in on) on - id else on + id) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(id in on, null, Modifier.padding(10.dp))
        Text(name)
    }
}

internal fun JSONArray?.up(i: Int): JSONObject = rows().map { it.getString("id") }.toMutableList().let { ids -> ids.add(i - 1, ids.removeAt(i)); JSONObject().put("order", JSONArray(ids)) }

@Composable
private fun MainActivity.Channels(c: Community) = Page(t("Kanały", "Channels")) {
    val all = asked(c.id) { it.communities.get("/${c.id}/channels") }
    // an empty one: a new channel
    var open by remember { mutableStateOf<JSONObject?>(null) }
    var sure by remember { mutableStateOf<Sure?>(null) }
    Waiting(all)
    val now = all.value ?: return@Page
    val list = now.optJSONArray("channels").rows()
    Card {
        list.forEachIndexed { i, j ->
            val ch = Channel(j)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (ch.kind == "announcements") Icon.NOTICE else if (ch.closed) Icon.LOCK else Icon.CHANNEL, look.light)
                Text(ch.name, Modifier.weight(1f).padding(start = 8.dp), fontWeight = FontWeight.Bold)
                if (i > 0) Tool(Icon.RISE, t("Wyżej: ${ch.name}", "Move up: ${ch.name}")) { talk(after = { all.again() }) { it.communities.act("POST", "/${c.id}/channels/order", now.optJSONArray("channels").up(i)) } }
                Tool(Icon.EDIT, t("Zmień: ${ch.name}", "Change: ${ch.name}")) { open = j }
                if (ch.kind == "custom") Tool(Icon.DELETE, t("Usuń: ${ch.name}", "Delete: ${ch.name}")) {
                    sure = Sure(t("Usunąć kanał „${ch.name}”?", "Delete the channel “${ch.name}”?"), t("Znikną wszystkie jego wiadomości. Tego nie da się cofnąć.", "All its messages disappear. This cannot be undone."), t("Usuń", "Delete")) { talk(after = { all.again() }) { it.communities.act("DELETE", "/${c.id}/channels/${ch.id}") } }
                }
            }
        }
        if (list.size < now.optInt("limit")) TextButton({ open = JSONObject() }) { Text(t("Nowy kanał", "New channel")) }
    }
    open?.let { j ->
        val new = !j.has("id")
        val custom = new || j.optString("kind") == "custom"
        var name by remember(j) { mutableStateOf(j.text("name")) }
        var read by remember(j) { mutableStateOf(j.optString("readRole", "member")) }
        var write by remember(j) { mutableStateOf(j.optString("postRole", "member")) }
        var readers by remember(j) { mutableStateOf(j.optJSONArray("readRoles").words().toSet()) }
        var writers by remember(j) { mutableStateOf(j.optJSONArray("writeRoles").words().toSet()) }
        val own = now.optJSONArray("roles").rows().map { it.optString("id") to it.optString("name") }
        val from = listOf("member" to t("Wszyscy", "Everyone"), "moderator" to t("Moderatorzy i wyżej", "Moderators and up"), "admin" to t("Tylko administratorzy", "Only admins"))
        Form(if (new) t("Nowy kanał", "New channel") else Channel(j).name, t("Zapisz", "Save"), {
            val body = JSONObject().put("postRole", write).put("writeRoles", JSONArray(writers))
            // the two every community has keep their names and stay open to everyone
            if (custom) body.put("name", name.trim()).put("readRole", read).put("readRoles", JSONArray(readers))
            talk(after = { all.again() }) { it.communities.act("POST", "/${c.id}/channels" + if (new) "" else "/${j.optString("id")}", body); open = null }
        }, { open = null }) {
            if (custom) {
                Field(name, t("Nazwa: 2–24 litery, cyfry, - i _", "Name: 2–24 letters, digits, - and _")) { name = it.take(24) }
                Note(t("Kto czyta", "Who reads"))
                Chips(from, read) { read = it }
                if (read != "member") Ticks(own, readers) { readers = it }
            }
            Note(t("Kto pisze", "Who writes"))
            Chips(from, write) { write = it }
            if (write != "member") Ticks(own, writers) { writers = it }
        }
    }
    Ask(sure) { sure = null }
}

private fun permission(p: String) = when (p) {
    "postReadOnly" -> t("Pisanie w kanałach tylko do odczytu", "Writing in read-only channels")
    "pin" -> t("Przypinanie wiadomości", "Pinning messages")
    "deleteMessage" -> t("Usuwanie wiadomości", "Deleting messages")
    "mute" -> t("Wyciszanie", "Muting")
    "kick" -> t("Wyrzucanie", "Removing members")
    "ban" -> t("Banowanie", "Banning")
    "invite" -> t("Zapraszanie", "Inviting")
    "requests" -> t("Przyjmowanie próśb", "Accepting requests")
    "reports" -> t("Zgłoszenia", "Reports")
    "log" -> t("Dziennik moderacji", "Moderation log")
    "slowMode" -> t("Tryb powolny", "Slow mode")
    "manageChannels" -> t("Zarządzanie kanałami", "Managing channels")
    "manageRoles" -> t("Zarządzanie rolami", "Managing roles")
    else -> p
}

private val colors = listOf("#f87171", "#fb923c", "#facc15", "#4ade80", "#22d3ee", "#60a5fa", "#a78bfa", "#f472b6", "#94a3b8")

@Composable
private fun MainActivity.Roles(c: Community) = Page(t("Role", "Roles")) {
    val all = asked(c.id) { it.communities.get("/${c.id}/roles") }
    var open by remember { mutableStateOf<JSONObject?>(null) }
    var sure by remember { mutableStateOf<Sure?>(null) }
    Note(t("Rola daje nazwę i kolor przy nicku oraz dodatkowe uprawnienia. Nadasz ją na liście członków; wyższa stoi nad niższą.", "A role gives a name and a colour by the nick, and more permissions. Give it in the member list; a higher one stands above a lower one."))
    Waiting(all)
    val now = all.value ?: return@Page
    val list = now.optJSONArray("roles").rows()
    Card {
        if (list.isEmpty()) Note(t("Nie ma jeszcze własnych ról.", "There are no roles of its own yet."))
        list.forEachIndexed { i, r ->
            val name = r.optString("name")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, color = colorOf(r), fontWeight = FontWeight.Bold)
                    Note(people(r.optInt("members")))
                }
                if (!r.optBoolean("manage")) return@Row
                if (i > 0 && rank(c.role) >= 2) Tool(Icon.RISE, t("Wyżej: $name", "Move up: $name")) { talk(after = { all.again() }) { it.communities.act("POST", "/${c.id}/roles/order", now.optJSONArray("roles").up(i)) } }
                Tool(Icon.EDIT, t("Zmień: $name", "Change: $name")) { open = r }
                Tool(Icon.DELETE, t("Usuń: $name", "Delete: $name")) {
                    sure = Sure(t("Usunąć rolę „$name”?", "Delete the role “$name”?"), t("Straci ją każdy, kto ją ma.", "Everyone who has it loses it."), t("Usuń", "Delete")) { talk(after = { all.again() }) { it.communities.act("DELETE", "/${c.id}/roles/${r.optString("id")}") } }
                }
            }
        }
        if (list.size < now.optInt("limit")) TextButton({ open = JSONObject() }) { Text(t("Nowa rola", "New role")) }
    }
    open?.let { r ->
        val new = !r.has("id")
        var name by remember(r) { mutableStateOf(r.text("name")) }
        var color by remember(r) { mutableStateOf(r.text("color").ifEmpty { colors[5] }) }
        var can by remember(r) { mutableStateOf(r.optJSONArray("permissions").words().toSet()) }
        // nobody gives what they do not have
        val mine = now.optJSONArray("permissions").rows().filter { it.optBoolean("mine") }.map { it.optString("id") }
        Form(if (new) t("Nowa rola", "New role") else r.optString("name"), t("Zapisz", "Save"), {
            talk(after = { all.again() }) { it.communities.act("POST", "/${c.id}/roles" + if (new) "" else "/${r.optString("id")}", JSONObject().put("name", name.trim()).put("color", color).put("permissions", JSONArray(can))); open = null }
        }, { open = null }) {
            Field(name, t("Nazwa roli", "Role name")) { name = it.take(24) }
            Row { for (x in (colors + color).distinct()) Text(if (x == color) "◉" else "●", Modifier.weight(1f).clickable(role = Role.RadioButton, onClickLabel = x) { color = x }.padding(vertical = 10.dp), colorOf(JSONObject().put("color", x))) }
            Ticks(mine.map { it to permission(it) }, can) { can = it }
        }
    }
    Ask(sure) { sure = null }
}

@Composable
private fun MainActivity.Bans(c: Community) = Page(t("Bany", "Bans")) {
    val bans = asked(c.id) { it.communities.get("/${c.id}/bans").optJSONArray("bans").rows() }
    Waiting(bans, bans.value?.isEmpty() == true, t("Nikt nie ma bana.", "Nobody is banned."))
    if (!bans.value.isNullOrEmpty()) Card {
        for (j in bans.value.orEmpty()) {
            val p = Person(j)
            PersonRow(p, j.text("reason").ifEmpty { moment(j.optLong("at")) }) { TextButton({ talk(after = { bans.again() }) { it.communities.act("DELETE", "/${c.id}/bans/${p.id}") } }) { Text(t("Zdejmij", "Lift")) } }
        }
    }
}

/** What someone did, as the log says it: "Ala wyrzuca Bartka". */
private fun deed(action: String) = when (action) {
    "create" -> t("zakłada społeczność", "starts the community")
    "join", "link_join" -> t("dołącza", "joins")
    "accept" -> t("przyjmuje prośbę", "accepts the request")
    "decline" -> t("odrzuca prośbę", "declines the request")
    "leave" -> t("odchodzi", "leaves")
    "kick" -> t("wyrzuca", "removes")
    "ban" -> t("banuje", "bans")
    "unban" -> t("zdejmuje bana", "lifts the ban")
    "mute" -> t("wycisza", "mutes")
    "unmute" -> t("zdejmuje wyciszenie", "unmutes")
    "role", "member_role" -> t("zmienia rolę", "changes the role")
    "transfer" -> t("przekazuje społeczność", "hands the community over")
    "heir" -> t("przejmuje społeczność", "takes the community over")
    "invite" -> t("zaprasza", "invites")
    "edit" -> t("zmienia ustawienia", "changes the settings")
    "logo", "logo_remove" -> t("zmienia logo", "changes the logo")
    "message_delete" -> t("usuwa wiadomość", "deletes a message")
    "report_delete" -> t("usuwa zgłoszoną wiadomość", "deletes a reported message")
    "report_dismiss" -> t("odrzuca zgłoszenie", "dismisses a report")
    "image_delete" -> t("usuwa zdjęcie", "deletes a picture")
    "pin" -> t("przypina wiadomość", "pins a message")
    "unpin" -> t("odpina wiadomość", "unpins a message")
    "poll_close" -> t("zamyka ankietę", "ends a poll")
    "slowmode" -> t("zmienia tryb powolny", "changes slow mode")
    "channel_create" -> t("tworzy kanał", "makes a channel")
    "channel_edit", "channel_order" -> t("zmienia kanały", "changes channels")
    "channel_delete" -> t("usuwa kanał", "deletes a channel")
    "role_create" -> t("tworzy rolę", "makes a role")
    "role_edit", "role_order" -> t("zmienia role", "changes roles")
    "role_delete" -> t("usuwa rolę", "deletes a role")
    "link_create" -> t("tworzy link z zaproszeniem", "makes an invite link")
    "link_revoke" -> t("wyłącza link z zaproszeniem", "turns off an invite link")
    "server" -> t("zmienia serwer społeczności", "changes the community's server")
    "media_limits" -> t("zmienia limity multimediów", "changes media limits")
    else -> t("(administracja) ", "(administration) ") + action
}

@Composable
private fun MainActivity.ModerationLog(c: Community) = Page(t("Dziennik moderacji", "Moderation log")) {
    var group by remember { mutableStateOf("") }
    var pages by remember { mutableStateOf(1) }
    val log = asked(c.id, group, pages) { s ->
        val all = mutableListOf<JSONObject>()
        var more = true
        repeat(pages) {
            if (!more) return@repeat
            val res = s.communities.get("/${c.id}/log?limit=50" + (all.lastOrNull()?.let { "&before=${it.optLong("id")}" } ?: "") + if (group.isEmpty()) "" else "&group=$group")
            all += res.optJSONArray("log").rows()
            more = res.optBoolean("more")
        }
        all to more
    }
    Chips(listOf("" to t("Wszystko", "All"), "moderation" to t("Moderacja", "Moderation"), "roles" to t("Role", "Roles"), "settings" to t("Ustawienia i kanały", "Settings and channels"), "members" to t("Członkowie", "Members")), group) { group = it; pages = 1 }
    Waiting(log, log.value?.first?.isEmpty() == true, t("Nic tu jeszcze nie ma.", "There is nothing here yet."))
    val (list, more) = log.value ?: return@Page
    for (e in list) Column {
        Text("${e.text("byName").ifEmpty { t("Administracja", "Administration") }} ${deed(e.optString("action"))} ${e.text("targetName")}${e.text("detail").let { if (it.isEmpty()) "" else " ($it)" }}")
        Note(moment(e.optLong("at")))
    }
    if (more) TextButton({ pages++ }) { Text(t("Pokaż wcześniejsze", "Show earlier ones")) }
}
