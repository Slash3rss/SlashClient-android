package pl.slashclient.launcher

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What the bridge needs from the phone itself; the tests put their own here. */
interface Phone {
    val cache: File
    /** The mod's version. */
    val mod: String
    /** Everyone signed in, without their tokens; `current` is who the game plays as. */
    fun accounts(): JSONArray
    /** The session of the account picked in the game's menu, once the player said yes. */
    fun use(id: String): JSONObject
    /** The game's own session, renewed when it is about to end or with `force`; null for an account no game plays as. */
    fun session(force: Boolean, uuid: String?): JSONObject?
    fun notify(title: String, text: String)
    /** A screenshot from one of the profiles as a JPEG to send, and its size. */
    fun screenshot(path: String): Triple<ByteArray, Int, Int>
    /** Any picture as a PNG, which is all the game reads, with no side longer than `side`. */
    fun png(picture: ByteArray, side: Int): ByteArray
}

/**
 * The small HTTP server through which SlashClient HUD in the game reaches friends and chat (src/main/bridge.ts on a PC,
 * with the same addresses and answers). The game never sees the account's token: it has this server's address and a key,
 * and only what is named here can be asked for. Other apps on the phone see the port too, and get nothing without the key.
 */
class Bridge(private val social: Social, private val key: String, private val phone: Phone, private val playing: Playing) {
    val lan = Lan(social.server, social::token, social::send) { push(JSONObject().put("type", "lan-failed").put("reason", it)) }

    private class Answer(val status: Int, val type: String, val data: ByteArray)
    private class Request(val method: String, val url: String, val headers: Map<String, String>, private val sent: ByteArray) {
        /** Nothing at all counts as an empty one. */
        val body by lazy { String(sent).let { if (it.isBlank()) JSONObject() else JSONObject(it) } }
        fun text(name: String) = body.opt(name) as? String
    }

    private fun json(status: Int, body: JSONObject) = Answer(status, JSON, body.toString().toByteArray())
    private fun ok(body: JSONObject = JSONObject().put("ok", true)) = json(200, body)
    private fun ok(list: List<JSONObject>) = Answer(200, JSON, JSONArray(list).toString().toByteArray())
    private fun no(status: Int, code: String) = json(status, JSONObject().put("error", code))
    private fun png(data: ByteArray) = Answer(200, "image/png", data)

    // ---- news for the game

    private val lock = Object()
    private var seq = 0L
    private var events = listOf<JSONObject>()
    /** When the game last asked for news: a mod that does not ask shows no messages either. */
    @Volatile var asked = 0L
        private set

    fun start() {
        social.onLive = { e ->
            push(e)
            when (e.optString("type")) {
                // the server forgets an open world with the connection
                "ready" -> lan.say()
                "lan-connect" -> lan.accept(e.optString("id"))
            }
        }
    }

    fun stop() {
        social.onLive = {}
        lan.stop()
        synchronized(lock) { lock.notifyAll() }
    }

    fun push(event: JSONObject) {
        val type = event.optString("type")
        if (type !in FORWARDED) return
        synchronized(lock) {
            // a friend's position comes every 2 seconds: only the newest waits, so they never crowd out messages
            if (type == "friend-position") events = events.filter { it.optString("type") != type || it.optString("from") != event.optString("from") }
            events = (events + JSONObject(event.toString()).put("seq", ++seq)).takeLast(KEEP)
            lock.notifyAll()
        }
    }

    /** News after `after`; with none, waits for some. */
    private fun news(after: Long): Answer = synchronized(lock) {
        asked = System.currentTimeMillis()
        // a launcher started anew counts from 0 again: the game catches up from there
        if (after > seq) return ok(JSONObject().put("seq", seq).put("events", JSONArray()))
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(POLL)
        while (after >= seq) {
            val left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())
            if (left <= 0) break
            lock.wait(left)
        }
        asked = System.currentTimeMillis()
        ok(JSONObject().put("seq", seq).put("events", JSONArray(events.filter { it.getLong("seq") > after })))
    }

    // ---- one connection, one request

    fun serve(input: InputStream, output: OutputStream) {
        val from = input.buffered()
        val answer = try {
            val r = read(from) ?: return
            if (!MessageDigest.isEqual(r.headers["authorization"].orEmpty().removePrefix("Bearer ").toByteArray(), key.toByteArray())) no(401, "unauthorized") else answer(r)
        } catch (e: Exception) {
            failed(500, e)
        }
        output.write("HTTP/1.1 ${answer.status} -\r\nContent-Type: ${answer.type}\r\nContent-Length: ${answer.data.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray() + answer.data)
        output.flush()
    }

    /** Null when the other side said nothing. The wiki screen also offers HTTP/2; without an answer to that it goes on with 1.1. */
    private fun read(from: InputStream): Request? {
        var total = 0
        fun line(): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val c = from.read()
                if (c < 0) return null
                if (++total > MOST) throw SocialError("too_large", 0)
                if (c == '\n'.code) return out.toString("ISO-8859-1").trimEnd('\r')
                out.write(c)
            }
        }
        val first = line()?.split(' ') ?: return null
        if (first.size != 3) throw IOException("not HTTP")
        val headers = generateSequence { line()?.ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val size = headers["content-length"]?.toIntOrNull() ?: 0
        // read whole also when the answer is no: closing over unread bytes would throw the answer away
        val data = ByteArray(size.coerceIn(0, 1 shl 20))
        DataInputStream(from).readFully(data)
        if (size !in 0..MOST) throw SocialError("too_large", 0)
        return Request(first[0], first[1], headers, data)
    }

    /** A short code the mod knows, or a sentence for the player; what broke here is only for the phone's log. */
    private fun failed(status: Int, e: Exception): Answer = when (e) {
        is SocialError -> json(status, JSONObject().put("error", e.coded).apply { if (e.status > 0) put("status", e.status) })
        is Problem -> no(status, e.message!!)
        is NotThere -> no(status, "not_found")
        is JSONException -> no(400, "bad_request")
        is IOException -> no(status, "offline")
        else -> {
            System.err.println("SlashClient bridge: $e")
            no(status, t("Launcher nie mógł tego zrobić. Spróbuj ponownie.", "The launcher could not do this. Try again."))
        }
    }

    private fun answer(r: Request): Answer {
        val get = r.method == "GET"
        val post = r.method == "POST"
        fun matching(re: Regex) = if (get) re.matchEntire(r.url)?.groupValues else null
        return when {
            get && r.url == "/state" -> social.state.value.let { s ->
                ok(JSONObject().put("signedIn", s.me != null).put("user", s.me?.raw).put("connected", s.connected).put("status", s.status).put("events", JSONArray(FORWARDED)))
            }
            get && r.url.startsWith("/events") -> news(query(r.url)["after"]?.toLongOrNull() ?: 0)

            get && r.url == "/accounts" -> ok(JSONObject().put("accounts", phone.accounts()))
            post && r.url == "/accounts/use" -> attempt(502) { r.text("id")?.let { ok(phone.use(it)) } ?: BAD }
            get && (r.url == "/session" || r.url == "/session?force=1") -> attempt(502) {
                phone.session(r.url.endsWith("force=1"), r.headers["x-slashclient-account"])?.let(::ok) ?: no(404, "no_game_account")
            }

            post && r.url == "/lan/host" -> {
                val port = (r.body.opt("port") as? Int)?.takeIf { it in 1..65535 }
                if (port == null && (!r.body.has("port") || !r.body.isNull("port"))) return BAD
                fun count(name: String) = (r.body.opt(name) as? Int ?: 0).coerceAtLeast(0)
                val world = r.text("name")?.let { JSONObject().put("name", it.take(64)).put("players", count("players")).put("max", count("max")).put("version", r.text("version")?.take(32)) }
                lan.host(port, world)
                ok()
            }
            post && r.url == "/lan/join" -> r.text("host")?.takeIf(ID::matches)?.let { ok(JSONObject().put("port", lan.join(it))) } ?: BAD

            post && r.url == "/status" -> {
                val server = r.text("server")
                if (server == null && !r.body.isNull("server") || server != null && !SERVER.matches(server)) return BAD
                playing.detail(server, r.text("detail"))
                ok()
            }
            post && r.url == "/notify" -> {
                val title = r.text("title")?.trim().orEmpty()
                val text = r.text("body")
                if (title.isEmpty() || title.length > 100 || text == null || text.length > 200) return BAD
                phone.notify(title, text.trim())
                ok()
            }
            // no other app takes a picture off Android's clipboard as they do on a PC: the mod says it did not work
            post && r.url == "/clipboard/image" -> BAD
            // there is no Discord to show it to: the mod stops telling
            post && r.url == "/window" -> no(404, "not_found")
            // nothing here can say what other apps play: the module stays hidden
            get && r.url.startsWith("/spotify/now") -> ok(JSONObject().put("available", false))

            post && r.url == "/chat/image" -> attempt(502) { sendPicture(r) }
            get -> picture(r.url, ::matching) ?: wiki(r.url, ::matching) ?: server(r)
            else -> server(r)
        }
    }

    private fun attempt(status: Int, job: () -> Answer) = try { job() } catch (e: Exception) { failed(status, e) }

    private fun sendPicture(r: Request): Answer {
        val path = r.text("path") ?: return BAD
        val channel = r.text("channel")
        val community = r.text("community")
        val to = community ?: r.text("group") ?: r.text("friend")
        if (to == null || !ID.matches(to) || community != null && (channel == null || !ID.matches(channel))) return BAD
        val (jpeg, w, h) = phone.screenshot(path)
        return ok(JSONObject().put("message", if (community != null) social.sendCommunityPicture(community, channel!!, jpeg) else social.view(social.sendPicture(to, r.text("group") != null, jpeg, w, h))))
    }

    private fun picture(url: String, matching: (Regex) -> List<String>?): Answer? {
        matching(CHAT_PICTURE)?.let { (_, id) -> return attempt(404) { png(phone.png(social.picture(id), SIDE)) } }
        matching(COMMUNITY_PICTURE)?.let { (_, community, id) -> return attempt(404) { png(phone.png(social.communityPicture(community, id), SIDE)) } }
        matching(LOGO)?.let { (_, kind, id, version) -> return attempt(404) { png(social.logo(if (kind == "clan") "clans" else "communities", id, version)) } }
        if (url.startsWith("/gif/still?")) return attempt(404) { Answer(200, "application/octet-stream", social.gif(query(url)["u"].orEmpty())) }
        return null
    }

    private fun wiki(url: String, matching: (Regex) -> List<String>?): Answer? {
        matching(WIKI_PICTURE)?.let { (_, id) -> return attempt(502) { png(phone.png(GameWiki.picture(id), 400)) } }
        if (url == "/skyup-wiki/index") return attempt(502) { ok(GameWiki.contents(phone.cache)) }
        matching(SKYUP_PAGE)?.let { (_, page) -> return attempt(502) { ok(GameWiki.article(phone.cache, Wiki.SKYUP, page)) } }
        val q = query(url)
        val minecraft = if (q["lang"] == "pl") Wiki.POLISH else Wiki.ENGLISH
        return when (url.substringBefore('?')) {
            "/skyup-wiki/search" -> attempt(502) { ok(GameWiki.search(phone.cache, Wiki.SKYUP, q["q"].orEmpty())) }
            "/mc-wiki/search" -> attempt(502) { ok(GameWiki.search(phone.cache, minecraft, q["q"].orEmpty())) }
            "/mc-wiki/article" -> attempt(502) { ok(GameWiki.article(phone.cache, minecraft, q["title"].orEmpty())) }
            "/mc-wiki/lookup" -> attempt(502) { GameWiki.lookup(phone.cache, minecraft, q["id"].orEmpty(), q["name"].orEmpty())?.let(::ok) ?: no(404, "not_found") }
            else -> null
        }
    }

    /** The rest goes to our server with the account's session, when the game may ask for it. */
    private fun server(r: Request): Answer {
        if (ALLOWED.none { (method, url) -> method == r.method && url.matches(r.url) }) return no(403, "forbidden")
        return attempt(502) {
            val body = if (r.method == "POST") r.body else null
            val names = body?.keys()?.asSequence()?.toSet().orEmpty()
            val fine = when {
                body == null -> true
                // only what is worn: not, say, whether friends see the server
                r.url == "/v1/me" -> names.all { it in ME }
                // names only the player
                r.url == "/v1/friends/requests" -> names == setOf("handle") && HANDLE.matches(r.text("handle").orEmpty())
                // on or off: picking friends stays in the launcher
                r.url == "/v1/me/position-sharing" -> names == setOf("mode") && r.text("mode") in setOf("off", "all", "some")
                else -> true
            }
            if (fine) ok(social.chatCall(r.method, r.url, body, phone.mod)) else no(403, "forbidden")
        }
    }

    private fun query(url: String): Map<String, String> = url.substringAfter('?', "").split('&').associate {
        it.substringBefore('=') to try { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") } catch (e: IllegalArgumentException) { "" }
    }

    private val BAD get() = no(400, "bad_request")

    companion object {
        private const val JSON = "application/json; charset=utf-8"
        private const val KEEP = 200
        /** In seconds; the mod gives up at 35. */
        private const val POLL = 25L
        private const val MOST = 16_384
        /** Of a picture from the chat: the game stretches it over its window. */
        private const val SIDE = 2560
        private val ID = Regex("[\\w-]{1,64}")
        private val SERVER = Regex("[\\w.-]{1,253}(:\\d{1,5})?")
        private val HANDLE = Regex("@?[\\w.]{1,40}")
        private val ME = setOf("cape", "loadout", "character", "own")
        private val CHAT_PICTURE = Regex("/chat/image/([\\w-]{22})")
        private val COMMUNITY_PICTURE = Regex("/community/image/([\\w-]{1,32})/([\\w-]{22})")
        private val LOGO = Regex("/(clan|community)/logo/([\\w-]{1,32})\\?v=(\\d{1,16})")
        private val WIKI_PICTURE = Regex("/(?:skyup|mc)-wiki/image/([0-9a-f]{20})")
        private val SKYUP_PAGE = Regex("/skyup-wiki/article/([a-z0-9][a-z0-9-]{0,79})")

        /** News the game cares about; signing in and keys stay in the launcher. */
        private val FORWARDED = listOf(
            "message", "presence", "friends", "typing", "read", "state", "join", "emote", "achievement", "party", "cosmetics", "lan-own", "lan-ask",
            "lan-failed", "spray", "groups", "group-message", "clan", "message-edit", "message-delete", "group-message-edit", "group-message-delete",
            "wallet", "achievements-summary", "challenge", "challenges-bonus", "communities", "community-message", "community-message-edit",
            "community-message-delete", "community", "community-reaction", "community-pin", "community-poll", "friend-position", "stream",
        )

        /** What the game may ask our server for: the same list as on a PC. */
        private val ALLOWED = listOf(
            "GET" to """/v1/friends""",
            "GET" to """/v1/messages/[\w-]{1,64}(\?(before=\d+&?|limit=\d+&?)*)?""",
            "POST" to """/v1/messages/[\w-]{1,64}""",
            "POST" to """/v1/messages/[\w-]{1,64}/read""",
            "POST" to """/v1/invites/[\w-]{1,64}""",
            // muting a friend from the game's friends list (on the account, so the launcher follows)
            "POST" to """/v1/friends/[\w-]{1,64}/mute""",
            // waypoints shared with friends, and parties (several friends invited at once)
            "POST" to """/v1/waypoints""",
            "GET" to """/v1/parties""",
            "POST" to """/v1/parties""",
            "POST" to """/v1/parties/[\w-]{1,32}/(accept|decline|leave)""",
            "DELETE" to """/v1/parties/[\w-]{1,32}""",
            "POST" to """/v1/mc/emote""",
            // friends on the minimap: the game's position while the player shares it, and the switch for it (only the mode: picking friends stays in the launcher)
            "POST" to """/v1/mc/position""",
            "GET" to """/v1/me/position-sharing""",
            "POST" to """/v1/me/position-sharing""",
            // who may join the player's world open to LAN, and the answer to a friend who asked
            "GET" to """/v1/me/lan-rules""",
            "POST" to """/v1/me/lan-rules""",
            "POST" to """/v1/me/lan-answer""",
            // a spray on a block, for players there with SlashClient
            "POST" to """/v1/mc/spray""",
            // the SkyUp fish atlas, for the admin panel only (in parts under the size limit)
            "POST" to """/v1/mc/fish-atlas""",
            // the cosmetics menu in the game: what there is, what is worn, and changing it
            "GET" to """/v1/cosmetics""",
            "GET" to """/v1/me""",
            "POST" to """/v1/me""",
            // the player's achievements (the cosmetics menu says how to earn the locked rewards)
            "GET" to """/v1/achievements""",
            // sparks from achievements: the balance, and buying a cosmetic with them in the game's menu
            "GET" to """/v1/wallet""",
            "POST" to """/v1/shop/\w{1,64}/buy""",
            // group chats (clan chats too): reading, writing, a new group, adding friends, leaving
            "GET" to """/v1/groups""",
            "POST" to """/v1/groups""",
            "GET" to """/v1/groups/[\w-]{1,32}/messages(\?(before=\d+&?|limit=\d+&?)*)?""",
            "POST" to """/v1/groups/[\w-]{1,32}/(messages|read|members|leave)""",
            // editing one's message for a while, and deleting it (in a group also others', for its moderators) (server 0.9.23+)
            "POST" to """/v1/messages/[\w-]{1,64}/\d{1,15}/edit""",
            "DELETE" to """/v1/messages/[\w-]{1,64}/\d{1,15}""",
            "POST" to """/v1/groups/[\w-]{1,32}/messages/\d{1,15}/edit""",
            "DELETE" to """/v1/groups/[\w-]{1,32}/messages/\d{1,15}""",
            // the clan: who is in it and online (managing it stays in the launcher)
            "GET" to """/v1/clans/mine""",
            // communities: the list, their chat (read, write, edit and delete one's own or as a moderator, report), members to look at (managing stays in the launcher)
            "GET" to """/v1/communities/mine""",
            "GET" to """/v1/communities/[\w-]{1,32}/channels/[\w-]{1,32}/messages(\?(before=\d+&?|limit=\d+&?)*)?""",
            "POST" to """/v1/communities/[\w-]{1,32}/channels/[\w-]{1,32}/(messages|read)""",
            "POST" to """/v1/communities/[\w-]{1,32}/channels/[\w-]{1,32}/messages/\d{1,15}/(edit|report|reactions)""",
            "DELETE" to """/v1/communities/[\w-]{1,32}/channels/[\w-]{1,32}/messages/\d{1,15}""",
            "GET" to """/v1/communities/[\w-]{1,32}/members(\?(offset=\d+&?|limit=\d+&?)*)?""",
            "POST" to """/v1/communities/[\w-]{1,32}/notify""",
            // a vote in a community's poll (server 0.9.30+)
            "POST" to """/v1/communities/[\w-]{1,32}/channels/[\w-]{1,32}/messages/\d{1,15}/vote""",
            // friend suggestions (players met recently on the same server): the list, "×", and a friend request to one of them
            "GET" to """/v1/friends/suggestions(\?limit=\d{1,2})?""",
            "POST" to """/v1/friends/suggestions/[\w-]{1,64}/dismiss""",
            "POST" to """/v1/friends/requests""",
            // friend requests to the player, taken or turned down in the game's friends window
            "POST" to """/v1/friends/requests/[\w-]{1,64}/accept""",
            "DELETE" to """/v1/friends/requests/[\w-]{1,64}""",
            // the Minecraft uuids of players in sight on this server, now and then (the server keeps only SlashClient players)
            "POST" to """/v1/mc/nearby""",
        ).map { (method, url) -> method to Regex(url) }
    }
}

/** What friends see the player doing: the place from the game's log, and the words the mod read off the server's tab list. */
class Playing(private val version: String) {
    private var kind = "menu"
    private var server: String? = null
    private var since = System.currentTimeMillis()
    private var said: Pair<String, String>? = null

    @Synchronized
    fun line(line: String) {
        // words of another player are not a place
        if ("[CHAT]" in line) return
        val join = JOIN.find(line)
        when {
            join != null -> go("server", join.groupValues[1] + if (join.groupValues[2] == "25565") "" else ":${join.groupValues[2]}")
            "Starting integrated minecraft server" in line -> go("singleplayer", null)
            LEFT.containsMatchIn(line) -> go("menu", null)
        }
    }

    private fun go(kind: String, server: String?) {
        if (kind == this.kind && server == this.server) return
        this.kind = kind
        this.server = server
        since = System.currentTimeMillis()
    }

    @Synchronized
    fun detail(server: String?, text: String?) {
        val clean = text.orEmpty().replace(Regex("§."), "").replace(Regex("[\\p{Cc}\\p{Cf}\\p{Co}\\p{Cn}]"), "").replace(Regex("\\s+"), " ").trim()
        said = if (server == null || clean.isEmpty()) null else server to clean.substring(0, clean.offsetByCodePoints(0, minOf(48, clean.codePointCount(0, clean.length)))).trim()
    }

    /** `detail` only with the player's leave to show the server, and not from the server they just left. */
    @Synchronized
    fun now(showServer: Boolean): JSONObject = JSONObject().put("kind", kind).put("version", version).put("server", server).put("since", since)
        .put("detail", said?.takeIf { showServer && server != null && same(it.first) == same(server!!) }?.second)

    private fun same(address: String) = address.lowercase().removeSuffix(":25565").trimEnd('.')

    private companion object {
        val JOIN = Regex("\\]: Connecting to ([^,\\s]+), (\\d+)")
        val LEFT = Regex("Stopping server|Disconnected from server|Lost connection", RegexOption.IGNORE_CASE)
    }
}
