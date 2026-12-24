package pl.slashclient.launcher

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

// ---- "Popular among friends": what friends who share it use (friendsPopular.ts on a PC and on the server)

/** A mod or a pack (`key` is its project, as in Found), or a server (`key` is its address). */
class Popular(val key: String, val type: String, val name: String, val count: Int, private val friends: List<String>) {
    /** "Ola, Kuba and 2 more". */
    val who get() = friends.joinToString() + (count - friends.size).let { if (it > 0) t(" i $it innych", " and $it more") else "" }

    companion object {
        /** Empty also when the server has no such lists or the admin turned them off. */
        fun content(j: JSONObject) = read(j, "content").mapNotNull { c ->
            val id = c.text("id")
            when (c.optString("source")) {
                "modrinth" -> id.takeIf(Regex("[A-Za-z0-9]{8}")::matches)
                "curseforge" -> id.takeIf(Regex("\\d{1,10}")::matches)?.let { Curse.MARK + it }
                else -> null
            }?.let { of(c, it) }
        }
        fun servers(j: JSONObject) = read(j, "servers").filter { Regex("[\\w.-]{1,253}(:\\d{1,5})?").matches(it.text("address")) }.map { of(it, it.text("address")) }

        private fun read(j: JSONObject, name: String) = if (j.optBoolean("enabled")) j.optJSONArray(name).rows() else emptyList()
        private fun of(j: JSONObject, key: String): Popular {
            val friends = j.optJSONArray("friends").rows().map { it.text("name") }.filter { it.isNotEmpty() }
            return Popular(key, j.text("type"), j.text("name").ifEmpty { key }, maxOf(j.optInt("count"), friends.size), friends)
        }
    }
}

/** Asked anew each time the page opens (the server keeps the answer for a while itself). */
@Composable
internal fun MainActivity.popular(read: (JSONObject) -> List<Popular>): List<Popular> {
    val s = social
    val signedIn = s?.state?.collectAsState()?.value?.signedIn == true
    val list by produceState(emptyList<Popular>(), signedIn) {
        value = if (!signedIn) emptyList() else withContext(Dispatchers.IO) { try { read(s!!.call("GET", "/v1/friends/popular?loader=fabric")) } catch (e: Problem) { emptyList() } }
    }
    return list
}

/** The first few, and a tap for all of them. */
@Composable
internal fun <T> MainActivity.PopularCard(list: List<T>, row: @Composable (T) -> Unit) {
    if (list.isEmpty()) return
    var all by remember { mutableStateOf(false) }
    Card {
        Heading(Icon.FRIENDS, t("Popularne wśród znajomych", "Popular among friends"))
        for (p in if (all) list else list.take(FEW)) row(p)
        if (list.size > FEW) TextButton({ all = !all }) { Text(if (all) t("Pokaż mniej", "Show fewer") else t("Pokaż wszystkie (${list.size})", "Show all (${list.size})")) }
    }
}
private const val FEW = 3

@Composable
internal fun MainActivity.PopularServers(known: List<Server>, round: Int, open: (String) -> Unit) = PopularCard(popular(Popular::servers)) { p ->
    // the same card as on the list below, with who plays there; of a server we do not list only its name and what it answers itself
    val s = known.firstOrNull { Servers.key(it.ip) == p.key } ?: remember(p.key) { Server(JSONObject().put("ip", p.key).put("name", p.name).put("online", true)) }
    ServerRow(s, round, t("Grają: ", "Playing: ") + p.who) { open(p.key) }
}

// ---- every picture of a conversation in one place (the Multimedia panel on a PC)

/** One page of a conversation's pictures, the newest first, and whether older ones are left. */
class Media(val list: List<Message>, val more: Boolean, val moderator: Boolean, val limits: JSONObject? = null)

@Composable
internal fun MainActivity.MediaCard(id: String, group: Boolean, me: String?) {
    var media by remember(id) { mutableStateOf<Media?>(null) }
    var sure by remember { mutableStateOf<Sure?>(null) }
    fun load(before: Long?) = talk { s ->
        val next = s.media(id, group, before)
        media = Media(if (before == null) next.list else media?.list.orEmpty() + next.list, next.more, next.moderator, next.limits)
    }
    LaunchedEffect(id) { load(null) }
    val now = media
    Card {
        Heading(Icon.IMAGE, t("Zdjęcia z rozmowy", "Pictures of this chat"))
        when {
            now == null -> Note(t("Wczytuję…", "Loading…"))
            now.list.isEmpty() -> Note(t("Nie ma tu jeszcze zdjęć.", "There are no pictures here yet."))
        }
        now?.limits?.let { l -> Note(t("Zdjęcia znikają po ${l.optInt("days")} dniach, największe ${mb(l.optLong("maxBytes"))}, dziennie na osobę: ${l.optInt("perMemberDay")}", "Pictures go away after ${l.optInt("days")} days, ${mb(l.optLong("maxBytes"))} at most, a day per person: ${l.optInt("perMemberDay")}")) }
        for (m in now?.list.orEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (m.picture != null) ChatPicture(m.picture, m.w, m.h, {}) { social!!.picture(m.picture) }
            else Note(t("Zdjęcie zaszyfrowane dla innego urządzenia.", "A picture encrypted for another device."))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Note(android.text.format.DateUtils.getRelativeTimeSpanString(m.at).toString()) }
                if (m.from == me || now?.moderator == true) Tool(Icon.DELETE, t("Usuń zdjęcie", "Delete the picture")) {
                    sure = Sure(t("Usunąć zdjęcie?", "Delete the picture?"), t("Zniknie u wszystkich w tej rozmowie. Tego nie da się cofnąć.", "It disappears for everyone in this chat. This cannot be undone."), t("Usuń", "Delete")) {
                        talk { s -> s.deletePicture(Chat(id, group), m); media = media?.let { Media(it.list - m, it.more, it.moderator, it.limits) } }
                    }
                }
            }
        }
        if (now?.more == true) TextButton({ load(now.list.last().id) }) { Text(t("Starsze zdjęcia", "Older pictures")) }
    }
    Ask(sure) { sure = null }
}
