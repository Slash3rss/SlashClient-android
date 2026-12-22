package pl.slashclient.launcher

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

class Clan(j: JSONObject) {
    val id: String = j.getString("id")
    val tag: String = j.optString("tag")
    val name: String = j.optString("name")
    /** The group its members write in. */
    val chat: String = j.text("chat")
    /** This player's: owner, officer or member. */
    val role: String = j.optString("role")
    val tagHidden = j.optBoolean("tagHidden")
    val logo: String? = if (j.isNull("logo")) null else "/v1/clans/$id/logo.png?v=${j.optLong("logo")}"
    /** Everyone with their role and whether they are there. */
    val members = j.optJSONArray("members").rows()
    val invited = j.optJSONArray("invites").rows().map(::Person)

    /** The founder above officers, officers above members. */
    fun kicks(role: String) = this.role == "owner" && role != "owner" || this.role == "officer" && role == "member"
    val invites get() = role != "member"
}

class ClanState(val clan: Clan?, val invites: List<JSONObject>)

/** The account's clan (clans.ts on a PC). Clans are joined by invitation only, so there is nothing to browse. */
class Clans(private val social: Social) {
    /** Null on a server without clans, or with them switched off. */
    val state = MutableStateFlow<ClanState?>(null)

    fun reset() { state.value = null }

    fun load() {
        try {
            val res = social.call("GET", "/v1/clans/mine")
            state.value = ClanState(res.optJSONObject("clan")?.let(::Clan), res.optJSONArray("invites").rows())
        } catch (e: SocialError) {
            if (e.status == 404 || e.status == 503) state.value = null else throw e
        }
        social.badge("clan", state.value?.invites?.size ?: 0)
    }

    /** Something that changes the clan; it comes anew after it, and so does the list of chats. */
    fun act(method: String, path: String, body: JSONObject? = null) {
        social.call(method, "/v1/clans$path", body)
        load()
        social.loadGroups()
    }

    fun setLogo(png: ByteArray) { social.http("POST", "/v1/clans/mine/logo", png, "image/png"); load() }

    internal fun onEvent(e: JSONObject) {
        e.optJSONObject("invite")?.let { i ->
            val by = i.optJSONObject("by")?.optString("name").orEmpty()
            social.onNews(Ping("", false, i.optString("name").ifEmpty { t("Klan", "Clan") }, t("$by zaprasza Cię do klanu", "$by invites you to the clan").trim()))
        }
        load()
    }
}

class Party(j: JSONObject) {
    val id: String = j.getString("id")
    val leader = Person(j.getJSONObject("leader"))
    val server: String = j.optString("server")
    val expiresAt = j.optLong("expiresAt")
    val over = j.optBoolean("disbanded")
    val members = j.optJSONArray("members").rows().map { Person(it) to it.optString("status") }
}

/** Parties: one invitation to a server for a few friends at once. The server keeps them for a few hours. */
class Parties(private val social: Social) {
    val state = MutableStateFlow<List<Party>>(emptyList())

    fun reset() { state.value = emptyList() }

    fun load() {
        state.value = try { social.call("GET", "/v1/parties").optJSONArray("parties").rows().map(::Party) } catch (e: SocialError) { if (e.status == 404 || e.status == 503) emptyList() else throw e }
    }

    internal fun onEvent(j: JSONObject) = put(Party(j))
    private fun put(p: Party) = state.update { list ->
        val now = System.currentTimeMillis()
        list.filter { it.id != p.id && it.expiresAt > now } + if (p.over || p.expiresAt <= now) emptyList() else listOf(p)
    }

    /** At most 7 friends; an earlier party of this player's ends. */
    fun start(friends: Collection<String>, server: String) {
        if (!ADDRESS.matches(server)) throw SocialError("bad_server", 0)
        social.call("POST", "/v1/parties", JSONObject().put("members", JSONArray(friends)).put("server", server))
        load()
    }

    /** `what`: accept, decline or leave. */
    fun answer(id: String, what: String) { social.call("POST", "/v1/parties/$id/$what"); load() }
    fun disband(p: Party) { social.call("DELETE", "/v1/parties/${p.id}"); load() }

    companion object {
        const val MOST = 7
        val ADDRESS = Regex("[\\w.-]{1,253}(:\\d{1,5})?")
    }
}

/** What a friend broadcasts on Twitch or Kick. */
class Stream private constructor(val platform: String, val name: String, val url: String, val title: String, val category: String, val viewers: Int) {
    companion object {
        /** Only an address of a channel there: tapping it opens the browser. */
        fun of(j: JSONObject?): Stream? = j?.text("url")?.takeIf { Regex("https://(www\\.twitch\\.tv|kick\\.com)/[\\w-]{1,40}").matches(it) }
            ?.let { Stream(if (j.optString("platform") == "kick") "Kick" else "Twitch", j.text("name"), it, j.text("title"), j.text("category"), j.optInt("viewers")) }
    }
}
