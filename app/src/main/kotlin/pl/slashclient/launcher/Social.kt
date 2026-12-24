package pl.slashclient.launcher

import android.content.Context
import android.os.Build
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class SocialError(val code: String, val status: Int, private val wait: Int = 0) : Problem(socialText(code, wait)) {
    /** As the game's mod reads it: with the seconds to wait after the codes that have them. */
    val coded get() = if ((code == "slow_down" || code == "slow_mode") && wait in 1..3600) "$code:$wait" else code
}

/** A friend whose launcher has no key yet: what is sent to them could be read on the server, so the player decides. */
class NoKeys : Problem(t("Ta osoba ma launcher bez szyfrowania.", "This person's launcher has no encryption."))

open class Person(j: JSONObject) {
    val id: String = j.getString("id")
    val handle: String = j.optString("handle")
    val name: String = j.optString("name").ifEmpty { handle }
    val avatar: String = j.optString("avatar")
}

class Me(j: JSONObject) : Person(j) {
    /** As the server gave it, for the game. */
    val raw = j
    val showServer = j.optBoolean("showServer")
    /** What signs in to the account: discord, google, github, microsoft, minecraft. */
    val providers = j.optJSONArray("providers").words()
    val minecraft = j.optJSONArray("minecraft")?.objects().orEmpty().map { it.getString("uuid") to it.optString("name") }
    /** When the nick can be changed again (0: now); null when players cannot change it here. */
    val nickAt = if (j.isNull("handleChangeAt")) null else j.optLong("handleChangeAt")
    /** The ranks held, the badge picked ("": the most important, "none") and the one shown. */
    val ranks = j.optJSONArray("ranks").rows().mapNotNull(Rank::of)
    val badgeChoice = j.text("badgeChoice")
    val rank = Rank.of(j.optJSONObject("badgeRank"))
    /** The badge of each Minecraft account; null on a server without that. */
    val badges: JSONObject? = j.optJSONObject("characterBadges")
}

class Friend(j: JSONObject, val presence: JSONObject, val unread: Int, val lastAt: Long) : Person(j) {
    private val source = j
    val muted = j.optBoolean("muted")
    val clan: String = j.text("clan")
    val rank = Rank.of(j.optJSONObject("badgeRank"))
    /** What they broadcast now, null when they do not. */
    val stream = Stream.of(j.optJSONObject("stream"))
    val offline get() = presence.optString("status") == "offline"
    val playing get() = !offline && presence.optJSONObject("activity")?.optString("kind", "launcher").let { it != null && it != "launcher" }

    fun with(presence: JSONObject = this.presence, unread: Int = this.unread, lastAt: Long = this.lastAt) = Friend(source, presence, unread, lastAt)
    fun streaming(stream: JSONObject?) = Friend(JSONObject(source.toString()).put("stream", stream ?: JSONObject.NULL), presence, unread, lastAt)

    /** What they are doing, in the words the launcher on a PC uses. */
    fun line(): String {
        val status = presence.optString("status")
        val busy = t("Nie przeszkadzać", "Do not disturb")
        val away = t("Zaraz wracam", "Away")
        if (offline) return presence.optLong("lastSeen").let { if (it > 0) "Offline · ${ago(it)}" else "Offline" }
        if (presence.optBoolean("mobile")) return when (status) {
            "away" -> away + t(" · na telefonie", " · on the phone")
            "busy" -> busy + t(" · na telefonie", " · on the phone")
            else -> t("Dostępny na telefonie", "Online on the phone")
        }
        val a = presence.optJSONObject("activity") ?: JSONObject()
        val game = "Minecraft ${a.optString("version")}".trim()
        val server = a.optString("server")
        val detail = a.optString("detail")
        return when (a.optString("kind")) {
            "server" -> if (server.isEmpty()) t("$game · na serwerze", "$game · on a server")
                else if (detail.isNotEmpty()) a.optString("serverName").ifEmpty { server }.let { t("Gra na $it · $detail", "Playing on $it · $detail") }
                else t("$game · na $server", "$game · on $server")
            "singleplayer" -> if (presence.optBoolean("lan")) t("$game · świat otwarty w LAN", "$game · world open to LAN") else t("$game · gra jednoosobowa", "$game · singleplayer")
            "menu" -> t("$game · w menu", "$game · in the menu")
            else -> when (status) { "away" -> away; "busy" -> busy; else -> t("Dostępny w launcherze", "Online in the launcher") }
        }
    }
}

class Group(j: JSONObject, val unread: Int, val lastAt: Long) {
    private val source = j
    val id: String = j.getString("id")
    val name: String = j.optString("name")
    val owner: String = j.optString("owner")
    /** A clan's chat: who is in it changes with the clan. */
    val clan = j.optJSONObject("clan") != null
    val members = j.getJSONArray("members").objects().map(::Person)

    fun with(unread: Int = this.unread, lastAt: Long = this.lastAt) = Group(source, unread, lastAt)
}

/** One line of a conversation. `raw` is as the server gave it: opened again when a key comes later. */
class Message(val raw: JSONObject, val text: String, val sealed: Boolean, val unreadable: Boolean, val picture: String?, val w: Int, val h: Int) {
    val id = raw.getLong("id")
    val from: String = raw.getString("from")
    val at = raw.optLong("at")
    val read = !raw.isNull("readAt")
    val edited = raw.optLong("editedAt") > 0
    val deleted = raw.optBoolean("deleted")
    val event: JSONObject? = raw.optJSONObject("event")
    val invite: JSONObject? = raw.optJSONObject("invite")

    fun read(at: Long) = Message(JSONObject(raw.toString()).put("readAt", at), text, sealed, unreadable, picture, w, h)
}

/**
 * The open conversation. `cannotRead`: members of a group whose launchers have no key. `editMs`: how long one's message can be
 * changed, null on a server that cannot; `moderator`: whose messages the player may delete there besides their own ("all", "members").
 */
class Chat(
    val id: String, val group: Boolean, val messages: List<Message> = emptyList(), val more: Boolean = false, val loaded: Boolean = false, val cannotRead: List<String> = emptyList(),
    val editMs: Long? = null, val moderator: String = "",
) {
    fun with(messages: List<Message> = this.messages, more: Boolean = this.more, loaded: Boolean = this.loaded, cannotRead: List<String> = this.cannotRead, editMs: Long? = this.editMs, moderator: String = this.moderator) =
        Chat(id, group, messages, more, loaded, cannotRead, editMs, moderator)

    /** Only words can be changed: a picture, an invitation or a GIF is sent anew. */
    fun canEdit(m: Message, me: String?, now: Long = System.currentTimeMillis()) = editMs != null && m.from == me && now - m.at < editMs && !m.deleted && !m.unreadable && m.event == null &&
        listOf("invite", "waypoint", "image", "imageRemoved").all(m.raw::isNull) && gif(m.text) == null

    /** `clanRole`: what the message's author is in the clan; an officer deletes only plain members' messages. */
    fun canDelete(m: Message, me: String?, clanRole: String?) = editMs != null && !m.deleted && m.event == null &&
        (m.from == me || moderator == "all" || moderator == "members" && (clanRole == null || clanRole == "member"))
}

class Notice(val doc: String, val version: Int, val note: String)

data class SocialState(
    val signedIn: Boolean = false, val connected: Boolean = false, val status: String = "online", val me: Me? = null,
    val friends: List<Friend> = emptyList(), val incoming: List<Person> = emptyList(), val outgoing: List<Person> = emptyList(),
    /** Null on a server that cannot block. */
    val blocked: List<Person>? = null,
    val groups: List<Group> = emptyList(), val typing: Set<String> = emptySet(), val chat: Chat? = null, val keys: KeysView? = null,
    val pictures: Boolean = true, val newGroups: Boolean = true, val notices: List<Notice> = emptyList(),
    /** What an administrator turned off, by the server's names: shop, cloud, support... */
    val off: Set<String> = emptySet(),
    /** Grows with each achievement, challenge, purchase or counted invite, so an open page reads them again. */
    val rewards: Int = 0,
    /** Null when the server has no GIFs to look for. */
    val gifs: Gifs? = null,
    /** Where bug reports go: "site", "discord", "off" or, on an older server, empty. */
    val bugs: String = "",
    /** News of the clan and the communities, by which of them. */
    val badges: Map<String, Int> = emptyMap(),
) {
    val unread get() = friends.sumOf { if (it.muted) 0 else it.unread } + groups.sumOf { it.unread } + incoming.size + badges.values.sum()
}

/** Something worth a notification; `chat` is empty for an invitation to friends. */
class Ping(val chat: String, val group: Boolean, val title: String, val text: String)

/**
 * The SlashClient account on this phone: the session, friends, chats and sending (src/main/social.ts and main.ts on a PC).
 * Everything here waits for the network, so it is called away from the screen's thread; `state` is what the screens show.
 * `read` and `write` keep one text, encrypted on the phone.
 */
class Social(val server: String, private val device: String, private val client: String, read: () -> String?, private val write: (String) -> Unit) {
    val state = MutableStateFlow(SocialState())
    var onNews: (Ping) -> Unit = {}
    /** A friend came online or started a game. */
    var onFriend: (Ping) -> Unit = {}
    private val watch = PlayingWatch()
    /** A conversation was read, here or on another device. */
    var onRead: (String) -> Unit = {}
    /** Live events for the game, with messages open; a "state" when who is signed in or the connection changed (Bridge). */
    @Volatile var onLive: (JSONObject) -> Unit = {}
    /** The game on screen tells about messages itself: no notifications then. */
    @Volatile var quiet: () -> Boolean = { false }
    /** The launcher is on screen: messages of the open chat count as read. */
    @Volatile var front = false
        set(v) { field = v; if (v) background { state.value.chat?.let(::markRead) } }

    private val kept = read()?.let { try { JSONObject(it) } catch (e: JSONException) { null } } ?: JSONObject()
    private val events = Executors.newSingleThreadScheduledExecutor { Thread(it, "social").apply { isDaemon = true } }
    val keys = ChatKeys(this)
    val communities = Communities(this)
    val clans = Clans(this)
    val parties = Parties(this)
    val logins = Logins(this)

    init {
        synchronized(kept) { state.update { it.copy(signedIn = token() != null, status = kept.optString("status", "online")) } }
    }

    internal fun background(job: () -> Unit) {
        events.execute {
            try { job() } catch (e: Exception) { System.err.println("SlashClient social: $e") }
        }
    }

    // ---- what is kept on the phone

    private fun keep(change: JSONObject.() -> Unit) = synchronized(kept) { kept.change(); write(kept.toString()) }
    internal fun token(): String? = synchronized(kept) { kept.optString("token").ifEmpty { null } }
    fun me() = state.value.me?.id

    private fun JSONObject.device() = DeviceKey(getString("device"), getString("publicKey"), getString("privateKey"))

    /** This phone's key, made on first use. The private half never leaves the phone. */
    internal fun key(): DeviceKey = synchronized(kept) {
        kept.optJSONObject("key")?.device() ?: ChatCrypto.newKey().also { k -> keep { put("key", JSONObject().put("device", k.device).put("publicKey", k.publicKey).put("privateKey", k.privateKey)) } }
    }

    /** Keys this phone had before (removed on another device): still good for reading. */
    internal fun retired() = synchronized(kept) { kept.optJSONArray("retired")?.objects().orEmpty().map { it.device() } }

    internal fun shares() = synchronized(kept) { kept.optJSONArray("shares")?.objects().orEmpty() }
    internal fun saveShares(change: (List<JSONObject>) -> List<JSONObject>) = synchronized(kept) { change(shares()).let { keep { put("shares", JSONArray(it)) } } }

    /** The key was removed on another device: a new one, and the old one stays for reading. */
    fun newKey() {
        synchronized(kept) {
            val old = kept.optJSONArray("retired")?.objects().orEmpty() + listOfNotNull(kept.optJSONObject("key"))
            keep { put("retired", JSONArray(old.takeLast(5))); remove("key") }
        }
        users.clear()
        groupKeys.clear()
        publishKey()
        keys.refresh()
    }

    // ---- requests

    /** `send` is a file for the body, `save` a file for the answer: profiles are too big to hold in memory. */
    internal fun http(method: String, path: String, body: ByteArray?, type: String, auth: Boolean = true, who: String = "app/$client", send: File? = null, save: File? = null): ByteArray {
        val token = token()
        if (auth && token == null) throw SocialError("unauthorized", 401)
        val status: Int
        val data: ByteArray
        try {
            val c = URL(server + path).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 15_000
                c.readTimeout = if (send == null) 30_000 else 120_000
                c.setRequestProperty("X-SlashClient", who)
                // without a browser's name the server takes us for a launcher from 0.9.0 and hides newer cosmetics
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) SlashClientAndroid/$client")
                if (auth) c.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", type)
                    c.outputStream.use { it.write(body) }
                } else if (send != null) {
                    c.doOutput = true
                    c.setFixedLengthStreamingMode(send.length())
                    c.setRequestProperty("Content-Type", type)
                    c.outputStream.use { to -> send.inputStream().use { it.copyTo(to) } }
                }
                status = c.responseCode
                data = (if (status < 400) c.inputStream else c.errorStream)?.use { i -> if (save != null && status < 400) ByteArray(0).also { save.outputStream().use { Slow(i).copyTo(it) } } else i.readBytes() } ?: ByteArray(0)
            } finally {
                c.disconnect()
            }
        } catch (e: IOException) {
            throw SocialError("offline", 0)
        }
        if (status < 400) return data
        // a late answer to an earlier session does not end the present one
        if (status == 401 && auth && token() == token) dropSession()
        val j = json(data)
        throw SocialError(j.optString("error").ifEmpty { "http_$status" }, status, j.optInt("retryAfter"))
    }

    internal fun json(data: ByteArray) = try { JSONObject(String(data)) } catch (e: JSONException) { JSONObject() }

    /** A request to the server with the session; what went wrong comes as a SocialError. */
    fun call(method: String, path: String, body: JSONObject? = null, auth: Boolean = true, who: String = "app/$client") = json(http(method, path, body?.toString()?.toByteArray(), "application/json", auth, who))

    /** Sends a profile's file. */
    fun send(method: String, path: String, pack: File) = json(http(method, path, null, "application/x-modrinth-modpack+zip", true, send = pack))
    fun save(path: String, to: File, auth: Boolean = true) { http("GET", path, null, "", auth, save = to) }

    // ---- the session

    fun health() = call("GET", "/v1/health", auth = false)

    /**
     * Signs in as the Minecraft player, or links that player to the account signed in already. The phone "joins" a random
     * server at Mojang and our server asks Mojang about it, so the Minecraft token never goes to our server.
     */
    fun signInMinecraft(account: Account) {
        val id = call("POST", "/v1/auth/minecraft/start", auth = false).getString("serverId")
        val c = URL("https://sessionserver.mojang.com/session/minecraft/join").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(JSONObject().put("accessToken", account.token).put("selectedProfile", account.uuid.replace("-", "")).put("serverId", id).toString().toByteArray()) }
            if (c.responseCode !in 200..299) throw SocialError("not_verified", c.responseCode)
        } finally {
            c.disconnect()
        }
        val res = call("POST", "/v1/auth/minecraft/finish", JSONObject().put("serverId", id).put("name", account.name), token() != null)
        if (res.optBoolean("linked")) state.update { it.copy(me = Me(res.getJSONObject("user"))) } else signedIn(res)
    }

    /** Only a server run for tests takes it. */
    fun signInTest(name: String) = signedIn(call("POST", "/v1/auth/dev", JSONObject().put("name", name), false))

    internal fun signedIn(res: JSONObject) {
        stop()
        keys.reset()
        keep { put("token", res.getString("token")) }
        state.update { SocialState(true, status = it.status, me = Me(res.getJSONObject("user"))) }
        start()
    }

    fun signOut() {
        try { call("POST", "/v1/auth/logout") } catch (e: SocialError) { /* the server forgets it by itself later */ }
        dropSession()
    }

    private fun dropSession() {
        stop()
        keep { remove("token") }
        keys.reset()
        users.clear(); seen.clear(); groupKeys.clear(); imageKeys.clear()
        communities.reset(); clans.reset(); parties.reset()
        synchronized(images) { images.clear() }
        state.update { SocialState(status = it.status) }
        tellState()
    }

    private fun tellState() = background { onLive(JSONObject().put("type", "state")) }

    // ---- the live connection

    private var live: Live? = null

    private inner class Live : Thread("live") {
        @Volatile var ended = false
        @Volatile private var socket: WebSocket? = null
        private val wake = Semaphore(0)

        override fun run() {
            var tries = 0
            while (!ended) {
                val s = WebSocket("$server/v1/ws") { text ->
                    val e = json(text.toByteArray())
                    if (!ended) {
                        if (e.optString("type") == "ready") { tries = 0; this@Social.state.update { it.copy(connected = true) } }
                        background { if (!ended) onEvent(e) }
                    }
                }
                socket = s
                if (ended) return
                val token = token() ?: return
                val code = try {
                    s.run(JSONObject().put("type", "auth").put("client", if (activity == null) "app" else "launcher").put("version", client).put("token", token).put("presence", presence()).toString())
                } catch (e: Exception) {
                    1006
                }
                if (ended) return
                this@Social.state.update { it.copy(connected = false) }
                tellState()
                // the session is over: signed out elsewhere, or the account is banned
                if (code == 4001 || code == 4003) { if (token() == token) dropSession(); return }
                wake.drainPermits()
                wake.tryAcquire(retryDelay(tries++), TimeUnit.MILLISECONDS)
            }
        }

        fun send(j: JSONObject) = try { socket?.send(j.toString()) } catch (e: IOException) { socket?.close() }
        fun hurry() = wake.release()
        fun drop() { socket?.close(); hurry() }
        fun end() { ended = true; drop() }
    }

    /** Connects when there is a session; safe to call again. */
    @Synchronized
    fun start() {
        if (token() == null || live?.isAlive == true && live?.ended == false) return
        live = Live().apply { isDaemon = true; start() }
    }

    @Synchronized
    private fun stop() {
        live?.end()
        live = null
        state.update { it.copy(connected = false) }
    }

    /** The launcher is on screen again: a waiting try goes now, and writing to a dead connection makes it end sooner. */
    fun hurry() { live?.hurry(); if (state.value.connected) send(JSONObject().put("type", "presence").put("presence", presence())) }

    /** The phone moved to another network: the old connection would hang for a minute. */
    fun moved() { live?.drop() }

    internal fun send(j: JSONObject) = background { live?.send(j) }

    private fun presence() = JSONObject().put("status", state.value.status).put("activity", activity)

    /** What the game does now (Playing); null when none runs. */
    @Volatile private var activity: JSONObject? = null

    /**
     * Friends see what is played. To the server an "app" is a phone in a pocket, and friends would read only "on the
     * phone": with a game this connects like a launcher on a PC, so the start and the end of a game connect anew.
     */
    fun playing(now: JSONObject?) {
        val before = activity
        if (before?.toString() == now?.toString()) return
        activity = now
        if ((before == null) != (now == null)) moved() else send(JSONObject().put("type", "presence").put("presence", presence()))
    }

    fun setStatus(status: String) {
        keep { put("status", status) }
        state.update { it.copy(status = status) }
        tellState()
        send(JSONObject().put("type", "presence").put("presence", presence()))
    }

    fun typing(friend: String) = send(JSONObject().put("type", "typing").put("to", friend))

    /** On the events' thread, one after another. */
    private fun onEvent(e: JSONObject) {
        val message = e.optJSONObject("message")
        val type = e.optString("type")
        // the messages of friends and groups go on to the game from onMessage, once they are open
        if (message == null || type.startsWith("community")) onLive(e)
        when (type) {
            "ready" -> {
                state.update { it.copy(me = Me(e.getJSONObject("me"))) }
                tellState()
                // each on its own, so one that fails does not take the rest with it
                for (job in listOf(::loadFriends, ::loadGroups, ::loadFeatures, ::publishKey, keys::refresh, { state.value.chat?.let(::load) }, ::loadNotices, clans::load, communities::load, parties::load)) background { job() }
            }
            "presence" -> {
                val id = e.getString("id")
                val p = e.getJSONObject("presence")
                friend(id) { it.with(presence = p) }
                val news = watch.update(id, p)
                val f = state.value.friends.find { it.id == id }
                if (news != null && f != null && !f.muted) {
                    val server = p.optJSONObject("activity")?.takeIf { it.optString("kind") == "server" }?.text("server").orEmpty()
                    onFriend(Ping(id, false, f.name, if (news == "online") t("jest teraz online", "is online now") else if (server.isEmpty()) t("zaczyna grać w Minecraft", "starts playing Minecraft") else t("gra na $server", "plays on $server")))
                }
            }
            "message", "message-edit", "message-delete" -> if (message != null) onMessage(e, message, false, type == "message")
            "group-message", "group-message-edit", "group-message-delete" -> if (message != null) onMessage(e, message, true, type == "group-message")
            "read" -> {
                val by = e.optString("by")
                if (by == me()) e.optString("with").let { with -> friend(with) { it.with(unread = 0) }; onRead(with) }
                else chat(by) { c -> c.with(c.messages.map { if (it.from != by && !it.read) it.read(e.optLong("at")) else it }) }
            }
            "typing" -> {
                val from = e.getString("from")
                state.update { it.copy(typing = it.typing + from) }
                val n = typed.merge(from, 1, Int::plus)
                events.schedule({ if (typed[from] == n) state.update { it.copy(typing = it.typing - from) } }, 5, TimeUnit.SECONDS)
            }
            "friends" -> {
                loadFriends()
                e.optJSONObject("request")?.let(::Person)?.let { onNews(Ping("", false, it.name, t("zaprasza Cię do znajomych", "invites you to be friends"))) }
                e.optJSONObject("accepted")?.let(::Person)?.let { onNews(Ping("", false, it.name, t("przyjmuje Twoje zaproszenie", "accepted your invite"))) }
            }
            "keys" -> {
                users.remove(e.optString("user"))
                groupKeys.clear()
                if (e.optString("user") == me()) keys.refresh()
            }
            "chat-keys", "chat-wraps" -> keys.refresh()
            "groups" -> { groupKeys.clear(); loadGroups() }
            "features" -> { loadFeatures(); clans.load(); communities.load() }
            "achievement", "challenge", "challenges-bonus", "achievements-summary", "wallet", "referral" -> {
                state.update { it.copy(rewards = it.rewards + 1) }
                rewardNews(e)?.let { (title, text) -> onNews(Ping("", false, title, text)) }
            }
            "stream" -> {
                friend(e.getString("id")) { it.streaming(e.optJSONObject("stream")) }
                val f = state.value.friends.find { it.id == e.getString("id") }
                if (e.optBoolean("notify") && f?.stream != null && !f.muted) onNews(Ping(f.id, false, f.name, t("nadaje na żywo: ", "is live: ") + f.stream.title.ifEmpty { f.stream.category }))
            }
            "clan" -> clans.onEvent(e)
            "bug-reply" -> onNews(Ping(SocialNotes.BUG + e.getInt("id"), false, t("Zgłoszenie #${e.getInt("id")}", "Report #${e.getInt("id")}"), t("Masz nową odpowiedź: ", "You have a new answer: ") + e.optString("title")))
            "party" -> parties.onEvent(e.getJSONObject("party"))
            else -> if (type.startsWith("communit")) communities.onEvent(type, e)
        }
    }

    private val typed = ConcurrentHashMap<String, Int>()

    private fun onMessage(event: JSONObject, raw: JSONObject, group: Boolean, fresh: Boolean) {
        val me = me() ?: return
        val from = raw.getString("from")
        val id = if (group) raw.getString("group") else if (from == me) raw.getString("to") else from
        val m = open(raw, group)
        onLive(JSONObject(event.toString()).put("message", view(m)))
        val open = state.value.chat?.takeIf { it.id == id && it.group == group }
        if (open != null) chat(id) { put(it, listOf(m), fresh) }
        if (!fresh) return
        if (group && state.value.groups.none { it.id == id }) loadGroups()
        val at = raw.optLong("at")
        val more = if (from == me || m.event != null || open != null && front) 0 else 1
        if (group) state.update { s -> s.copy(groups = s.groups.map { if (it.id == id) it.with(it.unread + more, at) else it }) }
        else { friend(id) { it.with(unread = it.unread + more, lastAt = at) }; state.update { it.copy(typing = it.typing - from) } }
        if (from == me || m.event != null) return
        if (open != null && front) return markRead(open)
        val who = if (group) state.value.groups.find { it.id == id }?.let { g -> g.members.find { it.id == from }?.let { it.name to g.name } } else state.value.friends.find { it.id == id && !it.muted }?.let { it.name to null }
        if (who != null) onNews(Ping(id, group, who.second ?: who.first, (if (group) "${who.first}: " else "") + shortText(m)))
    }

    private fun shortText(m: Message) = when {
        m.invite?.has("party") == true -> t("zaprasza Cię do drużyny na ", "invites you to a party on ") + m.invite.optString("server")
        m.invite != null -> t("zaprasza Cię na ", "invites you to ") + m.invite.optString("server")
        m.picture != null -> t("wysyła zdjęcie", "sent a picture")
        else -> gifless(m.text)
    }

    internal fun badge(what: String, n: Int) = state.update { it.copy(badges = it.badges + (what to n)) }

    private fun friend(id: String, change: (Friend) -> Friend) = state.update { s -> s.copy(friends = s.friends.map { if (it.id == id) change(it) else it }) }
    private fun chat(id: String, change: (Chat) -> Chat) = state.update { s -> s.chat?.takeIf { it.id == id }?.let { s.copy(chat = change(it)) } ?: s }

    // ---- friends

    private fun friends(res: JSONObject) {
        fun people(name: String) = res.optJSONArray(name)?.objects()?.map(::Person)
        state.update { s ->
            s.copy(
                friends = res.getJSONArray("friends").objects().map { Friend(it, it.getJSONObject("presence"), it.optInt("unread"), it.optLong("lastMessageAt")) },
                incoming = people("incoming").orEmpty(), outgoing = people("outgoing").orEmpty(), blocked = people("blocked"),
            )
        }
    }

    /** Read without opening it. */
    fun read(id: String, group: Boolean) = markRead(Chat(id, group))
    /** An invitation to a server, as a message in the chat. */
    fun inviteToPlay(id: String, server: String) {
        val m = open(call("POST", "/v1/invites/$id", JSONObject().put("server", server)).getJSONObject("message"), false)
        chat(id) { put(it, listOf(m)) }
    }
    /** The conversation's pictures before a message, or the newest ones. */
    fun media(id: String, group: Boolean, before: Long?): Media {
        val res = call("GET", (if (group) "/v1/groups/$id/media" else "/v1/messages/$id/media") + (before?.let { "?before=$it" } ?: ""))
        return Media(openAll(res.getJSONArray("media").objects(), group), res.optBoolean("more"), res.optBoolean("moderator"), res.optJSONObject("limits"))
    }
    /** Doors to friends' worlds for a game started from here; kept as long as the launcher, as the game connects later. */
    private val doors by lazy { Lan(server, ::token, {}, { reason -> android.util.Log.i("SlashClient", "lan: $reason") }) }
    /** The address for the game that leads to the world a friend opened to LAN. */
    fun friendsWorld(id: String) = "127.0.0.1:${doors.join(id)}"

    /** Only the picture: the message stays and says it is gone. */
    fun deletePicture(c: Chat, m: Message) { call("DELETE", "${path(c)}/${m.id}/image") }
    /** `character`: one Minecraft account's own badge in the game. The answer has only what changed. */
    fun setBadge(rank: String, character: String?) {
        val new = call("POST", "/v1/me/badge", JSONObject().put("rank", rank).apply { if (character != null) put("character", character) })
        val all = JSONObject(state.value.me?.raw?.toString() ?: return)
        for (k in new.keys()) all.put(k, new.get(k))
        me(all)
    }

    fun loadFriends() = friends(call("GET", "/v1/friends")).also { state.value.friends.forEach { watch.know(it.id, it.presence) } }
    /** Whether they are friends at once, because the other side had asked before. */
    fun invite(nick: String): Boolean = call("POST", "/v1/friends/requests", JSONObject().put("handle", nick)).also(::friends).optString("status") == "friends"
    fun accept(p: Person) = friends(call("POST", "/v1/friends/requests/${p.id}/accept"))
    /** Turns down an invitation, or takes back one's own. */
    fun decline(p: Person) = friends(call("DELETE", "/v1/friends/requests/${p.id}"))
    fun blockInvite(p: Person) = friends(call("POST", "/v1/friends/requests/${p.id}/block"))
    fun remove(p: Person) = friends(call("DELETE", "/v1/friends/${p.id}"))
    fun block(p: Person) = friends(call("POST", "/v1/friends/${p.id}/block"))
    fun unblock(p: Person) = friends(call("DELETE", "/v1/friends/blocked/${p.id}"))
    fun mute(p: Person, muted: Boolean) = friends(call("POST", "/v1/friends/${p.id}/mute", JSONObject().put("muted", muted)))

    fun setShowServer(show: Boolean) = me(call("POST", "/v1/me", JSONObject().put("showServer", show)))
    /** Puts cosmetics on or off; the answer is the account with what it wears now. */
    fun wear(change: JSONObject) = call("POST", "/v1/me", change).also(::me)
    fun setNick(nick: String) = me(call("POST", "/v1/me/handle", JSONObject().put("handle", nick)))
    internal fun me(j: JSONObject) { if (j.has("id")) state.update { it.copy(me = Me(j)) } }

    private fun loadNotices() = try {
        val list = call("GET", "/v1/me/legal-notices").optJSONArray("notices")?.objects().orEmpty()
        state.update { s -> s.copy(notices = list.map { Notice(it.getString("doc"), it.getInt("version"), it.optString("note")) }) }
    } catch (e: SocialError) {
        // an older server
    }

    fun noticeSeen(n: Notice) {
        state.update { it.copy(notices = it.notices - n) }
        call("POST", "/v1/me/legal-notices/ack", JSONObject().put("doc", n.doc).put("version", n.version))
    }

    @Volatile private var look = 1920 to 90

    /** What the server lets players do now, and how big pictures may be. */
    internal fun loadFeatures() = try {
        val j = call("GET", "/v1/features", auth = false)
        val f = j.optJSONObject("features") ?: JSONObject()
        j.optJSONObject("pictures")?.let { look = it.optInt("maxSide", 1920).coerceIn(640, 3840) to it.optInt("quality", 90).coerceIn(50, 100) }
        state.update { it.copy(pictures = f.optBoolean("chatImages", true), newGroups = f.optBoolean("groups", true), bugs = j.optString("bugs"), off = f.keys().asSequence().filter { k -> !f.optBoolean(k, true) }.toSet()) }
        loadGifs()
    } catch (e: SocialError) {
        // an older server: everything on
    }

    private fun loadGifs() = try {
        val g = call("GET", "/v1/gifs", auth = false)
        state.update { it.copy(gifs = if (g.optBoolean("enabled")) Gifs(g.optString("provider"), g.optBoolean("proxy")) else null) }
    } catch (e: SocialError) {
        state.update { it.copy(gifs = null) }
    }

    /** Through our server when it offers that, so GIPHY and Tenor do not see players' addresses. */
    fun media(url: String) = if (state.value.gifs?.proxy == true) "$server/v1/gifs/media?u=${WebText.enc(url)}" else url

    fun findGifs(sticker: Boolean, query: String, from: String): Pair<List<Gif>, String> {
        val res = call("GET", "/v1/gifs/search?kind=${if (sticker) "sticker" else "gif"}&q=${WebText.enc(query.trim().take(50))}&pos=${WebText.enc(from)}")
        return res.optJSONArray("results").rows().mapNotNull { Gif.of(res.optString("provider"), it) } to res.text("next")
    }

    /** The longer side and the JPEG quality of pictures to send. */
    fun pictureLook() = look

    // ---- groups

    fun loadGroups() = call("GET", "/v1/groups").let { res -> state.update { s -> s.copy(groups = res.getJSONArray("groups").objects().map { Group(it, it.optInt("unread"), it.optLong("lastMessageAt")) }) } }
    private fun ids(people: Collection<String>) = JSONObject().put("members", JSONArray(people))
    fun newGroup(name: String, people: Collection<String>): String = call("POST", "/v1/groups", ids(people).put("name", name)).getJSONObject("group").getString("id").also { loadGroups() }
    fun addMembers(g: Group, people: Collection<String>) { call("POST", "/v1/groups/${g.id}/members", ids(people)); loadGroups() }
    fun removeMember(g: Group, p: Person) { call("DELETE", "/v1/groups/${g.id}/members/${p.id}"); loadGroups() }
    fun renameGroup(g: Group, name: String) { call("POST", "/v1/groups/${g.id}/name", JSONObject().put("name", name)); loadGroups() }
    fun leave(g: Group) { call("POST", "/v1/groups/${g.id}/leave"); loadGroups() }

    // ---- keys of the people one writes with

    private class Keys(val at: Long, val list: List<Pair<String, PublicDevice>>)
    private val users = ConcurrentHashMap<String, Keys>()
    private val groupKeys = ConcurrentHashMap<String, Keys>()
    /** Every key seen for a player: a message is checked against its sender's keys, also of devices removed since. */
    private val seen = ConcurrentHashMap<String, Set<String>>()

    private fun keysIn(user: String?, res: JSONObject) = Keys(System.currentTimeMillis(), res.getJSONArray("keys").objects().map { (user ?: it.getString("user")) to PublicDevice(it.getString("device"), it.getString("pub")) })

    private fun keysOf(user: String): List<PublicDevice> {
        val now = System.currentTimeMillis()
        val k = users[user]?.takeIf { now - it.at < 5 * 60_000 } ?: call("GET", "/v1/keys/$user").let { res ->
            val got = keysIn(user, res)
            seen.merge(user, got.list.map { it.second.pub }.toSet() + res.optJSONArray("past")?.strings().orEmpty()) { a, b -> a + b }
            got.also { users[user] = it }
        }
        return k.list.map { it.second }
    }

    private fun keysOfGroup(group: String): List<Pair<String, PublicDevice>> =
        (groupKeys[group]?.takeIf { System.currentTimeMillis() - it.at < 60_000 } ?: keysIn(null, call("GET", "/v1/groups/$group/keys")).also { groupKeys[group] = it }).list

    /** Null when they could not be fetched now: then a message is not called unverified for that. */
    private fun senders(user: String): Set<String>? {
        repeat(2) { try { keysOf(user); return seen[user].orEmpty() } catch (e: SocialError) { /* once more */ } }
        return null
    }

    /** For handing the history over: who is not a friend any more has no keys to check with. */
    internal fun sendersOrNone(user: String): Set<String> = try { keysOf(user); seen[user].orEmpty() } catch (e: SocialError) { if (e.status == 403 || e.status == 404) emptySet() else throw e }

    private fun publishKey() {
        val k = key()
        keys.revoked = try {
            call("POST", "/v1/keys", JSONObject().put("device", k.device).put("pub", k.publicKey).put("name", device))
            false
        } catch (e: SocialError) {
            if (e.code != "device_revoked") throw e
            true
        }
    }

    /** From ChatKeys: the devices or the backup changed, or (`history`) more messages can be read now. */
    internal fun keysChanged(history: Boolean) {
        if (me() == null) return
        val view = keys.view()
        state.update { it.copy(keys = view) }
        if (history) background { state.value.chat?.let { c -> openAll(c.messages.map { it.raw }, c.group).let { again -> chat(c.id) { put(it, again, false) } } } }
    }

    // ---- messages

    private val imageKeys = ConcurrentHashMap<String, ImageKey>()

    private fun open(raw: JSONObject, group: Boolean) = openAll(listOf(raw), group)[0]

    private fun openAll(raw: List<JSONObject>, group: Boolean): List<Message> {
        // a group's messages are not checked for who sent them, as on a PC
        val senders = if (group) emptyMap() else raw.map { it.getString("from") }.toSet().associateWith(::senders)
        return raw.map { open(it, group, senders[it.getString("from")]) }
    }

    private fun open(raw: JSONObject, group: Boolean, senders: Set<String>?): Message {
        val from = raw.getString("from")
        val aad = if (group) "group:${raw.getString("group")}|$from" else "$from|${raw.getString("to")}"
        fun read(text: String, field: String): Opened? {
            if (!ChatCrypto.isEncrypted(text)) return null
            val ref = Ref(if (group) "g" else "m", raw.getLong("id"), field)
            return if (senders != null) keys.openVerified(text, aad, from, senders, ref) else keys.open(text, aad, ref)?.let { Opened(it, true) }
        }
        val image = raw.optJSONObject("image")
        // a picture whose key is not surely the friend's stays closed
        val k = image?.let { read(it.optString("key"), "image") }?.takeIf { it.verified }?.let { ChatCrypto.parseKey(it.text) }
        val id = image?.optString("id")?.takeIf { Regex("[\\w-]{22}").matches(it) }
        if (k != null && id != null) imageKeys[id] = k
        val removed = raw.optJSONObject("imageRemoved")
        val text = raw.optString("text")
        val sealed = ChatCrypto.isEncrypted(text)
        val got = read(text, "text")
        val shown = when {
            removed != null -> if (removed.optBoolean("expired")) t("Zdjęcie wygasło i zniknęło z serwera.", "The picture expired and is gone from the server.") else t("Zdjęcie usunięte", "Picture deleted")
            !sealed -> text
            got == null -> t("Wiadomość zaszyfrowana dla innego urządzenia.", "Message encrypted for another device.")
            got.verified -> got.text
            else -> t("[Nie można potwierdzić nadawcy] ", "[Sender cannot be confirmed] ") + got.text
        }
        return Message(raw, shown, sealed, sealed && got == null || image != null && k == null, if (k != null) id else null, k?.w ?: 0, k?.h ?: 0)
    }

    /** Messages put into a conversation in the order they were sent; a change of one that is not there changes nothing. */
    private fun put(c: Chat, new: List<Message>, add: Boolean = true): Chat {
        val have = c.messages.associateByTo(java.util.TreeMap()) { it.id }
        for (m in new) if (add || m.id in have) have[m.id] = m
        return c.with(have.values.toList())
    }

    private fun path(c: Chat) = if (c.group) "/v1/groups/${c.id}/messages" else "/v1/messages/${c.id}"

    fun openChat(id: String, group: Boolean) {
        val c = Chat(id, group)
        state.update { it.copy(chat = c) }
        load(c)
        if (group) {
            val can = keysOfGroup(id).map { it.first }.toSet()
            val names = state.value.groups.find { it.id == id }?.members.orEmpty().filter { it.id !in can && it.id != me() }.map { it.name }
            chat(id) { it.with(cannotRead = names) }
        }
    }

    fun closeChat() = state.update { it.copy(chat = null) }

    /** The newest page, also after a break in the connection: the server does not repeat what came meanwhile. */
    private fun load(c: Chat) {
        val res = call("GET", "${path(c)}?limit=$PAGE")
        val page = openAll(res.getJSONArray("messages").objects(), c.group)
        chat(c.id) { now ->
            // more came than one page: what was shown before goes, so no gap is left between
            val gap = now.messages.isNotEmpty() && page.size == PAGE && page[0].id > now.messages.last().id
            put(if (gap) now.with(emptyList()) else now, page).with(more = if (now.loaded && !gap) now.more else page.size == PAGE, loaded = true, editMs = if (res.has("editWindowMs")) res.optLong("editWindowMs") else null, moderator = res.text("moderator"))
        }
        if (front) markRead(c)
    }

    fun older() {
        val c = state.value.chat ?: return
        val first = c.messages.firstOrNull() ?: return
        val page = openAll(call("GET", "${path(c)}?limit=$PAGE&before=${first.id}").getJSONArray("messages").objects(), c.group)
        chat(c.id) { put(it, page).with(more = page.size == PAGE) }
    }

    private fun markRead(c: Chat) {
        call("POST", (if (c.group) "/v1/groups/" else "/v1/messages/") + "${c.id}/read")
        wasRead(c.id, c.group)
    }

    private fun wasRead(id: String, group: Boolean) {
        if (group) state.update { s -> s.copy(groups = s.groups.map { if (it.id == id) it.with(unread = 0) else it }) } else friend(id) { it.with(unread = 0) }
        onRead(id)
    }

    /** Seals texts for everyone who should read them, with one look at their keys. Never gives a text back open. */
    private fun sealer(id: String, group: Boolean): (String) -> String {
        val me = me() ?: throw SocialError("offline", 0)
        val own = key()
        val others = if (group) keysOfGroup(id).map { it.second } else keysOf(id).ifEmpty { throw NoKeys() } + keysOf(me)
        val devices = others.filter { it.device != own.device }.distinctBy { it.device } + PublicDevice(own.device, own.publicKey)
        val aad = if (group) "group:$id|$me" else "$me|$id"
        return { ChatCrypto.encrypt(it, own, devices, aad) }
    }

    /** Throws NoKeys for a friend who cannot read encrypted messages; `open` sends as it is, once the player said so. */
    fun send(id: String, group: Boolean, text: String, open: Boolean = false) {
        if (text.isBlank()) throw SocialError("empty", 0)
        if (text.length > MAX_TEXT) throw SocialError("too_long", 0)
        val body = try { sealer(id, group)(text) } catch (e: NoKeys) { if (open) text else throw e }
        post(id, group, JSONObject().put("text", body))
    }

    private fun post(id: String, group: Boolean, body: JSONObject): Message {
        val m = open(call("POST", path(Chat(id, group)), body).getJSONObject("message"), group)
        chat(id) { put(it, listOf(m)) }
        return m
    }

    /** The new words, sealed like the old ones: what was encrypted never goes out open. */
    fun edit(c: Chat, m: Message, text: String) {
        if (text.isBlank()) throw SocialError("empty", 0)
        if (text.length > MAX_TEXT) throw SocialError("too_long", 0)
        val body = try { sealer(c.id, c.group)(text) } catch (e: NoKeys) { if (m.sealed) throw e else text }
        val new = open(call("POST", "${path(c)}/${m.id}/edit", JSONObject().put("text", body)).getJSONObject("message"), c.group)
        chat(c.id) { put(it, listOf(new), false) }
    }

    fun delete(c: Chat, m: Message) {
        val new = open(call("DELETE", "${path(c)}/${m.id}").getJSONObject("message"), c.group)
        chat(c.id) { put(it, listOf(new), false) }
    }

    /** A group's founder and the server's admin can allow only smaller pictures there. */
    fun mostPicture(id: String, group: Boolean): Int {
        val most = if (group) try { call("GET", "/v1/groups/$id/media?limit=1").optJSONObject("limits")?.optInt("maxBytes") ?: 0 } catch (e: SocialError) { 0 } else 0
        // less what encryption adds
        return if (most > 64) minOf(MAX_PICTURE, most - 64) else MAX_PICTURE
    }

    fun sendPicture(id: String, group: Boolean, jpeg: ByteArray, w: Int, h: Int): Message {
        if (jpeg.size > MAX_PICTURE) throw SocialError("too_large", 0)
        val seal = sealer(id, group)
        val (blob, key) = ChatCrypto.sealImage(jpeg, w, h)
        val up = json(http("POST", if (group) "/v1/groups/$id/images" else "/v1/images/$id", blob, "application/octet-stream", true)).getString("id")
        synchronized(images) { images[up] = jpeg }
        // the text is what an older launcher shows instead
        return post(id, group, JSONObject().put("text", seal(t("[Zrzut ekranu]", "[Screenshot]"))).put("image", JSONObject().put("id", up).put("key", seal(ChatCrypto.keyText(key)))))
    }

    /** Pictures opened lately, so scrolling does not download them again. */
    private val images = object : LinkedHashMap<String, ByteArray>(16, .75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, ByteArray>) = size > 1 && values.sumOf { it.size } > 32 shl 20
    }

    fun picture(id: String): ByteArray = kept(id) {
        val key = imageKeys[id] ?: throw SocialError("not_found", 404)
        try { ChatCrypto.openImage(download("/v1/images/$id"), key) } catch (e: java.security.GeneralSecurityException) { throw SocialError("bad_image", 0) }
    }

    private fun download(path: String, auth: Boolean = true) = http("GET", path, null, "", auth)

    // ---- for the game (Bridge)

    /** A message as the mod reads it: open, and without the key of its picture. */
    fun view(m: Message): JSONObject = JSONObject(m.raw.toString()).put("text", m.text).apply {
        optJSONObject("image")?.let { i ->
            put("image", JSONObject().put("id", i.optString("id")).apply { if (m.picture != null) put("w", m.w).put("h", m.h) else put("unreadable", true) })
        }
    }

    /**
     * The game's request: what it writes is sealed on the way out, and what it reads is opened on the way in.
     * `mod` is its version: by it the server tells which cosmetics the game can draw.
     */
    fun chatCall(method: String, path: String, body: JSONObject?, mod: String): JSONObject {
        // a community's chat is on the server as it is
        if (path.startsWith("/v1/communities")) return call(method, path, body, who = "mod/$mod")
        val to = conversation.find(path)
        val group = to?.groupValues?.get(1) == "groups"
        val id = to?.groupValues?.get(2).orEmpty()
        if (method == "POST" && to != null && body?.has("text") == true) {
            val text = body.getString("text")
            if (text.length > MAX_TEXT) throw SocialError("too_long", 0)
            body.put("text", sealer(id, group)(text))
        }
        val res = call(method, path, body, who = "mod/$mod")
        if (path == "/v1/me") me(res)
        // an invitation taken or a friend muted in the game shows here too
        if (path.startsWith("/v1/friends") && res.has("friends")) friends(res)
        if (to != null && path.endsWith("/read")) wasRead(id, group)
        res.optJSONArray("messages")?.let { res.put("messages", JSONArray(openAll(it.objects(), group).map(::view))) }
        res.optJSONObject("message")?.takeIf { it.has("from") }?.let { res.put("message", view(open(it, it.has("group")))) }
        return res
    }

    /** A picture to a community's channel, where nothing is encrypted. */
    fun sendCommunityPicture(community: String, channel: String, jpeg: ByteArray): JSONObject {
        val at = "/v1/communities/$community/channels/$channel"
        val id = json(http("POST", "$at/images", jpeg, "application/octet-stream", true)).getString("id")
        return call("POST", "$at/messages", JSONObject().put("image", id).put("lang", t("pl", "en"))).getJSONObject("message")
    }

    fun communityPicture(community: String, id: String) = kept("c:$id") { download("/v1/communities/$community/images/$id") }

    /** Of a clan ("clans") or a community ("communities"); a version of a logo never changes. */
    fun logo(kind: String, id: String, version: String) = kept("$kind:$id:$version") { download("/v1/$kind/$id/logo.png?v=$version") }

    private var gifs = 0L to false

    /** A GIF's still frame: through our server when it says so, and then GIPHY and Tenor do not see the player's address. */
    fun gif(url: String): ByteArray {
        if (!gifUrl.matches(url)) throw SocialError("bad_url", 0)
        if (System.currentTimeMillis() - gifs.first > 5 * 60_000) gifs = System.currentTimeMillis() to try { call("GET", "/v1/gifs", auth = false).optBoolean("proxy") } catch (e: SocialError) { false }
        return kept(url) { if (gifs.second) download("/v1/gifs/media?u=${WebText.enc(url)}", false) else WebText.bytes(url, 8 shl 20) }
    }

    internal fun kept(id: String, load: () -> ByteArray): ByteArray =
        synchronized(images) { images[id] } ?: load().also { synchronized(images) { images[id] = it } }

    companion object {
        const val MAX_TEXT = 2000
        const val MAX_PICTURE = 4 * 1024 * 1024 - 64
        private const val PAGE = 40
        /** A request about a conversation's messages, and whose. */
        private val conversation = Regex("^/v1/(messages|groups)/([\\w-]+)(?:/|\\?|$)")
        /** Only the hosts GIPHY and Tenor keep their pictures on. */
        private val gifUrl = Regex("https://(?:(?:media\\d?|i)\\.giphy\\.com|(?:media\\d?|c)\\.tenor\\.com)/[^\\s\"<>\\\\]{1,450}")

        /** 1-5 s, then 4 s, 8 s... up to a minute, each a third more or less, so phones do not all come back in one second. */
        fun retryDelay(n: Int) = if (n <= 0) Random.nextLong(1000, 5000) else (minOf(60_000L, 2000L shl minOf(n, 5)) * Random.nextDouble(.7, 1.3)).toLong()

        /** A debug build can talk to a server on the desk: http://10.0.2.2:8811 in the emulator. */
        fun address(context: Context) = File(context.filesDir, "test-server").takeIf { BuildConfig.DEBUG && it.exists() }?.readText()?.trim()?.ifEmpty { null } ?: "https://slashclient.pl"

        @Volatile private var one: Social? = null

        /** The one for the whole launcher, and only in its own process: two would write over each other's session and chat keys. */
        fun of(context: Context): Social = one ?: synchronized(this) {
            one ?: context.applicationContext.let { app ->
                val file = File(app.filesDir, "social")
                Social(
                    address(app), "SlashClient Android · ${Build.MODEL}".take(60), BuildConfig.VERSION_NAME,
                    {
                        if (!file.exists()) null else Accounts.unseal(file) ?: Accounts.unseal(file) ?: null.also {
                            // the chat key is in there: set aside, not written over, should the phone's key store open again
                            file.renameTo(File(app.filesDir, "social-${System.currentTimeMillis()}.old"))
                        }
                    },
                ) { Accounts.seal(file, it) }.also { s -> SocialNotes(app, s); one = s }
            }
        }
    }
}

internal fun ago(at: Long): String {
    val m = (System.currentTimeMillis() - at) / 60_000
    return when {
        m < 1 -> t("przed chwilą", "just now")
        m < 60 -> t("$m min temu", "$m min ago")
        m < 48 * 60 -> t("${m / 60} godz. temu", "${m / 60} h ago")
        else -> t("${m / 1440} dni temu", "${m / 1440} days ago")
    }
}

private fun socialText(code: String, wait: Int) = when (code) {
    "offline" -> t("Nie można połączyć się z serwerem znajomych.", "The friends server cannot be reached.")
    "unauthorized" -> t("Sesja wygasła. Zaloguj się ponownie.", "Your session expired. Sign in again.")
    "not_found" -> t("Nie ma takiego gracza w SlashClient.", "There is no such player in SlashClient.")
    "self" -> t("Nie możesz zaprosić samego siebie.", "You cannot invite yourself.")
    "already_friends" -> t("Jesteście już znajomymi.", "You are friends already.")
    "blocked" -> t("Ten gracz nie przyjmuje od Ciebie zaproszeń.", "This player does not take invites from you.")
    "not_friends" -> t("Możecie pisać tylko do znajomych.", "You can only write to friends.")
    "too_long" -> t("Wiadomość jest za długa (maks. 2000 znaków).", "The message is too long (2000 characters at most).")
    "empty" -> t("Wiadomość jest pusta.", "The message is empty.")
    "rate_limited", "slow_down" -> if (wait > 0) t("Za szybko. Odczekaj $wait s.", "Too fast. Wait $wait s.") else t("Za szybko. Odczekaj chwilę.", "Too fast. Wait a moment.")
    "feature_disabled" -> t("Ta funkcja jest chwilowo wyłączona przez administratora.", "An administrator turned this off for now.")
    "bad_name" -> t("Nick musi mieć 3–16 znaków: litery, cyfry lub _.", "A nick has 3–16 characters: letters, digits or _.")
    "login_expired" -> t("Logowanie wygasło. Spróbuj ponownie.", "The sign-in expired. Try again.")
    "not_verified" -> t("Mojang nie potwierdził konta Minecraft. Spróbuj ponownie.", "Mojang did not confirm the Minecraft account. Try again.")
    "registration_closed" -> t("Zakładanie nowych kont jest teraz wyłączone.", "New accounts are turned off now.")
    "bad_handle" -> t("Nick: od 1 do 24 znaków, tylko litery bez polskich znaków, cyfry, _ i kropka.", "Nick: 1 to 24 characters, only plain letters, digits, _ and a dot.")
    "handle_taken" -> t("Ten nick ma już ktoś inny.", "Someone else has this nick.")
    "handle_reserved" -> t("Tego nicku nie można wybrać.", "This nick cannot be picked.")
    "handle_cooldown" -> t("Nick możesz zmienić dopiero później.", "You can change your nick only later.")
    "provider_disabled" -> t("Ten sposób logowania jest wyłączony na serwerze.", "This way to sign in is turned off on the server.")
    "provider_denied" -> t("Logowanie zostało anulowane.", "The sign-in was cancelled.")
    "provider_failed" -> t("Nie udało się potwierdzić logowania. Spróbuj ponownie.", "The sign-in could not be confirmed. Try again.")
    "already_linked" -> t("To konto jest już połączone z innym kontem SlashClient.", "This account is linked to another SlashClient account.")
    "last_provider" -> t("To jedyny sposób logowania. Najpierw połącz inny.", "This is the only way to sign in. Link another one first.")
    "not_linked" -> t("To konto nie jest podpięte do żadnego konta SlashClient. Zaloguj się kontem Minecraft i podepnij je w „Konto i czat”.", "This account is not linked to any SlashClient account. Sign in with Minecraft and link it in “Account and chat”.")
    "banned" -> t("To konto SlashClient jest zablokowane.", "This SlashClient account is banned.")
    "move_has_files" -> t("Tamto konto ma zrzuty, klipy, zdjęcia w czacie albo profile w chmurze. Zaloguj się na nie i najpierw je usuń albo podepnij tam inny sposób logowania.", "That account has screenshots, clips, chat pictures or cloud profiles. Sign in to it and delete them first, or link another way to sign in there.")
    "move_has_support" -> t("Tamto konto ma aktywne wsparcie miesięczne. Zaloguj się na nie i najpierw anuluj subskrypcję albo podepnij tam inny sposób logowania.", "That account has active monthly support. Sign in to it and cancel the subscription first, or link another way to sign in there.")
    "move_banned" -> t("Tamto konto jest zablokowane, więc tego logowania nie da się przenieść.", "That account is banned, so this login cannot be moved.")
    "config_admin" -> t("Tamto konto jest adminem z konfiguracji serwera, więc tego logowania nie da się przenieść.", "That account is an admin by the server's configuration, so this login cannot be moved.")
    "bad_group_name" -> t("Nazwa grupy: 1–32 znaki.", "Group name: 1–32 characters.")
    "too_many" -> t("Za dużo osób naraz.", "Too many people at once.")
    "too_many_groups" -> t("Jesteś już w zbyt wielu grupach.", "You are in too many groups already.")
    "not_owner" -> t("Tylko założyciel grupy może usuwać innych.", "Only the group's founder can remove others.")
    "clan_chat" -> t("Członków czatu klanu zmienia się w klanie.", "Members of a clan's chat change in the clan.")
    "too_large" -> t("Obraz jest za duży.", "The picture is too big.")
    "image_quota" -> t("Wysłano dziś za dużo obrazów. Spróbuj jutro.", "Too many pictures sent today. Try tomorrow.")
    "bad_image" -> t("Nie udało się otworzyć albo wysłać obrazu.", "The picture could not be opened or sent.")
    "media_limit" -> t("Masz już za dużo udostępnionych zrzutów i klipów. Usuń któryś link i spróbuj ponownie.", "You have too many shared screenshots and clips already. Delete a link and try again.")
    "media_quota" -> t("Twoje udostępnione zrzuty i klipy zajmują już całe miejsce. Usuń któryś link i spróbuj ponownie.", "Your shared screenshots and clips take up all the space. Delete a link and try again.")
    "bad_media" -> t("Serwer nie przyjął tego pliku.", "The server did not accept this file.")
    "chat_media_full" -> t("Ten czat ma już pełny limit multimediów – usuń stare albo poczekaj.", "This chat's media limit is full – delete old ones or wait.")
    "chat_media_daily" -> t("Wysłano dziś do tego czatu za dużo zdjęć. Spróbuj jutro.", "Too many pictures were sent to this chat today. Try tomorrow.")
    "not_enough_sparks" -> t("Za mało Iskier.", "Not enough Sparks.")
    "owned" -> t("Masz już ten przedmiot.", "You already have this item.")
    "not_for_sale" -> t("Tego nie ma w sklepie.", "This is not in the shop.")
    "bad_cape", "bad_item" -> t("Tego przedmiotu nie możesz teraz założyć.", "You cannot wear this item now.")
    "private", "friends" -> t("Ten profil jest prywatny.", "This profile is private.")
    "cloud_limit" -> t("Na koncie jest już najwięcej profili, ile można. Usuń któryś i spróbuj ponownie.", "Your account already holds as many profiles as it can. Delete one and try again.")
    "cloud_quota" -> t("Profile na koncie zajmują już całe miejsce. Usuń któryś i spróbuj ponownie.", "The profiles on your account take up all the space. Delete one and try again.")
    "cloud_conflict" -> t("Ten profil zmienił się na innym urządzeniu.", "This profile was changed on another device.")
    "share_limit" -> t("Masz już za dużo udostępnionych profili. Usuń któryś kod i spróbuj ponownie.", "You have too many shared profiles already. Delete one of the codes and try again.")
    "share_quota" -> t("Udostępnione profile zajmują już całe miejsce. Usuń któryś kod i spróbuj ponownie.", "Your shared profiles take up all the space. Delete one of the codes and try again.")
    "not_a_pack" -> t("Serwer nie przyjął tego profilu.", "The server did not accept this profile.")
    "storage_full", "storage_unavailable" -> t("Serwer nie ma teraz miejsca, żeby to zapisać. Spróbuj później.", "The server has no room to keep this right now. Try later.")
    "bad_code" -> t("Nie ma takiego kodu.", "There is no such code.")
    "own_code" -> t("To Twój własny kod.", "This is your own code.")
    "too_late" -> t("Kod można wpisać tylko w ciągu kilku dni od założenia konta.", "A code can only be entered within a few days of making the account.")
    "already_redeemed" -> t("Na tym koncie jest już wpisany kod znajomego.", "This account already has a friend's code.")
    "cycle" -> t("Nie możesz wpisać kodu kogoś, kogo sam zaprosiłeś.", "You cannot enter the code of someone you invited.")
    "disabled" -> t("Zaproszenia są teraz wyłączone.", "Invites are turned off now.")
    // one's own messages
    "not_author" -> t("Możesz zmieniać tylko swoje wiadomości.", "You can only change your own messages.")
    "not_editable" -> t("Tej wiadomości nie można edytować.", "This message cannot be edited.")
    "edit_expired" -> t("Minął czas na edycję tej wiadomości.", "The time to edit this message is over.")
    // GIFs
    "gifs_unavailable", "gifs_disabled" -> t("GIF-y są teraz wyłączone.", "GIFs are off now.")
    "gifs_failed" -> t("Nie udało się wczytać GIF-ów. Spróbuj za chwilę.", "GIFs could not be loaded. Try again in a moment.")
    "bad_gif" -> t("Tego GIF-a nie można wysłać.", "This GIF cannot be sent.")
    // clans
    "bad_tag" -> t("Tag: same litery bez polskich znaków i cyfry, w klanie 2–5, w społeczności 2–6.", "Tag: plain letters and digits only, 2–5 in a clan, 2–6 in a community.")
    "offensive_tag", "offensive_name", "offensive_description" -> t("Ten tekst jest niedozwolony. Wybierz inny.", "This text is not allowed. Pick another one.")
    "bad_clan_name" -> t("Nazwa klanu: 3–32 znaki.", "Clan name: 3–32 characters.")
    "tag_taken" -> t("Ten tag jest już zajęty.", "This tag is taken.")
    "already_in_clan" -> t("Ten gracz albo Ty jesteś już w klanie. Najpierw trzeba go opuścić.", "You or this player are in a clan already. It has to be left first.")
    "already_member" -> t("Ten gracz już tu jest.", "This player is here already.")
    "clan_full" -> t("Klan jest pełny.", "The clan is full.")
    "no_clan" -> t("Nie jesteś w klanie.", "You are not in a clan.")
    "not_allowed" -> t("Nie masz do tego uprawnień.", "You are not allowed to do this.")
    "owner_must_transfer" -> t("Założyciel nie może odejść: przekaż to komuś albo usuń całość.", "The founder cannot leave: hand it over to someone or delete it.")
    "not_an_image" -> t("To nie jest obraz.", "This is not a picture.")
    // parties
    "bad_server" -> t("To nie wygląda na adres serwera.", "This does not look like a server's address.")
    "not_leader" -> t("Tylko lider może rozwiązać drużynę.", "Only the leader can disband the party.")
    // communities
    "bad_community_name" -> t("Nazwa społeczności: 3–40 znaków.", "Community name: 3–40 characters.")
    "bad_description" -> t("Opis jest za długi albo ma niedozwolone znaki.", "The description is too long or has characters that are not allowed.")
    "too_many_communities" -> t("Jesteś już w zbyt wielu społecznościach. Opuść którąś.", "You are in too many communities already. Leave one.")
    "too_many_owned" -> t("Masz już najwięcej społeczności, ile można założyć.", "You have as many communities of your own as one can have.")
    "community_full" -> t("Społeczność jest pełna.", "The community is full.")
    "community_banned" -> t("Masz bana w tej społeczności.", "You are banned from this community.")
    "banned_user" -> t("Ten gracz ma bana w tej społeczności. Najpierw go zdejmij.", "This player is banned from this community. Lift the ban first.")
    "already_requested" -> t("Prośba już czeka na moderatorów.", "Your request already waits for the moderators.")
    "invite_only" -> t("Do tej społeczności dołącza się tylko na zaproszenie.", "This community is joined by invitation only.")
    "invite_not_found" -> t("Nie ma takiego zaproszenia.", "There is no such invite.")
    "invite_expired" -> t("To zaproszenie już nie działa.", "This invite does not work any more.")
    "too_many_requests" -> t("Za dużo osób czeka na przyjęcie. Spróbuj później.", "Too many people wait to be let in. Try later.")
    "community_muted" -> t("Wyciszono Cię w tej społeczności.", "You are muted in this community.")
    "read_only_channel" -> t("W tym kanale możesz tylko czytać.", "You can only read in this channel.")
    "already_reported" -> t("Ta wiadomość jest już przez Ciebie zgłoszona.", "You have reported this message already.")
    "not_member" -> t("Ten gracz nie jest w społeczności.", "This player is not in the community.")
    "bad_reply", "reply_deleted" -> t("Na tę wiadomość nie można już odpowiedzieć.", "This message cannot be replied to any more.")
    "slow_mode" -> t("Tryb powolny: możesz napisać za $wait s.", "Slow mode: you can write in $wait s.")
    "bad_reaction" -> t("Tej reakcji nie można dodać.", "This reaction cannot be added.")
    "too_many_reactions" -> t("Pod tą wiadomością jest już najwięcej różnych reakcji.", "This message has as many different reactions as it can.")
    "too_many_pins" -> t("W tym kanale przypięto już najwięcej wiadomości. Najpierw odepnij którąś.", "This channel has as many pinned messages as it can. Unpin one first.")
    "too_many_channels" -> t("Ta społeczność ma już najwięcej kanałów. Usuń któryś.", "This community has as many channels as it can. Delete one.")
    "bad_channel_name" -> t("Nazwa kanału: 2–24 znaki – litery, cyfry, - i _.", "Channel name: 2–24 characters – letters, digits, - and _.")
    "channel_taken" -> t("Kanał o tej nazwie już jest.", "There is a channel with this name already.")
    "builtin_channel" -> t("Wbudowanego kanału nie można przemianować, ukryć ani usunąć.", "A built-in channel cannot be renamed, hidden or deleted.")
    "too_many_roles" -> t("Ta społeczność ma już najwięcej własnych ról. Usuń którąś.", "This community has as many roles of its own as it can. Delete one.")
    "bad_role_name" -> t("Nazwa roli: 1–24 znaki.", "Role name: 1–24 characters.")
    "role_taken" -> t("Rola o tej nazwie już jest.", "There is a role with this name already.")
    "too_many_links" -> t("Za dużo linków. Usuń któryś.", "Too many links. Delete one.")
    "bad_poll" -> t("Ankieta: pytanie i 2–10 różnych odpowiedzi.", "A poll: a question and 2–10 different answers.")
    "bad_poll_end" -> t("Ankieta trwa najwyżej miesiąc.", "A poll lasts a month at most.")
    "poll_closed" -> t("Ta ankieta jest już zakończona.", "This poll is over.")
    // bug reports
    "title_too_short" -> t("Napisz w tytule trochę więcej (co najmniej 4 znaki).", "Say a little more in the title (4 characters at least).")
    "body_too_short" -> t("Opisz błąd trochę dokładniej (co najmniej 10 znaków).", "Describe the bug a little more (10 characters at least).")
    "daily_limit" -> t("Serwer nie przyjmuje dziś więcej logów. Wyślij zgłoszenie bez logu.", "The server takes no more logs today. Send the report without the log.")
    else -> t("Błąd serwera znajomych ($code).", "Friends server error ($code).")
}
