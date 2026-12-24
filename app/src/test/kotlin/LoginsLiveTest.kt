package pl.slashclient.launcher

import java.awt.image.BufferedImage
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.imageio.ImageIO
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Signing in through the browser and links in chats, on a server on this machine whose GitHub, Google and Microsoft are made up; run by `node tools/logowanie.mjs`, skipped otherwise. */
class LoginsLiveTest {
    private val server = System.getenv("SLASH_LOGINS").orEmpty()
    @get:Rule val folder = TemporaryFolder()

    @Before fun needsServer() = assumeTrue(server.isNotEmpty())

    private fun phone(name: String? = null) = Social(server, "Telefon", "0.0.0", { null }) {}.apply { if (name != null) signInTest(name) }
    private fun until(what: String, yes: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!yes()) {
            if (System.currentTimeMillis() > end) throw AssertionError("not in time: $what")
            Thread.sleep(20)
        }
    }

    private fun page(path: String) = (URL(server + path).openConnection() as HttpURLConnection).let { c -> c.responseCode to String((if (c.responseCode < 400) c.inputStream else c.errorStream).readBytes()) }

    /** What the player does in the browser as `who`: signs in there, compares the code and answers "Was it you?". */
    private fun browser(l: Login, who: String, yes: Boolean = true) {
        val state = Regex("[?&]state=([\\w-]+)").find(l.url)!!.groupValues[1]
        val (status, html) = page("/v1/auth/${l.provider}/callback?state=$state&code=$who")
        assertEquals(200, status)
        assertTrue("the same code on the page", l.confirm.length == 4 && l.confirm in html)
        page(Regex("/v1/auth/${if (yes) "confirm" else "cancel"}\\?[^\"]+").find(html)!!.value.replace("&amp;", "&"))
    }

    private fun Logins.begin(provider: String, link: Boolean): Login {
        start(provider, link)
        until("the address") { state.value?.url?.isNotEmpty() == true || state.value?.said != null }
        return state.value!!
    }
    private fun Logins.end(what: (Login) -> Boolean): Login { until("the end, now ${state.value}") { state.value?.let(what) == true }; return state.value!! }

    @Test
    fun linkingAndTakingOff() {
        val ala = phone("LogAla")
        assertEquals(listOf("discord", "google", "github", "microsoft").sorted(), Logins.offered(ala.health()).sorted())
        val logins = Logins(ala, 50)
        browser(logins.begin("github", true), "ala1")
        assertTrue(logins.end { it.said != null }.done)
        assertTrue("github" in ala.state.value.me!!.providers)
        logins.close()
        assertNull(logins.state.value)
        logins.unlink("github")
        assertFalse("github" in ala.state.value.me!!.providers)

        // "No" on the page, and an attempt given up here
        browser(logins.begin("github", true), "ala1", false)
        assertFalse(logins.end { it.said != null }.done)
        val left = logins.begin("github", true)
        logins.close()
        browser(left, "ala2")
        Thread.sleep(300)
        assertNull("cancelled: nothing comes up", logins.state.value)
    }

    @Test
    fun aNewAccountPicksItsNickAndItsLoginMoves() {
        val iza = phone()
        val logins = Logins(iza, 50)
        browser(logins.begin("google", false), "iza")
        val l = logins.end { it.signup != null }
        assertEquals("iza", l.nick)
        assertThrows(SocialError::class.java) { logins.signUp(l, "zła nazwa") }.let { assertEquals("bad_handle", it.code) }
        assertTrue("another try", logins.state.value?.signup != null && !iza.state.value.signedIn)
        logins.signUp(l, "@IzaLog")
        assertEquals("IzaLog", iza.state.value.me!!.handle)
        assertTrue(iza.state.value.signedIn && logins.state.value!!.done)
        assertThrows(SocialError::class.java) { logins.unlink("google") }.let { assertEquals("last_provider", it.code) }

        // an account that is there already: in at once
        val again = phone()
        val second = Logins(again, 50)
        browser(second.begin("google", false), "iza")
        assertTrue(second.end { it.said != null }.done)
        assertEquals(iza.me(), again.me())

        // that login on another account: moved, and the one left without any goes
        val ola = phone("LogOla")
        val third = Logins(ola, 50)
        browser(third.begin("google", true), "iza")
        val m = third.end { it.move != null }.move!!
        assertEquals("IzaLog" to true, m.handle to m.removes)
        third.move(m)
        assertTrue("google" in ola.state.value.me!!.providers)
        assertEquals("not_found", assertThrows(SocialError::class.java) { ola.invite("IzaLog") }.code)
    }

    @Test
    fun microsoftAsksForACode() {
        val jan = phone("LogJan")
        val logins = Logins(jan, 50)
        val l = logins.begin("microsoft", true)
        assertEquals("https://www.microsoft.com/link", l.url)
        assertTrue(l.code.startsWith("CODE") && l.confirm.isEmpty())
        assertTrue(logins.end { it.said != null }.done)
        assertTrue("microsoft" in jan.state.value.me!!.providers)
    }

    @Test
    fun communitiesWaypointsAndPictures() {
        val ewa = phone("LogEwa")
        val tom = phone("LogTom")
        val c = ewa.communities.act("POST", "", JSONObject().put("name", "Linkowo").put("tag", "").put("description", "").put("visibility", "private").put("joinMode", "open")).getJSONObject("community").getString("id")
        val url = ewa.communities.act("POST", "/$c/links", JSONObject().put("minutes", 30).put("uses", 5)).getJSONObject("link").getString("url")
        val code = communityCode("Wpadaj $url!", server)!!
        assertEquals("Linkowo open", tom.communities.link(code).let { "${it.name} ${it.state}" })
        tom.communities.act("POST", "/links/$code/join")
        val room = tom.communities.community(c)!!.let { Room(c, it.channels.first { ch -> ch.canPost }.id) }
        ewa.communities.open(c, room.channel)
        ewa.communities.send(room, JSONObject().put("text", "hej"))
        val p = ewa.communities.room.value!!.posts.last()
        ewa.communities.change(p, "POST", "/reactions", JSONObject().put("emoji", "🔥").put("on", true))
        assertEquals("LogEwa", reactors(tom.communities.get("/$c/channels/${room.channel}/messages/${p.id}/reactions"), "🔥"))

        ewa.invite("LogTom")
        tom.accept(ewa.state.value.me!!)
        ewa.call("POST", "/v1/waypoints", JSONObject().put("to", JSONArray(listOf(tom.me()))).put("name", "Baza").put("x", 1).put("y", 64).put("z", -3).put("dimension", "minecraft:overworld").put("world", "world:Test"))
        tom.openChat(ewa.me()!!, false)
        val m = tom.state.value.chat!!.messages.single()
        assertEquals("1 64 -3", Waypoint(m.raw.getJSONObject("waypoint")).coords)

        // a group whose founder lets only small pictures in
        val g = ewa.newGroup("Mała", listOf(tom.me()!!))
        assertEquals(Social.MAX_PICTURE, ewa.mostPicture(g, true))
        ewa.call("POST", "/v1/groups/$g/media/limits", JSONObject().put("maxMb", 1))
        assertEquals((1 shl 20) - 64, tom.mostPicture(g, true))
        assertEquals(1 shl 20, tom.media(g, true, null).limits!!.getInt("maxBytes"))
    }

    @Test
    fun screenshotsByLink() {
        val ula = phone("LogUla")
        val shot = File(folder.root, "a.png").also { ImageIO.write(BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB), "png", it) }
        val link = MediaLinks.send(ula, shot, "Mój & dom")
        assertEquals("Mój & dom", MediaLinks.list(ula).single().title)
        assertTrue(!link.clip && link.url == "$server/media/${link.id}" && link.expiresAt > System.currentTimeMillis())
        assertEquals(200, page("/v1/media/${link.id}").first)
        MediaLinks.remove(ula, link)
        MediaLinks.remove(ula, link)
        assertTrue(MediaLinks.list(ula).isEmpty())
        val big = File(folder.root, "b.png").also { f -> java.io.RandomAccessFile(f, "rw").use { it.setLength(11L shl 20) } }
        assertTrue(assertThrows(Problem::class.java) { MediaLinks.send(ula, big, "") }.message!!.contains("10 MB"))
    }
}
