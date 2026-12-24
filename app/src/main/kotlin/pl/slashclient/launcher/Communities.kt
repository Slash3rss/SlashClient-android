package pl.slashclient.launcher

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/** How high a built-in role is. */
internal fun rank(role: String) = listOf("member", "moderator", "admin", "owner").indexOf(role).coerceAtLeast(0)

private fun JSONObject.copy(change: JSONObject.() -> Unit) = JSONObject(toString()).apply(change)

class Channel(val j: JSONObject) {
    val id: String = j.getString("id")
    val kind: String = j.optString("kind")
    val canPost = j.optBoolean("canPost")
    val unread = j.optInt("unread")
    val mentions = j.optInt("mentions")
    val slowMode = j.optInt("slowMode")
    /** Not everyone in the community reads it. */
    val closed = j.optString("readRole", "member") != "member" || j.optJSONArray("readRoles").words().isNotEmpty()
    val name get() = when (kind) { "general" -> t("Ogólny", "General"); "announcements" -> t("Ogłoszenia", "Announcements"); else -> j.optString("name") }
}

/** A community as its member sees it, or (without a role) as the directory shows it. */
class Community(val j: JSONObject) {
    val id: String = j.getString("id")
    val name: String = j.optString("name")
    val tag: String = j.text("tag")
    val description: String = j.text("description")
    val public = j.optString("visibility") != "private"
    val joinMode: String = j.optString("joinMode", "open")
    val members = j.optInt("members")
    val logo: String? = if (j.isNull("logo")) null else "/v1/communities/$id/logo.png?v=${j.optLong("logo")}"
    val role: String = j.optString("role", "member")
    /** What the directory says of joining: member, open, request, requested, invited... */
    val state: String = j.optString("state")
    val notify: String = j.optString("notify")
    val onProfile = j.optBoolean("onProfile")
    val mutedUntil = j.optLong("mutedUntil")
    val unread = j.optInt("unread")
    val mentions = j.optInt("mentions")
    val channels = j.optJSONArray("channels").rows().map(::Channel)
    /** Roles of the community's own; null on a server that has none. */
    val roles: List<JSONObject>? = j.optJSONArray("roles")?.rows()
    val customRole: JSONObject? = j.optJSONObject("customRole")
    val pending = j.optInt("pending")
    val reports = j.optInt("reports")
    /** Where its people play, and with what version. */
    val server: String = j.optJSONObject("server")?.text("address").orEmpty()
    val version: String = j.optJSONObject("server")?.text("version").orEmpty()
    val playing = j.optJSONObject("server")?.optInt("playing") ?: 0

    private fun power(role: String, custom: JSONObject?) = rank(role) * 1000 + (roles?.find { it.optString("id") == custom?.optString("id") }?.optInt("position") ?: 0)

    /** Whether the server lets this member do it at all, their own role counted in. */
    fun can(what: String) = j.optJSONObject("permissions")?.optBoolean(what) == true
    /** The same to a player with these roles, who has to be below. */
    fun can(what: String, role: String, custom: JSONObject?) = can(what) && power(this.role, customRole) > power(role, custom)

    /** Built-in roles this member may give to one with `now`. */
    fun gives(now: String) = if (rank(role) >= 2 && rank(now) < rank(role)) listOf("member", "moderator", "admin").filter { rank(it) < rank(role) } else emptyList()
    fun manages(r: JSONObject) = can("manageRoles") && (rank(role) >= 2 || r.optInt("position") < power("member", customRole))
    val links get() = rank(role) >= 2 || roles?.find { it.optString("id") == customRole?.optString("id") }?.optJSONArray("permissions").words().contains("invite")

    fun with(change: JSONObject.() -> Unit) = Community(j.copy(change))

    /** What shows by the community: every message for who follows all of them, else only words to this player. */
    val news get() = when (notify) { "all" -> unread; "mentions" -> mentions; else -> 0 }
}

class Reaction(val emoji: String, val count: Int, val me: Boolean)

/** Results of a poll; `mine`: this player's answers. */
class Poll(private val j: JSONObject) {
    val question: String = j.optString("question")
    val options = j.optJSONArray("options").rows().map { it.optString("text") to it.optInt("votes") }
    val multiple = j.optBoolean("multiple")
    val voters = j.optInt("voters")
    val endsAt = j.optLong("endsAt")
    val mine = j.optJSONArray("mine")?.let { a -> (0 until a.length()).map(a::getInt) }.orEmpty()
    fun open(now: Long = System.currentTimeMillis()) = !j.optBoolean("closed") && (endsAt == 0L || endsAt > now)

    /** Of the votes; where one may tick many, of the people. */
    fun percent(votes: Int): Int = (if (multiple) voters else options.sumOf { it.second }).let { if (it == 0) 0 else Math.round(votes * 100f / it) }
}

/** A message in a community's channel. These are not encrypted: a community is a public place. */
class Post(val j: JSONObject) {
    val id = j.getLong("id")
    val community: String = j.getString("community")
    val channel: String = j.getString("channel")
    val from: String = j.optString("from")
    private val author = j.optJSONObject("author") ?: JSONObject()
    val name: String = author.optString("name").ifEmpty { "?" }
    val role: String = author.text("role").ifEmpty { "member" }
    val customRole: JSONObject? = author.optJSONObject("customRole")
    val at = j.optLong("at")
    val text: String = j.text("text")
    val edited = j.optLong("editedAt") > 0
    val deleted = j.optBoolean("deleted")
    val pinned = j.optBoolean("pinned")
    val mentions = j.optJSONArray("mentions").words()
    val reply: JSONObject? = j.optJSONObject("replyTo")
    val reactions = j.optJSONArray("reactions").rows().map { Reaction(it.optString("emoji"), it.optInt("count"), it.optBoolean("me")) }
    val image: JSONObject? = j.optJSONObject("image")
    val picture: String? = image?.takeIf { !it.optBoolean("expired") && !it.optBoolean("removed") }?.optString("id")?.takeIf { Regex("[\\w-]{22}").matches(it) }
    val poll = j.optJSONObject("poll")?.let(::Poll)

    fun with(change: JSONObject.() -> Unit) = Post(j.copy(change))

    /** A version pushed to everyone does not say what this player did: kept from the one there was. */
    fun after(old: Post?): Post = if (old == null || deleted) this else with {
        optJSONArray("reactions").rows().forEach { r -> if (old.reactions.any { it.me && it.emoji == r.optString("emoji") }) r.put("me", true) }
        optJSONObject("poll")?.takeIf { it.isNull("mine") && old.poll != null }?.put("mine", JSONArray(old.poll!!.mine))
    }

    /** Someone's emoji put or taken off. */
    fun react(emoji: String, count: Int, mine: Boolean?): Post = with {
        val list = optJSONArray("reactions").rows().toMutableList()
        val r = list.find { it.optString("emoji") == emoji } ?: JSONObject().put("emoji", emoji).also(list::add)
        r.put("count", count)
        if (mine != null) r.put("me", mine)
        put("reactions", JSONArray(list.filter { it.optInt("count") > 0 }))
    }

    fun canEdit(me: String?, editMs: Long, now: Long = System.currentTimeMillis()) = from == me && !deleted && image == null && poll == null && gif(text) == null && now - at < editMs
    fun short() = if (deleted) t("Wiadomość usunięta", "Message deleted") else if (image != null) t("Zdjęcie", "Picture") else poll?.question ?: gifless(text)
}

/** The open channel. */
data class Room(
    val community: String, val channel: String, val posts: List<Post> = emptyList(), val more: Boolean = false, val loaded: Boolean = false,
    val editMs: Long = 0, val mutedUntil: Long = 0, val nextAt: Long = 0, val pins: Int = 0,
)

data class CommunitiesState(val list: List<Community>, val invites: List<JSONObject>, val requests: List<JSONObject>, val limits: JSONObject)

/** Communities of the account (communities.ts on a PC): lists, channels and what the player's role allows. */
class Communities(private val social: Social) {
    /** Null on a server without communities, or with them switched off. */
    val state = MutableStateFlow<CommunitiesState?>(null)
    val room = MutableStateFlow<Room?>(null)

    fun reset() { state.value = null; room.value = null; links.clear() }

    private fun take(res: JSONObject) {
        state.value = CommunitiesState(
            res.optJSONArray("communities").rows().map(::Community), res.optJSONArray("invites").rows(), res.optJSONArray("requests").rows(), res.optJSONObject("limits") ?: JSONObject(),
        )
        count()
    }

    private fun count() = social.badge("communities", state.value?.let { s -> s.list.sumOf { it.news + it.pending + it.reports } + s.invites.size } ?: 0)

    fun load() = try {
        take(social.call("GET", "/v1/communities/mine"))
        room.value?.let { if (community(it.community)?.channels?.any { c -> c.id == it.channel } == true) load(it) else room.value = null }
    } catch (e: SocialError) {
        if (e.status == 404 || e.status == 503) { state.value = null; count() } else throw e
    }

    fun community(id: String) = state.value?.list?.find { it.id == id }

    /** Something that changes a community; the list comes anew after it. `path` begins with the community's id or a word. */
    fun act(method: String, path: String, body: JSONObject? = null): JSONObject = social.call(method, "/v1/communities$path", body).also { load() }
    fun get(path: String) = social.call("GET", "/v1/communities$path")

    private val links = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Community>>()

    /** What an invite link leads to; kept for a minute, as scrolling a chat asks again and again. */
    fun link(code: String): Community = links[code]?.takeIf { System.currentTimeMillis() - it.first < 60_000 }?.second
        ?: Community(get("/links/$code").getJSONObject("community")).also { links[code] = System.currentTimeMillis() to it }

    fun setLogo(id: String, png: ByteArray) { social.http("POST", "/v1/communities/$id/logo", png, "image/png"); load() }

    // ---- one channel

    private fun path(r: Room) = "/v1/communities/${r.community}/channels/${r.channel}"
    private fun change(channel: String, change: (Room) -> Room) = room.update { r -> r?.takeIf { it.channel == channel }?.let(change) ?: r }
    private fun put(posts: List<Post>, new: List<Post>) = (posts + new).associateByTo(java.util.TreeMap()) { it.id }.values.toList()

    fun open(community: String, channel: String) {
        val r = Room(community, channel)
        room.value = r
        load(r)
    }

    fun close() { room.value = null }

    private fun load(r: Room) {
        val res = social.call("GET", "${path(r)}/messages?limit=$PAGE")
        val page = res.optJSONArray("messages").rows().map(::Post)
        change(r.channel) { now ->
            val gap = now.posts.isNotEmpty() && page.size == PAGE && page[0].id > now.posts.last().id
            now.copy(
                posts = put(if (gap) emptyList() else now.posts, page), more = if (now.loaded && !gap) now.more else page.size == PAGE, loaded = true,
                editMs = res.optLong("editWindowMs"), mutedUntil = res.optLong("mutedUntil"), nextAt = res.optLong("nextPostAt"), pins = res.optInt("pins"),
            )
        }
        if (social.front) read(r)
    }

    fun older() {
        val r = room.value ?: return
        val first = r.posts.firstOrNull() ?: return
        val page = social.call("GET", "${path(r)}/messages?limit=$PAGE&before=${first.id}").optJSONArray("messages").rows().map(::Post)
        change(r.channel) { it.copy(posts = put(it.posts, page), more = page.size == PAGE) }
    }

    /** Loads back to a message someone quoted or pinned; false when it is not there, or too long ago. */
    fun find(id: Long): Boolean {
        repeat(10) {
            val r = room.value ?: return false
            if (r.posts.any { it.id == id }) return true
            if (!r.more || r.posts.first().id < id) return false
            older()
        }
        return false
    }

    /** The launcher is on screen: what came to the open channel counts as read. */
    internal fun read(r: Room) {
        social.call("POST", "${path(r)}/read")
        state.update { s -> s?.copy(list = s.list.map { c ->
            if (c.id != r.community) c else c.with {
                val ch = optJSONArray("channels").rows().find { it.optString("id") == r.channel } ?: return@with
                put("unread", maxOf(0, optInt("unread") - ch.optInt("unread"))).put("mentions", maxOf(0, optInt("mentions") - ch.optInt("mentions")))
                ch.put("unread", 0).put("mentions", 0)
            }
        }) }
        count()
        social.onRead("${r.community}/${r.channel}")
    }

    fun send(r: Room, body: JSONObject) {
        val res = social.call("POST", "${path(r)}/messages", body)
        change(r.channel) { it.copy(posts = put(it.posts, listOf(Post(res.getJSONObject("message")))), nextAt = res.optLong("nextPostAt")) }
    }

    fun sendPicture(r: Room, jpeg: ByteArray) {
        val up = social.json(social.http("POST", "${path(r)}/images", jpeg, "image/jpeg"))
        send(r, JSONObject().put("image", up.getString("id")).put("lang", t("pl", "en")))
    }

    fun picture(p: Post): ByteArray = social.kept(p.picture!!) { social.http("GET", "/v1/communities/${p.community}/images/${p.picture}", null, "") }

    /** Edit, delete, react, pin, vote...: what the server gives back takes the message's place. */
    fun change(p: Post, method: String, what: String, body: JSONObject? = null) {
        val res = social.call(method, "/v1/communities/${p.community}/channels/${p.channel}/messages/${p.id}$what", body)
        val new = res.optJSONObject("message") ?: return
        change(p.channel) { r ->
            r.copy(pins = res.optInt("pins", r.pins), posts = r.posts.map {
                if (it.id != p.id) it else when (what) {
                    // these answers leave out whom the message replies to
                    "/reactions" -> it.with { put("reactions", new.optJSONArray("reactions") ?: JSONArray()) }
                    "/pin" -> it.with { put("pinned", new.optBoolean("pinned")) }
                    "/vote", "/poll/close" -> it.with { put("poll", new.optJSONObject("poll")) }
                    else -> Post(new).after(it)
                }
            })
        }
    }

    // ---- what the server tells

    /** On the events' thread. */
    internal fun onEvent(type: String, e: JSONObject) {
        val me = social.me()
        val post = e.optJSONObject("message")?.let(::Post)
        when (type) {
            "communities" -> load()
            "community-message" -> if (post != null) fresh(post)
            "community-message-edit", "community-message-delete" -> if (post != null) change(post.channel) { r ->
                val posts = r.posts.map { if (it.id == post.id) post.after(it) else it }
                // answers to it show that it is gone
                r.copy(posts = if (post.deleted) posts.map { if (it.reply?.optLong("id") == post.id) it.with { put("replyTo", JSONObject().put("id", post.id).put("deleted", true)) } else it } else posts)
            }
            "community-reaction" -> change(e.getString("channel")) { r ->
                r.copy(posts = r.posts.map { if (it.id == e.optLong("message")) it.react(e.getString("emoji"), e.optInt("count"), if (e.optString("user") == me) e.optBoolean("on") else null) else it })
            }
            "community-poll" -> change(e.getString("channel")) { r ->
                r.copy(posts = r.posts.map { p -> if (p.id == e.optLong("message")) p.with { put("poll", e.getJSONObject("poll")) }.after(p) else p })
            }
            "community-pin" -> if (post != null) change(post.channel) { r ->
                val had = r.posts.find { it.id == post.id }
                val on = e.optBoolean("pinned")
                r.copy(posts = r.posts.map { if (it.id == post.id) it.with { put("pinned", on) } else it }, pins = if (had?.pinned == on) r.pins else maxOf(0, r.pins + if (on) 1 else -1))
            }
            "community-channel-delete" -> change(e.getString("channel")) { it.copy(posts = emptyList(), more = false) }
            "community" -> {
                e.optJSONObject("invite")?.let { social.onNews(Ping(PLACE, false, it.optString("name"), t("${it.optJSONObject("by")?.optString("name")} zaprasza Cię do społeczności", "${it.optJSONObject("by")?.optString("name")} invites you to the community"))) }
                e.optJSONObject("accepted")?.let { social.onNews(Ping(PLACE, false, it.optString("name"), t("Przyjęto Cię do społeczności", "You were let into the community"))) }
                e.optJSONObject("request")?.let { social.onNews(Ping(PLACE, false, it.optString("community"), t("${it.optString("name")} prosi o dołączenie", "${it.optString("name")} asks to join"))) }
                load()
            }
        }
    }

    private fun fresh(p: Post) {
        val me = social.me()
        val c = community(p.community) ?: return
        val open = room.value?.takeIf { it.channel == p.channel }
        change(p.channel) { it.copy(posts = put(it.posts, listOf(p))) }
        if (open != null && social.front) return read(open)
        if (p.from == me) return
        val toMe = me in p.mentions
        state.update { s -> s?.copy(list = s.list.map { x ->
            if (x.id != p.community) x else x.with {
                put("unread", optInt("unread") + 1)
                if (toMe) put("mentions", optInt("mentions") + 1)
                optJSONArray("channels").rows().find { it.optString("id") == p.channel }?.let { it.put("unread", it.optInt("unread") + 1); if (toMe) it.put("mentions", it.optInt("mentions") + 1) }
            }
        }) }
        count()
        if (c.notify == "all" || c.notify == "mentions" && toMe) social.onNews(Ping("${p.community}/${p.channel}", false, "${c.name} · ${p.name}", (if (p.poll != null) t("Ankieta: ", "Poll: ") else "") + p.short()))
    }

    companion object {
        /** In a notification: no one chat, the list of communities. */
        const val PLACE = "/"
        private const val PAGE = 40
    }
}
