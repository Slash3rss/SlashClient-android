package pl.slashclient.launcher

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.time.Duration
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

private const val KEY = "0123456789abcdefghijklmnopqrstuv"

/** The bridge on a port of this machine, as BridgeService opens it on a phone. */
private class OpenedBridge(val social: Social) : Phone {
    override val cache = File("build/bridge-test")
    override val mod = "1.0.0"
    val notes = CopyOnWriteArrayList<String>()
    val playing = Playing("26.3")
    val bridge = Bridge(social, KEY, this, playing).apply { start() }
    private val door = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port = door.localPort

    init { thread(isDaemon = true) { while (true) door.accept().let { c -> thread(isDaemon = true) { c.use { bridge.serve(it.getInputStream(), it.getOutputStream()) } } } } }

    override fun accounts() = JSONArray().put(JSONObject().put("id", "a").put("name", "Ala").put("type", "msa").put("current", true))
    override fun use(id: String) = if (id == "a") JSONObject().put("name", "Ala") else throw Problem("Nie potwierdzono zmiany konta.")
    override fun session(force: Boolean, uuid: String?) = if (uuid == "other") null else JSONObject().put("type", "msa").put("force", force)
    override fun notify(title: String, text: String) { notes += "$title|$text" }
    override fun screenshot(path: String) = if (path.endsWith("/screenshots/a.png")) Triple(PICTURE, 40, 30) else throw SocialError("not_a_screenshot", 0)
    override fun png(picture: ByteArray, side: Int) = picture

    companion object { val PICTURE = ByteArray(5000) { it.toByte() } }
}

/**
 * The mod's side, as in its Social.java and WikiSource.java: Java's own HTTP client, with HTTP/1.1 for friends and the
 * default (which offers HTTP/2) for the wiki screens. By reflection, because Android's Java does not have it to compile with.
 */
private class ModSide(port: Int, private val key: String = KEY, http1: Boolean = true) {
    private val url = "http://127.0.0.1:$port"
    private val client: Any
    private fun type(name: String) = Class.forName("java.net.http.$name")
    var seq = 0L

    init {
        val b = type("HttpClient").getMethod("newBuilder").invoke(null)
        val version = type("HttpClient\$Version")
        if (http1) type("HttpClient\$Builder").getMethod("version", version).invoke(b, version.enumConstants!!.first { it.toString() == "HTTP_1_1" })
        client = type("HttpClient\$Builder").getMethod("build").invoke(b)
    }

    fun raw(method: String, path: String, body: String? = null, account: String? = null): Pair<Int, ByteArray> {
        val builder = type("HttpRequest\$Builder")
        val b = type("HttpRequest").getMethod("newBuilder", URI::class.java).invoke(null, URI.create(url + path))
        builder.getMethod("timeout", Duration::class.java).invoke(b, Duration.ofSeconds(35))
        fun header(name: String, value: String) = builder.getMethod("header", String::class.java, String::class.java).invoke(b, name, value)
        header("Authorization", "Bearer $key")
        header("Content-Type", "application/json")
        header("X-SlashClient-Game", "game")
        if (account != null) header("X-SlashClient-Account", account)
        val publishers = type("HttpRequest\$BodyPublishers")
        val sent = if (body == null) publishers.getMethod("noBody").invoke(null) else publishers.getMethod("ofString", String::class.java).invoke(null, body)
        builder.getMethod("method", String::class.java, type("HttpRequest\$BodyPublisher")).invoke(b, method, sent)
        val request = builder.getMethod("build").invoke(b)
        val bytes = type("HttpResponse\$BodyHandlers").getMethod("ofByteArray").invoke(null)
        val res = type("HttpClient").getMethod("send", type("HttpRequest"), type("HttpResponse\$BodyHandler")).invoke(client, request, bytes)
        val response = type("HttpResponse")
        return response.getMethod("statusCode").invoke(res) as Int to response.getMethod("body").invoke(res) as ByteArray
    }

    fun get(path: String) = ok("GET", path)
    fun post(path: String, vararg body: Pair<String, Any?>) = ok("POST", path, JSONObject().apply { body.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } })
    fun ok(method: String, path: String, body: JSONObject? = null): JSONObject = raw(method, path, body?.toString()).let { (status, data) ->
        assertEquals("$method $path: ${String(data)}", 200, status)
        JSONObject(String(data))
    }
    fun error(method: String, path: String, body: String? = null): String = raw(method, path, body).let { (status, data) -> "$status ${JSONObject(String(data)).getString("error")}" }

    /** Skips what was before, as the mod does when it starts. */
    fun skip() { seq = get("/events?after=${Long.MAX_VALUE}").getLong("seq") }

    /** Waits for one piece of news the way the mod does, reading what comes in between. */
    fun wait(type: String, yes: (JSONObject) -> Boolean = { true }): JSONObject {
        val end = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < end) {
            val res = get("/events?after=$seq")
            for (e in res.getJSONArray("events").rows()) {
                seq = e.getLong("seq")
                if (e.getString("type") == type && yes(e)) return e
            }
        }
        throw AssertionError("no $type")
    }
}

class BridgeTest {
    private val open = OpenedBridge(Social("http://127.0.0.1:1", "Test", "0.0.0", { null }) {})
    private val mod = ModSide(open.port)

    @Test
    fun onlyTheKeyAndTheListOpenIt() {
        assertEquals("401 unauthorized", ModSide(open.port, "wrong").error("GET", "/state"))
        // without an account the game starts and simply shows nobody
        val state = mod.get("/state")
        assertFalse(state.getBoolean("signedIn") || state.has("user"))
        assertTrue("message" in state.getJSONArray("events").words() && "login" !in state.getJSONArray("events").words())
        assertEquals("502 unauthorized", mod.error("GET", "/v1/friends"))

        for ((method, url) in listOf("POST" to "/v1/auth/logout", "DELETE" to "/v1/friends/x", "GET" to "/v1/achievements/someone", "GET" to "/v1/keys/x", "GET" to "/v1/friends?x=1", "POST" to "/v1/shop/a/b/buy"))
            assertEquals(url, "403 forbidden", mod.error(method, url))
        assertEquals("403 forbidden", mod.error("POST", "/v1/me", """{"showServer":false}"""))
        assertEquals("403 forbidden", mod.error("POST", "/v1/friends/requests", """{"handle":"ala","note":"x"}"""))
        assertEquals("403 forbidden", mod.error("POST", "/v1/me/position-sharing", """{"mode":"some","friends":[]}"""))
        assertEquals("400 bad_request", mod.error("POST", "/lan/join", "not json"))
        assertEquals("500 too_large", mod.error("POST", "/lan/join", "x".repeat(20_000)))
    }

    @Test
    fun answersForThePhoneAndRefusesWhatOnlyAPcHas() {
        assertEquals("a", mod.get("/accounts").getJSONArray("accounts").getJSONObject(0).getString("id"))
        assertEquals("Ala", mod.post("/accounts/use", "id" to "a").getString("name"))
        assertEquals("502 Nie potwierdzono zmiany konta.", mod.error("POST", "/accounts/use", """{"id":"b"}"""))
        assertTrue(mod.get("/session?force=1").getBoolean("force"))
        assertEquals(404, mod.raw("GET", "/session", account = "other").first)
        mod.post("/notify", "title" to " Gotowe ", "body" to "Kopacz")
        assertEquals(listOf("Gotowe|Kopacz"), open.notes)
        assertEquals("400 bad_request", mod.error("POST", "/notify", """{"title":"","body":"x"}"""))
        assertEquals("502 not_a_screenshot", mod.error("POST", "/chat/image", """{"friend":"x","path":"/data/account"}"""))

        assertFalse(mod.get("/spotify/now?only=spotify").getBoolean("available"))
        assertEquals("400 bad_request", mod.error("POST", "/clipboard/image", """{"path":"/x/screenshots/a.png"}"""))
        assertEquals("404 not_found", mod.error("POST", "/window", """{"focused":true}"""))
        // only addresses of GIPHY and Tenor
        assertEquals("404 bad_url", mod.error("GET", "/gif/still?u=" + URLEncoder.encode("https://media.giphy.com.example.org/a.gif", "UTF-8")))
        assertEquals("502 not_found", ModSide(open.port, http1 = false).error("GET", "/mc-wiki/image/0123456789abcdef0123"))
    }

    @Test
    fun newsWaitsForTheGame() {
        fun event(type: String, name: String = "x", value: Any = 1) = JSONObject().put("type", type).put(name, value)
        open.bridge.push(event("message"))
        mod.skip()
        thread { Thread.sleep(200); open.bridge.push(event("login")); open.bridge.push(event("join", "server", "skyup.pl")) }
        assertEquals("skyup.pl", mod.wait("join").getString("server"))
        for (i in 1..300) open.bridge.push(event("friend-position", "from", "ala").put("x", i))
        open.bridge.push(event("friend-position", "from", "ola"))
        val left = mod.get("/events?after=${mod.seq}").getJSONArray("events").rows()
        assertEquals(listOf("ala", "ola"), left.map { it.getString("from") })
        assertEquals(300, left[0].getInt("x"))
        for (i in 1..300) open.bridge.push(event("wallet"))
        assertEquals(200, mod.get("/events?after=0").getJSONArray("events").length())
    }

    @Test
    fun placeOfThePlayer() {
        val p = Playing("26.3")
        fun kind() = p.now(true).let { it.getString("kind") + " " + it.optString("server") + " " + it.optString("detail") }
        p.line("[12:00:00] [Render thread/INFO]: Connecting to Play.skyup.pl, 25565")
        p.detail("play.skyup.pl:25565", "§aSektor\u200b  S3")
        assertEquals("server Play.skyup.pl Sektor S3", kind())
        assertFalse(p.now(false).has("detail"))
        p.line("[12:00:01] [Render thread/INFO]: [CHAT] x]: Connecting to evil.pl, 1")
        p.line("[12:00:01] [Render thread/INFO]: Connecting to other.pl, 25570")
        assertEquals("server other.pl:25570 ", kind())
        p.line("[12:00:02] [Render thread/INFO]: Stopping server")
        assertEquals("menu  ", kind())
    }

    @Test
    fun wikiAsTheGameDrawsIt() {
        val site = Article.Site("https://minecraft.wiki", { u -> if (u.path.startsWith("/w/")) u.path.drop(3) else null }, { true })
        val html = "<h2 id=\"a\">Uses</h2><p>One <b>two</b><br>three <a href=\"/w/Coal#x\">coal</a></p><ul><li>item</li></ul>" +
            "<table><tr><th>A</th><th>B</th></tr><tr><td><img src=\"/images/c.png\" width=\"16\" height=\"16\"></td><td>2</td></tr></table><h2>Empty</h2>"
        val blocks = GameWiki.blocks(Article.read(html, site))
        assertEquals(listOf("h", "p", "li", "table"), blocks.map { it.getString("k") })
        assertEquals(1, blocks[0].getInt("level"))
        val spans = blocks[1].getJSONArray("spans").rows()
        assertEquals(1, spans.first { it.optString("t") == "two" }.getInt("b"))
        assertTrue(spans.any { it.has("br") })
        assertEquals("Coal x", spans.first { it.optString("t") == "coal" }.let { it.getString("wiki") + " " + it.getString("anchor") })
        val rows = blocks[3].getJSONArray("rows")
        assertEquals(2, rows.length())
        assertEquals(1, rows.getJSONArray(0).getJSONObject(0).getInt("head"))
        assertTrue(rows.getJSONArray(1).getJSONObject(0).getJSONArray("spans").getJSONObject(0).getJSONObject("img").getString("id").matches(Regex("[0-9a-f]{20}")))
        assertEquals("Oak Planks", GameWiki.titleOf("minecraft:oak_planks"))
    }
}

/** Two games with the mod on a server on this machine; run by `node tools/znajomi.mjs`, skipped otherwise. */
class BridgeLiveTest {
    private val server = System.getenv("SLASH_SERVER").orEmpty()

    private inner class Player(name: String) {
        val social = Social(server, "Telefon $name", "0.0.0", { null }) {}.apply { signInTest(name) }
        val open = OpenedBridge(social)
        val mod = ModSide(open.port)
        val id get() = social.me()!!
        fun friend(name: String) = social.state.value.friends.firstOrNull { it.name == name }
        init { until("$name connects") { social.state.value.let { it.connected && it.keys?.supported == true } } }
    }

    private fun until(what: String, yes: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!yes()) {
            if (System.currentTimeMillis() > end) throw AssertionError("not in time: $what")
            Thread.sleep(50)
        }
    }

    @Test
    fun theGameTalksToFriends() {
        assumeTrue(server.isNotEmpty())
        val ala = Player("GraAla")
        val ola = Player("GraOla")
        val (a, o) = ala.mod to ola.mod
        a.skip(); o.skip()

        // friends, from the game on both sides
        assertEquals("GraAla", a.get("/state").getJSONObject("user").getString("name"))
        a.post("/v1/friends/requests", "handle" to "GraOla")
        o.wait("friends")
        assertEquals(ala.id, o.get("/v1/friends").getJSONArray("incoming").getJSONObject(0).getString("id"))
        o.post("/v1/friends/requests/${ala.id}/accept")
        a.wait("friends")
        until("friends in the launcher too") { ala.friend("GraOla") != null && ola.friend("GraAla") != null }

        // in the game: a place and not "on the phone"; back in the launcher afterwards
        val play = ala.open.playing
        ala.social.playing(play.now(false))
        until("the game") { ola.friend("GraAla")!!.playing }
        play.line("[12:00:00] [Render thread/INFO]: Connecting to skyup.pl, 25565")
        ala.social.playing(play.now(true))
        o.wait("presence") { it.getJSONObject("presence").optJSONObject("activity")?.optString("server") == "skyup.pl" }
        assertFalse(ola.friend("GraAla")!!.presence.optBoolean("mobile"))
        until("connected again") { ala.social.state.value.connected }

        // chat: sealed on the way, open in both games and both launchers
        val sent = a.post("/v1/messages/${ola.id}", "text" to "Zażółć 🎮").getJSONObject("message")
        assertEquals("Zażółć 🎮", sent.getString("text"))
        assertEquals("Zażółć 🎮", o.wait("message").getJSONObject("message").getString("text"))
        assertTrue(ChatCrypto.isEncrypted(ola.social.call("GET", "/v1/messages/${ala.id}?limit=5").getJSONArray("messages").getJSONObject(0).getString("text")))
        until("unread") { ola.friend("GraAla")!!.unread == 1 }
        val page = o.get("/v1/messages/${ala.id}?limit=5")
        assertEquals("Zażółć 🎮", page.getJSONArray("messages").getJSONObject(0).getString("text"))
        assertTrue(page.has("editWindowMs"))
        o.post("/v1/messages/${ala.id}/read")
        until("read") { ola.friend("GraAla")!!.unread == 0 }
        a.wait("read")
        a.post("/v1/messages/${ola.id}/${sent.getLong("id")}/edit", "text" to "poprawione")
        assertEquals("poprawione", o.wait("message-edit").getJSONObject("message").getString("text"))
        a.ok("DELETE", "/v1/messages/${ola.id}/${sent.getLong("id")}")
        o.wait("message-delete")

        // a screenshot
        val shot = a.post("/chat/image", "friend" to ola.id, "path" to "/p/screenshots/a.png").getJSONObject("message").getJSONObject("image")
        assertEquals(40, shot.getInt("w"))
        assertFalse(shot.has("key"))
        o.wait("message") { it.getJSONObject("message").has("image") }
        assertArrayEquals(OpenedBridge.PICTURE, o.raw("GET", "/chat/image/${shot.getString("id")}").second)

        // a group
        val group = a.post("/v1/groups", "name" to "Ekipa", "members" to JSONArray().put(ola.id)).getJSONObject("group").getString("id")
        o.wait("groups")
        a.post("/v1/groups/$group/messages", "text" to "w grupie")
        assertEquals("w grupie", o.wait("group-message").getJSONObject("message").getString("text"))
        assertEquals("w grupie", o.get("/v1/groups/$group/messages?limit=5").getJSONArray("messages").rows().last().getString("text"))

        // an invitation to a server, and the launcher sending the game there
        a.post("/v1/invites/${ola.id}", "server" to "skyup.pl", "version" to "26.3")
        assertEquals("skyup.pl", o.wait("message") { it.getJSONObject("message").has("invite") }.getJSONObject("message").getJSONObject("invite").getString("server"))

        // looks: what there is and what is worn, and an emote for a player on the same server
        for (path in listOf("/v1/cosmetics", "/v1/wallet", "/v1/achievements", "/v1/parties", "/v1/clans/mine", "/v1/communities/mine", "/v1/me/lan-rules", "/v1/me/position-sharing", "/v1/friends/suggestions?limit=5")) a.get(path)
        val items = a.get("/v1/cosmetics").getJSONArray("items").rows()
        assertEquals("the game gets everything the launcher shows", ala.social.call("GET", "/v1/cosmetics").getJSONArray("items").length(), items.size)
        val cape = items.filter { it.getString("slot") == "cape" }.map { it.getString("id") }.first { a.raw("POST", "/v1/me", JSONObject().put("cape", it).toString()).first == 200 }
        assertEquals(cape, a.get("/v1/me").getString("cape"))
        fun link(p: Player, name: String) = UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray()).toString().also {
            p.social.call("POST", "/v1/mc/link", JSONObject().put("uuid", it).put("name", name).put("offline", true))
        }
        ola.social.playing(play.now(true))
        until("the game of the other") { ala.friend("GraOla")!!.playing && ola.social.state.value.connected }
        val uuid = link(ala, "GraAla")
        link(ola, "GraOla")
        // the mod's own look at who is around, straight from the server
        ala.social.call("POST", "/v1/mc/heartbeat", JSONObject().put("uuid", uuid), auth = false)
        val around = ola.social.call("POST", "/v1/mc/lookup", JSONObject().put("uuids", JSONArray().put(uuid)).put("server", "skyup.pl"), auth = false, who = "mod/1.0.0")
        assertEquals(cape, around.getJSONObject("cosmetics").getJSONObject(uuid).getString("cape"))
        // emotes need a Minecraft account proven at Mojang, which a test server cannot have: the server's own no comes back
        assertEquals("502 not_linked", a.error("POST", "/v1/mc/emote", JSONObject().put("uuid", uuid).put("emote", "wave").toString()))

        // a world open to LAN, through the relay
        val world = ServerSocket(0)
        thread(isDaemon = true) { while (true) world.accept().let { c -> thread(isDaemon = true) { c.use { it.getInputStream().copyTo(it.getOutputStream()) } } } }
        a.post("/lan/host", "port" to world.localPort, "name" to "Swiat", "players" to 1, "max" to 8, "version" to "26.3")
        o.wait("presence") { it.getJSONObject("presence").toString().contains("Swiat") }
        val door = o.post("/lan/join", "host" to ala.id).getInt("port")
        Socket("127.0.0.1", door).use { game ->
            game.soTimeout = 20_000
            val data = ByteArray(300_000) { (it * 7).toByte() }
            thread { game.getOutputStream().write(data) }
            val back = ByteArray(data.size)
            java.io.DataInputStream(game.getInputStream()).readFully(back)
            assertArrayEquals(data, back)
        }
        a.post("/lan/host", "port" to null)
        until("the world is closed") { !ola.friend("GraAla")!!.presence.toString().contains("Swiat") }
        Socket("127.0.0.1", door).use { it.getOutputStream().write(1); assertEquals(-1, it.getInputStream().read()) }
        assertEquals("not_open", o.wait("lan-failed").getString("reason"))

        // the game ended
        ala.social.playing(null)
        until("no longer playing") { ola.friend("GraAla")?.let { !it.offline && !it.playing } == true }
        assertNotNull(ala.social.token())
        ala.social.signOut()
        a.wait("state") { !a.get("/state").getBoolean("signedIn") }
        assertNull(ala.social.token())
    }
}
