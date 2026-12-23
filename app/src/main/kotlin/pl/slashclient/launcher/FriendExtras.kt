package pl.slashclient.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A rank's badge next to a nick: the Slash logo in the rank's colour, or the rank's own picture (rankBadge.ts on a PC). */
class Rank private constructor(j: JSONObject) {
    val id: String = j.getString("id")
    val name: String = t(j.optString("name"), j.text("nameEn").ifEmpty { j.optString("name") })
    val color = j.optString("color").takeIf { Regex("#[0-9a-fA-F]{6}").matches(it) }?.let { Color(android.graphics.Color.parseColor(it)) } ?: Color.White
    val icon = j.text("icon").takeIf { Regex("/v1/ranks/[\\w-]+/logo\\.png(\\?v=[\\w.-]+)?").matches(it) }

    companion object {
        fun of(j: JSONObject?) = if (j == null || j.text("id").isEmpty()) null else Rank(j)
    }
}

/** What a friend started that is worth telling: online, or in a game; the same rules as friendActivity.ts on a PC. */
class PlayingWatch {
    private class Seen(var online: Boolean, var playing: Boolean, var lastOnline: Long, var lastPlaying: Long, var toldOnline: Long = 0, var toldPlaying: Long = 0)
    private val seen = HashMap<String, Seen>()

    private fun online(p: JSONObject) = p.optString("status") != "offline"
    private fun playing(p: JSONObject) = online(p) && p.optJSONObject("activity")?.optString("kind").let { it == "singleplayer" || it == "server" }

    /** The list loaded: who is there already is no news. */
    @Synchronized
    fun know(id: String, p: JSONObject, now: Long = System.currentTimeMillis()) {
        val s = seen[id]
        val on = online(p)
        val plays = playing(p)
        seen[id] = Seen(on, plays, if (on) now else s?.lastOnline ?: 0, if (plays) now else s?.lastPlaying ?: 0, s?.toldOnline ?: 0, s?.toldPlaying ?: 0)
    }

    /** "online", "playing" or null for nothing new. */
    @Synchronized
    fun update(id: String, p: JSONObject, now: Long = System.currentTimeMillis()): String? {
        val s = seen[id] ?: return null.also { know(id, p, now) }
        val on = online(p)
        val plays = playing(p)
        val news = when {
            plays && !s.playing && now - s.lastPlaying >= RECONNECT && now - s.toldPlaying >= COOLDOWN -> "playing".also { s.toldPlaying = now }
            on && !s.online && !plays && now - s.lastOnline >= RECONNECT && now - s.toldOnline >= COOLDOWN -> "online".also { s.toldOnline = now }
            else -> null
        }
        if (s.online || on) s.lastOnline = now
        if (s.playing || plays) s.lastPlaying = now
        s.online = on
        s.playing = plays
        return news
    }

    companion object {
        const val RECONNECT = 3 * 60_000L
        const val COOLDOWN = 10 * 60_000L
    }
}

// ---- names

private const val BADGE = "M388 295h62v62h-62zM450 295h62v62h-62zM512 295h62v62h-62zM574 295h62v62h-62zM326 357h62v62h-62zM388 357h62v62h-62zM574 357h62v62h-62zM636 357h62v62h-62zM326 419h62v62h-62zM388 419h62v62h-62zM388 481h62v62h-62zM450 481h62v62h-62zM512 481h62v62h-62zM574 481h62v62h-62zM574 543h62v62h-62zM636 543h62v62h-62zM326 605h62v62h-62zM388 605h62v62h-62zM574 605h62v62h-62zM636 605h62v62h-62zM388 667h62v62h-62zM450 667h62v62h-62zM512 667h62v62h-62zM574 667h62v62h-62z"
private val badge by lazy { PathParser().parsePathString(BADGE).toPath() }
// the logo's cut across the middle: each half moved a little (img/badge.svg on a PC)
private val halves = listOf(
    -9f to Path().apply { moveTo(0f, 0f); lineTo(1002.8f, 0f); lineTo(0f, 1002.8f); close() },
    9f to Path().apply { moveTo(1045.2f, 0f); lineTo(2000f, 0f); lineTo(2000f, 2000f); lineTo(0f, 2000f); lineTo(0f, 1045.2f); close() },
)

@Composable
internal fun MainActivity.RankBadge(r: Rank) {
    if (r.icon != null) return Shot(social?.server + r.icon, Modifier.semantics { contentDescription = r.name }.size(16.dp), r.name)
    SlashMark(r.name, r.color)
}

/** The Slash logo players have next to their nicks. */
@Composable
internal fun SlashMark(name: String, color: Color) {
    Canvas(Modifier.semantics { contentDescription = name }.size(13.dp, 15.dp)) {
        withTransform({ scale(size.height / 472, size.height / 472, Offset.Zero); translate(-308f, -276f) }) {
            for ((by, half) in halves) withTransform({ translate(by, -by) }) { clipPath(half) { drawPath(badge, color) } }
        }
    }
}

/** A nick with what goes before it: the rank and the clan's tag, as on a PC. */
@Composable
internal fun MainActivity.Nick(name: String, rank: Rank?, clan: String = "") = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    if (rank != null) RankBadge(rank)
    if (clan.isNotEmpty()) Text("[$clan]", color = look.light, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    Text(name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// ---- the player at the top of the page

/** One's own face with the dot; a tap on it picks the status. */
@Composable
internal fun MainActivity.OwnFace(me: Person, state: SocialState) = Box {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.clickable(role = Role.Button, onClickLabel = t("Zmień status", "Change the status")) { open = true }) { Face(me, statusColor(state.status)) }
    DropdownMenu(open, { open = false }, containerColor = Panel) {
        for (s in STATUSES) DropdownMenuItem(
            { Text(statusName(s), fontWeight = if (s == state.status) FontWeight.Bold else null) },
            { open = false; lifecycleScope.launch(Dispatchers.IO) { social?.setStatus(s) } },
            leadingIcon = { Canvas(Modifier.size(12.dp)) { drawCircle(statusColor(s)) } },
        )
    }
}

internal val STATUSES = listOf("online", "away", "busy", "invisible")
internal fun statusColor(s: String) = when (s) { "away" -> Gold; "busy" -> Color(0xFFEF4444); "invisible" -> Faint; else -> Online }

// ---- what can be done with a friend, in the list and in the chat

@Composable
internal fun MainActivity.FriendMenu(f: Friend, state: SocialState) {
    var sure by remember { mutableStateOf<Sure?>(null) }
    var inviting by remember { mutableStateOf(false) }
    val a = f.presence.optJSONObject("activity")
    val server = a?.optString("server")?.takeIf { !f.offline && a.optString("kind") == "server" && Parties.ADDRESS.matches(it) }
    More(t("Więcej: ${f.name}", "More: ${f.name}"), listOfNotNull(
        server?.let { Option(t("Dołącz: $it", "Join: $it")) { joinAs(f.name, it, a.optString("version").substringBefore(" · "), { s -> sure = s }) } },
        if (f.offline || !f.presence.optBoolean("lan")) null else Option(t("Dołącz do świata", "Join the world")) {
            joinAs(f.name, "", a?.optString("version").orEmpty().substringBefore(" · "), { s -> sure = s }) { social?.let { join(it.friendsWorld(f.id)) } }
        },
        f.stream?.let { Option(t("Oglądaj", "Watch")) { open(it.url) } },
        Option(t("Zaproś do gry", "Invite to play")) { inviting = true },
        if ("profiles" in state.off) null else Option(t("Profil i osiągnięcia", "Profile and achievements")) { player = f; screen = MainActivity.Screen.REWARDS },
        Option(t("Kopiuj nick", "Copy the nick")) { copy(f.handle); message = t("Skopiowano: @${f.handle}", "Copied: @${f.handle}") },
        if (f.unread > 0) Option(t("Oznacz jako przeczytane", "Mark as read")) { talk { it.read(f.id, false) } } else null,
        Option(if (f.muted) t("Wyłącz wyciszenie", "Unmute") else t("Wycisz powiadomienia", "Mute notifications")) { talk { it.mute(f, !f.muted) } },
        Option(t("Usuń ze znajomych", "Remove from friends"), true) {
            sure = Sure(t("Usunąć ${f.name} ze znajomych?", "Remove ${f.name} from friends?"), t("Znikniecie sobie nawzajem z list znajomych. Zaproszenie możesz wysłać ponownie w każdej chwili.", "You both disappear from each other's lists. You can invite again at any time."), t("Usuń", "Remove")) { talk { it.remove(f) } }
        },
        if (state.blocked == null) null else Option(t("Zablokuj", "Block"), true) {
            sure = Sure(t("Zablokować ${f.name}?", "Block ${f.name}?"), t("Znikniecie sobie nawzajem z list znajomych i ta osoba nie zaprosi Cię ponownie. Odblokować możesz na dole strony Znajomi.", "You both disappear from each other's lists and they cannot invite you again. You can unblock them at the bottom of the Friends page."), t("Zablokuj", "Block")) { talk { it.block(f) } }
        },
    ))
    Ask(sure) { sure = null }
    if (inviting) InviteToPlay(f) { inviting = false }
}

/** Joins where a friend plays; asks first when the chosen profile has another version of the game. */
private fun MainActivity.joinAs(name: String, server: String, theirs: String, ask: (Sure) -> Unit, go: () -> Unit = { join(server) }) {
    if (theirs.isEmpty() || theirs == profile.version) return go()
    ask(Sure(t("Inna wersja gry", "Another version of the game"), t("$name gra w wersji $theirs, a Twój wybrany profil ma ${profile.version}. Serwer może Cię nie wpuścić. Profil zmienisz na stronie głównej.", "$name plays version $theirs and your chosen profile has ${profile.version}. The server may not let you in. You can change the profile on the start page."), t("Dołącz", "Join"), go))
}

@Composable
private fun MainActivity.InviteToPlay(f: Friend, close: () -> Unit) {
    var address by remember { mutableStateOf("") }
    // where the player was last, as on a PC
    LaunchedEffect(Unit) {
        val last = withContext(Dispatchers.IO) { try { LastPlace.of(profile.dir)?.server } catch (e: IOException) { null } }
        if (address.isEmpty()) address = last.orEmpty()
    }
    val server = address.trim().lowercase()
    AlertDialog(
        close, containerColor = Panel, title = { Text(t("Zaproś ${f.name} na serwer", "Invite ${f.name} to a server"), fontWeight = FontWeight.Bold) },
        text = { Field(address, t("Adres serwera, np. skyup.pl", "Server address, e.g. skyup.pl")) { address = it.take(253) } },
        confirmButton = {
            TextButton({ close(); talk(t("Zaproszenie wysłane do ${f.name}.", "Invitation sent to ${f.name}.")) { it.inviteToPlay(f.id, server) } }, enabled = Parties.ADDRESS.matches(server)) { Text(t("Zaproś", "Invite")) }
        },
        dismissButton = { TextButton(close) { Text(t("Anuluj", "Cancel"), color = Muted) } },
    )
}

// ---- players met lately

@Composable
internal fun MainActivity.Suggestions(state: SocialState) {
    var list by remember { mutableStateOf(emptyList<JSONObject>()) }
    var shown by remember { mutableIntStateOf(3) }
    LaunchedEffect(state.connected, state.friends.size) {
        if (state.connected) list = withContext(Dispatchers.IO) {
            // an older server, or switched off: nothing to show
            try { social!!.call("GET", "/v1/friends/suggestions?limit=24").optJSONArray("suggestions").rows() } catch (e: Problem) { emptyList() }
        }
    }
    if (list.isEmpty()) return
    Card {
        Heading(Icon.INVITE, t("Propozycje", "Suggestions"))
        for (j in list.take(shown)) {
            val p = Person(j)
            PersonRow(p, met(j)) {
                Tool(Icon.ADD, t("Dodaj: ${p.name}", "Add: ${p.name}"), look.light) { talk(t("Wysłano zaproszenie do ${p.name}.", "Invited ${p.name}.")) { it.invite(p.handle); list = list - j } }
                Tool(Icon.CLOSE, t("Nie proponuj: ${p.name}", "Do not suggest: ${p.name}")) { talk { it.call("POST", "/v1/friends/suggestions/${p.id}/dismiss"); list = list - j } }
            }
        }
        if (list.size > shown) TextButton({ shown += 3 }) { Text(t("Pokaż więcej", "Show more")) }
    }
}

/** Why someone is suggested: where they met and for how long. */
internal fun met(j: JSONObject): String {
    val minutes = j.optInt("minutes")
    val mutual = j.optInt("mutual")
    val server = j.optString("server")
    return listOfNotNull(
        if (minutes > 0) t("Graliście razem na $server", "You played together on $server") else if (server.isNotEmpty()) t("Byliście obok siebie na $server", "You were next to each other on $server") else null,
        if (minutes >= 60) "${(minutes + 30) / 60} h" else if (minutes > 0) "$minutes min" else null,
        if (mutual > 0) t("wspólni znajomi: $mutual", "mutual friends: $mutual") else null,
    ).joinToString(" · ")
}

// ---- the account: who sees what, and the badge

/** Settings kept on the account. `value` is null until they came, or for good when the server does not know them. */
@Composable
private fun MainActivity.remote(path: String): MutableState<JSONObject?> {
    val value = remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(path) { value.value = withContext(Dispatchers.IO) { try { social!!.call("GET", path) } catch (e: Problem) { null } } }
    return value
}

@Composable
internal fun MainActivity.Privacy(state: SocialState) {
    var s by remember { mutableStateOf(Settings(this).friendNotes) }
    Card {
        Toggle(t("Powiadamiaj, gdy znajomi zaczynają grać", "Tell me when friends start playing"), s) { s = it; Settings(this@Privacy).friendNotes = it }
    }
    Sharing("/v1/me/position-sharing", t("Pozycja na minimapie", "Position on the minimap"), t("Kto ze znajomych na tym samym serwerze widzi Cię na swojej minimapie.", "Which friends on the same server see you on their minimap."), state)
    Sharing("/v1/me/popular-sharing", t("Czego używam", "What I use"), t("Komu pokazać, jakich modów używasz i na jakich serwerach grasz (lista „Popularne wśród znajomych”).", "Who sees which mods you use and which servers you play on (the list “Popular with friends”)."), state)
    ProfilePrivacy()
}

@Composable
private fun MainActivity.Sharing(path: String, title: String, note: String, state: SocialState) {
    var now by remote(path)
    val v = now ?: return
    if (!v.optBoolean("enabled", true)) return
    val mode = v.optString("mode", "off")
    val picked = v.optJSONArray("friends")?.strings().orEmpty().toSet()
    fun save(mode: String, friends: Set<String>) = talk { now = it.call("POST", path, JSONObject().put("mode", mode).put("friends", JSONArray(friends))) }
    Card {
        val names = listOf("off" to t("Nikomu", "Nobody"), "all" to t("Wszystkim znajomym", "All friends"), "some" to t("Wybranym znajomym", "Chosen friends"))
        Pick(title, names.find { it.first == mode }?.second ?: names[0].second, Modifier.fillMaxWidth(), names.map { (m, name) -> name to { save(m, picked) } })
        Note(note)
        if (mode == "some") Picks(state.friends, picked) { save(mode, it) }
    }
}

@Composable
private fun MainActivity.ProfilePrivacy() {
    var now by remote("/v1/me/profile-privacy")
    var suggest by remote("/v1/me/suggestions")
    var details by remember { mutableStateOf(false) }
    val p = now?.optJSONObject("privacy")
    fun save(change: JSONObject) = talk { now = it.call("POST", "/v1/me/profile-privacy", change) }
    if (p != null || suggest != null) Card {
        if (p != null) {
            val sees = p.optString("visibility")
            val names = listOf("public" to t("Wszyscy", "Everyone"), "friends" to t("Znajomi", "Friends"), "private" to t("Tylko ja", "Only me"))
            Pick(t("Kto widzi mój profil na stronie", "Who sees my profile on the website"), names.find { it.first == sees }?.second ?: sees, Modifier.fillMaxWidth(), names.map { (v, name) -> name to { save(JSONObject().put("visibility", v)) } })
            if (sees == "public") Toggle(t("Pokazuj profil w wyszukiwarkach", "Show the profile in search engines"), p.optBoolean("indexable")) { save(JSONObject().put("indexable", it)) }
            val parts = p.optJSONObject("elements")
            if (sees != "private" && parts != null) {
                TextButton({ details = !details }) { Text(if (details) t("Zwiń", "Show less") else t("Co widać na profilu", "What the profile shows")) }
                if (details) for ((key, name) in PARTS) if (parts.has(key)) Toggle(t(name.first, name.second), parts.optBoolean(key)) { save(JSONObject().put("elements", JSONObject().put(key, it))) }
            }
        }
        suggest?.takeIf { it.optBoolean("enabled") }?.let { v ->
            Toggle(t("Pokazuj mnie w propozycjach znajomych", "Show me in friend suggestions"), v.optBoolean("visible")) { on -> talk { suggest = it.call("POST", "/v1/me/suggestions", JSONObject().put("visible", on)) } }
        }
    }
}

private val PARTS = listOf(
    "stats" to ("Statystyki" to "Statistics"), "achievements" to ("Osiągnięcia" to "Achievements"), "cosmetics" to ("Noszone kosmetyki" to "Cosmetics worn"), "clan" to ("Klan" to "Clan"),
    "communities" to ("Społeczności" to "Communities"), "minecraft" to ("Konta Minecraft" to "Minecraft accounts"), "friends" to ("Liczba znajomych" to "Number of friends"),
    "servers" to ("Serwery, na których grasz" to "Servers you play on"), "lastOnline" to ("Kiedy ostatnio byłeś online" to "When you were last online"), "streams" to ("Streamy" to "Streams"),
)

/** Which rank's badge is next to the nick; with more Minecraft accounts, each may have its own in the game. */
@Composable
internal fun MainActivity.BadgeChoice(me: Me) {
    if (me.ranks.isEmpty()) return
    val none = "none" to t("Bez odznaki rangi", "No rank badge")
    val each = me.ranks.map { it.id to it.name }
    @Composable
    fun Choose(title: String, now: String, first: String, character: String?) {
        val all = listOf("" to first) + each + none
        Pick(title, all.find { it.first == now }?.second ?: first, Modifier.fillMaxWidth(), all.map { (id, name) -> name to { talk { it.setBadge(id, character) } } })
    }
    Card {
        Heading(Icon.CROWN, t("Ranga przy nicku", "Rank next to the nick"))
        Nick(me.name, me.rank)
        Choose(t("Odznaka", "Badge"), me.badgeChoice, t("Najważniejsza ranga (${me.ranks[0].name})", "The most important rank (${me.ranks[0].name})"), null)
        if (me.badges != null && me.minecraft.size > 1) for ((uuid, name) in me.minecraft) Choose(t("W grze: $name", "In the game: $name"), me.badges.optString(uuid), t("Jak całe konto", "Same as the account"), uuid)
    }
}
