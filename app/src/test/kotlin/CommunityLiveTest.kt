package pl.slashclient.launcher

import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/** Edited messages, communities, clans, parties and bug reports on a server on this machine; run by `node tools/znajomi.mjs`, skipped otherwise. */
class CommunityLiveTest {
    private val server = System.getenv("SLASH_SERVER").orEmpty()

    @Before
    fun onlyWithAServer() = assumeTrue(server.isNotEmpty())

    private inner class Phone(name: String) {
        val news = CopyOnWriteArrayList<Ping>()
        val social = Social(server, "Telefon $name", "0.0.0", { null }) {}.apply { onNews = { news += it }; signInTest(name) }
        val s get() = social.state.value
        val id get() = s.me!!.id
        val list get() = social.communities.state.value!!.list
        val room get() = social.communities.room.value!!
        fun code(job: (Social) -> Unit) = assertThrows(SocialError::class.java) { job(social) }.code
        init { until("$name connects") { s.connected && s.keys?.supported == true && social.communities.state.value != null && social.clans.state.value != null } }
    }

    private fun until(what: String, seconds: Int = 20, yes: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!yes()) {
            if (System.currentTimeMillis() > end) throw AssertionError("not in time: $what")
            Thread.sleep(50)
        }
    }

    private fun friends(a: Phone, b: Phone) {
        a.social.invite(b.s.me!!.handle)
        until("the invitation") { b.s.incoming.any { it.id == a.id } }
        b.social.accept(b.s.incoming.first { it.id == a.id })
        until("friends") { a.s.friends.any { it.id == b.id } }
    }

    private fun obj(vararg p: Pair<String, Any?>) = JSONObject().apply { for ((k, v) in p) put(k, v) }

    @Test
    fun messagesChangedAndDeleted() {
        val iga = Phone("Iga")
        val jan = Phone("Jan")
        friends(iga, jan)
        iga.social.openChat(jan.id, false)
        jan.social.openChat(iga.id, false)
        iga.social.send(jan.id, false, "pierwsza")
        until("the message") { jan.s.chat!!.messages.size == 1 }
        val sent = iga.s.chat!!.messages.single()
        assertTrue(iga.s.chat!!.canEdit(sent, iga.id) && !jan.s.chat!!.canEdit(jan.s.chat!!.messages.single(), jan.id))
        iga.social.edit(iga.s.chat!!, sent, "poprawiona ąę")
        until("the change") { jan.s.chat!!.messages.single().let { it.text == "poprawiona ąę" && it.edited && it.sealed } }
        assertEquals("poprawiona ąę", iga.s.chat!!.messages.single().text)
        assertEquals("not_author", jan.code { it.edit(jan.s.chat!!, jan.s.chat!!.messages.single(), "nie moja") })
        iga.social.delete(iga.s.chat!!, iga.s.chat!!.messages.single())
        until("the removal") { jan.s.chat!!.messages.single().deleted }

        // the PC's own code reads a changed message and a GIF
        iga.social.invite("ola")
        until("the PC accepts") { iga.s.friends.any { it.handle.equals("ola", true) } }
        val ola = iga.s.friends.first { it.handle.equals("ola", true) }.id
        iga.social.openChat(ola, false)
        iga.social.send(ola, false, "ping stary")
        until("the PC's answer") { iga.s.chat!!.messages.any { it.text == "pong stary" } }
        iga.social.edit(iga.s.chat!!, iga.s.chat!!.messages.first { it.text == "ping stary" }, "ping nowy")
        until("the PC sees the change") { iga.s.chat!!.messages.any { it.text == "pong nowy" } }
        iga.social.send(ola, false, gif.message)
        until("the PC sees the GIF") { iga.s.chat!!.messages.any { it.text == "gif kot1 Kot \"tak\"" } }

        // a party, with the invitation it writes
        iga.social.parties.start(listOf(jan.id), "gra.example.pl")
        until("the party") { jan.social.parties.state.value.any { it.leader.id == iga.id } }
        val party = jan.social.parties.state.value.first { it.leader.id == iga.id }
        jan.social.parties.answer(party.id, "accept")
        until("the answer") { iga.social.parties.state.value.single().members.any { it.first.id == jan.id && it.second == "accepted" } }
        until("the invitation in the chat") { jan.s.chat!!.messages.any { it.invite?.optString("party") == party.id && it.invite.optString("server") == "gra.example.pl" } }
        iga.social.parties.disband(iga.social.parties.state.value.single())
        until("no party") { jan.social.parties.state.value.isEmpty() }
        assertEquals("bad_server", iga.code { it.parties.start(listOf(jan.id), "nie adres") })
    }

    private val gif = Gif.of("giphy", obj("id" to "kot1", "title" to "Kot \"tak\"", "w" to 200, "h" to 100, "preview" to "https://media.giphy.com/a.gif?x=1", "full" to "https://media1.giphy.com/b.gif", "still" to "https://media.giphy.com/s.gif"))!!

    @Test
    fun aCommunity() {
        val ewa = Phone("Karol")
        val tom = Phone("Tomek")
        val ula = Phone("Ula")
        val c = ewa.social.communities
        val id = c.act("POST", "", obj("name" to "Budowniczowie", "tag" to "BUD", "description" to "Budujemy", "visibility" to "public", "joinMode" to "open")).getJSONObject("community").getString("id")
        assertEquals("owner", c.community(id)!!.role)
        assertTrue(tom.social.communities.get("/discover?q=budow&offset=0&limit=20").getJSONArray("communities").rows().any { it.optString("id") == id && it.optString("state") == "open" })
        tom.social.communities.act("POST", "/$id/join")
        // by a link
        val link = c.act("POST", "/$id/links", obj("minutes" to 30, "uses" to 5))
        val code = (link.optJSONObject("link") ?: c.get("/$id/links").getJSONArray("links").getJSONObject(0)).getString("code")
        assertEquals(id, ula.social.communities.act("POST", "/links/$code/join").optString("id"))
        assertTrue(c.get("/$id/links").let { it.getJSONArray("expiries").words().contains("0") && it.getJSONArray("uses").words().contains("25") })
        until("three people") { c.community(id)?.members == 3 }

        val general = c.community(id)!!.channels.first { it.kind == "general" }.id
        val news = c.community(id)!!.channels.first { it.kind == "announcements" }
        for (p in listOf(ewa, tom)) { p.social.communities.open(id, general); p.social.front = true }
        assertEquals("members only read the announcements", false, tom.social.communities.community(id)!!.channels.first { it.kind == "announcements" }.canPost)
        assertEquals("read_only_channel", tom.code { it.communities.send(Room(id, news.id), obj("text" to "nie") ) })
        c.act("POST", "/$id/channels/${news.id}/slowmode", obj("seconds" to 0))
        ewa.social.communities.send(Room(id, news.id), obj("text" to "Ogłoszenie"))
        until("the announcement") { tom.social.communities.community(id)!!.channels.first { it.id == news.id }.unread == 1 }

        // a message, an answer, a mention and a notification
        c.send(ewa.room, obj("text" to "Cześć @Ula"))
        until("the message") { tom.room.posts.any { it.text == "Cześć @Ula" } }
        until("the mention") { ula.news.any { it.chat == "$id/$general" } && ula.social.communities.community(id)!!.mentions == 1 }
        val first = tom.room.posts.last()
        tom.social.communities.send(tom.room, obj("text" to "Hej", "replyTo" to first.id))
        until("the answer") { ewa.room.posts.any { it.reply?.optLong("id") == first.id } }
        tom.social.communities.change(first, "POST", "/reactions", obj("emoji" to "🔥", "on" to true))
        until("the reaction") { ewa.room.posts.first { it.id == first.id }.reactions.singleOrNull()?.let { it.count == 1 && !it.me } == true }
        assertTrue(tom.room.posts.first { it.id == first.id }.reactions.single().me)
        val mine = ewa.room.posts.first { it.id == first.id }
        assertTrue(mine.canEdit(ewa.id, ewa.room.editMs))
        c.change(mine, "POST", "/edit", obj("text" to "Cześć wszystkim"))
        until("the change") { tom.room.posts.first { it.id == first.id }.let { it.text == "Cześć wszystkim" && it.edited && it.reactions.single().me } }
        c.change(mine, "POST", "/pin", obj("pinned" to true))
        until("the pin") { tom.room.pins == 1 && tom.room.posts.first { it.id == first.id }.pinned }
        assertEquals(first.id, Post(c.get("/$id/channels/$general/pins").getJSONArray("pins").getJSONObject(0).getJSONObject("message")).id)
        // this server has no key for GIFs, so the search is hidden and it takes none here
        assertNull(ewa.s.gifs)
        assertTrue(ewa.code { it.communities.send(ewa.room, obj("text" to gif.message)) } in listOf("gifs_disabled", "gifs_unavailable", "feature_disabled"))

        // a picture
        val limits = c.state.value!!.limits
        if (limits.has("imageBytes")) {
            val jpeg = jpeg()
            tom.social.communities.sendPicture(tom.room, jpeg)
            until("the picture") { ewa.room.posts.last().picture != null }
            assertTrue(c.picture(ewa.room.posts.last()).isNotEmpty())
            c.change(ewa.room.posts.last(), "DELETE", "/image")
            until("the picture's removal") { tom.room.posts.last().let { it.image != null && it.picture == null } }
        }

        // a poll
        assertTrue(limits.optInt("pollOptions") > 1)
        c.send(ewa.room, obj("poll" to obj("question" to "Kiedy?", "options" to JSONArray(listOf("dziś", "jutro")), "multiple" to false, "endsAt" to System.currentTimeMillis() + 3_600_000), "lang" to "pl"))
        until("the poll") { tom.room.posts.last().poll?.question == "Kiedy?" }
        tom.social.communities.change(tom.room.posts.last(), "POST", "/vote", obj("options" to JSONArray(listOf(1))))
        until("the vote") { ewa.room.posts.last().poll!!.let { it.voters == 1 && it.options[1].second == 1 && it.mine.isEmpty() } }
        assertEquals(listOf(1), tom.room.posts.last().poll!!.mine)
        c.change(ewa.room.posts.last(), "POST", "/poll/close")
        until("the poll's end") { tom.room.posts.last().poll!!.let { !it.open() && it.mine == listOf(1) } }

        // moderation: a report, a mute, a deleted message, slow mode
        val hej = ewa.room.posts.first { it.text == "Hej" }
        ula.social.communities.change(hej, "POST", "/report", obj("reason" to "próba"))
        until("the report") { c.community(id)!!.reports == 1 }
        val report = c.get("/$id/reports").getJSONArray("reports").getJSONObject(0)
        assertEquals("Hej", report.getJSONObject("message").optString("text"))
        assertEquals(false, report.getJSONObject("message").getJSONObject("current").optBoolean("deleted"))
        c.act("POST", "/$id/reports/${report.optString("id")}/resolve", obj("action" to "delete"))
        until("the reported message is gone") { tom.room.posts.first { it.id == hej.id }.deleted }
        c.act("POST", "/$id/members/${tom.id}/mute", obj("minutes" to 5))
        assertEquals("community_muted", tom.code { it.communities.send(tom.room, obj("text" to "cii")) })
        assertTrue(c.get("/$id/members?q=tom&offset=0&limit=50").getJSONArray("members").getJSONObject(0).optLong("mutedUntil") > 0)
        c.act("POST", "/$id/members/${tom.id}/mute", obj("minutes" to 0))
        c.act("POST", "/$id/channels/$general/slowmode", obj("seconds" to 300))
        ula.social.communities.open(id, general)
        ula.social.communities.send(ula.room, obj("text" to "raz"))
        assertTrue(ula.room.nextAt > System.currentTimeMillis())
        assertEquals("slow_mode", ula.code { it.communities.send(ula.room, obj("text" to "dwa")) })

        // roles and channels, with the very bodies the pages send
        val roles = c.get("/$id/roles")
        assertTrue(roles.getJSONArray("permissions").rows().any { it.optString("id") == "pin" && it.optBoolean("mine") } && roles.optInt("limit") > 0)
        for (name in listOf("Architekt", "Pomocnik")) c.act("POST", "/$id/roles", obj("name" to name, "color" to "#60a5fa", "permissions" to JSONArray(listOf("pin"))))
        val made = c.get("/$id/roles").getJSONArray("roles")
        c.act("POST", "/$id/roles/order", made.up(1))
        assertEquals(made.getJSONObject(1).optString("id"), c.get("/$id/roles").getJSONArray("roles").getJSONObject(0).optString("id"))
        c.act("POST", "/$id/members/${tom.id}/custom-role", obj("role" to made.getJSONObject(0).optString("id")))
        until("the role") { tom.social.communities.community(id)?.can("pin") == true }
        c.act("POST", "/$id/members/${tom.id}/custom-role", obj("role" to JSONObject.NULL))
        c.act("POST", "/$id/members/${tom.id}/role", obj("role" to "moderator"))
        until("the moderator") { tom.social.communities.community(id)?.can("mute") == true }
        c.act("POST", "/$id/channels", obj("name" to "tajny", "readRole" to "moderator", "readRoles" to JSONArray(), "postRole" to "moderator", "writeRoles" to JSONArray()))
        until("the closed channel") { tom.social.communities.community(id)!!.channels.any { it.name == "tajny" && it.closed } }
        assertTrue(ula.social.communities.community(id)!!.channels.none { it.name == "tajny" })
        val channels = c.get("/$id/channels").getJSONArray("channels")
        c.act("POST", "/$id/channels/order", channels.up(channels.length() - 1))
        c.act("DELETE", "/$id/channels/" + channels.rows().first { it.optString("name") == "tajny" }.optString("id"))

        // settings, notifications, a ban, the log, a new founder and the end
        c.act("POST", "/$id/settings", obj("name" to "Budowniczowie 2", "tag" to "BUD", "description" to "", "visibility" to "private", "joinMode" to "open"))
        c.act("POST", "/$id/server", obj("address" to "gra.example.pl", "version" to "1.21.4"))
        until("the new name") { ula.social.communities.community(id)?.let { it.name == "Budowniczowie 2" && !it.public && it.server == "gra.example.pl" } == true }
        ula.social.communities.act("POST", "/$id/notify", obj("notify" to "none"))
        assertEquals("none", ula.social.communities.community(id)!!.notify)
        c.act("POST", "/$id/bans", obj("user" to ula.id, "reason" to "próba"))
        until("the ban") { ula.list.none { it.id == id } }
        assertEquals("próba", c.get("/$id/bans").getJSONArray("bans").getJSONObject(0).optString("reason"))
        assertEquals("community_banned", ewa.code { ula.social.communities.act("POST", "/links/$code/join") })
        c.act("DELETE", "/$id/bans/${ula.id}")
        c.act("POST", "/$id/invites", obj("handle" to "ula"))
        until("the invitation") { ula.social.communities.state.value!!.invites.size == 1 && ula.news.any { it.chat == Communities.PLACE } }
        ula.social.communities.act("POST", "/$id/invites/accept")
        val log = c.get("/$id/log?limit=5")
        assertTrue(log.getBoolean("more") && log.getJSONArray("log").length() == 5)
        assertTrue(c.get("/$id/log?limit=50&group=moderation").getJSONArray("log").rows().any { it.optString("action") == "ban" })
        assertEquals("owner_must_transfer", ewa.code { it.communities.act("POST", "/$id/leave") })
        c.act("POST", "/$id/owner", obj("user" to tom.id))
        until("the founder") { tom.social.communities.community(id)?.role == "owner" }
        c.act("POST", "/$id/leave")
        assertNull(c.community(id))
        tom.social.communities.act("DELETE", "/$id")
        until("the end") { ula.list.isEmpty() && ula.s.badges["communities"] == 0 }
    }

    /** The smallest picture the server takes for one. */
    private fun jpeg() = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(40, 30, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpg", it) }.toByteArray()

    @Test
    fun aClan() {
        val leon = Phone("Leon")
        val mia = Phone("Mia")
        leon.social.clans.act("POST", "", obj("tag" to "LEO", "name" to "Lwy"))
        fun clan(p: Phone) = p.social.clans.state.value?.clan
        assertEquals("owner", clan(leon)!!.role)
        leon.social.clans.act("POST", "/invites", obj("handle" to "mia"))
        until("the invitation") { mia.social.clans.state.value!!.invites.size == 1 && mia.s.badges["clan"] == 1 && mia.news.isNotEmpty() }
        val id = mia.social.clans.state.value!!.invites[0].getJSONObject("clan").getString("id")
        mia.social.clans.act("POST", "/$id/accept")
        until("the member") { clan(leon)!!.members.size == 2 }

        // the clan's chat is encrypted like a group
        val chat = clan(mia)!!.chat
        until("the chat") { mia.s.groups.any { it.id == chat && it.clan } }
        mia.social.openChat(chat, true)
        leon.social.openChat(chat, true)
        mia.social.send(chat, true, "w klanie")
        until("the message") { leon.s.chat!!.messages.any { it.text == "w klanie" && it.sealed } }
        val m = leon.s.chat!!.messages.first { it.text == "w klanie" }
        assertTrue(leon.s.chat!!.canDelete(m, leon.id, "member"))
        leon.social.delete(leon.s.chat!!, m)
        until("deleted by the founder") { mia.s.chat!!.messages.any { it.id == m.id && it.deleted } }

        leon.social.clans.act("POST", "/members/${mia.id}/role", obj("role" to "officer"))
        until("the officer") { clan(mia)!!.role == "officer" }
        mia.social.clans.act("POST", "/mine/hide-tag", obj("hidden" to true))
        assertTrue(clan(mia)!!.tagHidden)
        leon.social.clans.act("POST", "/rename", obj("tag" to "LWY", "name" to "Lwy Dwa"))
        until("the new tag") { clan(mia)!!.tag == "LWY" }
        leon.social.clans.act("POST", "/owner", obj("user" to mia.id))
        until("the new founder") { clan(mia)!!.role == "owner" }
        leon.social.clans.act("POST", "/leave")
        assertNull(clan(leon))
        mia.social.clans.act("DELETE", "/mine")
        assertNull(clan(mia))
    }

    @Test
    fun aBugReport() {
        val nel = Phone("Nela")
        val oto = Phone("Oto")
        assertEquals("site", nel.s.bugs)
        val details = obj("launcher" to Bugs.VERSION, "os" to "Android 16, Samsung S24", "gpu" to "Adreno (TM) 619, Turnip").put("mods", org.json.JSONArray(listOf("Sodium 0.6.13")))
        val url = Bugs.start(nel.social, "Session ID is token:eyJhbGciOi.abcdef0123456789.xyz\n--accessToken, tajne0123456789\nZwykła linia ąę", details)
        assertTrue(url, Regex("$server/zgloszenia\\?nowe=1&wersja=Android(\\+|%20)[\\w.-]+&log=\\w{10}&szkic=[\\w-]{22}").matches(url))
        // without a log there is no log in the address
        assertTrue("log=" !in Bugs.start(nel.social, "", details))
        // what the website does with it once the player has signed in
        val (logId, draft) = listOf("log", "szkic").map { Regex("$it=([\\w-]+)").find(url)!!.groupValues[1] }
        val id = nel.social.call("POST", "/v1/bugs", obj("title" to "Gra się nie włącza", "body" to "Po kliknięciu Graj nic się nie dzieje.", "logId" to logId, "draft" to draft)).getJSONObject("bug").getInt("id")
        assertEquals("Sodium 0.6.13", nel.social.call("GET", "/v1/bugs/$id").getJSONObject("bug").getJSONObject("details").getJSONArray("mods").getString(0))
        assertEquals(listOf(id), Bugs.list(nel.social, true).map { it.id })
        assertEquals(emptyList<Int>(), Bugs.list(oto.social, true).map { it.id })
        // someone else's report is nobody's business
        assertTrue(Bugs.list(oto.social, false).none { it.id == id })
        assertEquals("private", oto.code { Bugs.one(it, id) })
        Bugs.answer(nel.social, id, "Dalej to samo.")
        val (bug, answers) = Bugs.one(nel.social, id)
        assertTrue(bug.open)
        assertEquals("Dalej to samo.", answers.single().body)
        // an answer from the team is told about, and its notification leads to the report
        Bugs.answer(Social(server, "Szef", "0.0.0", { null }) {}.apply { signInTest("Szef") }, id, "Sprawdzimy.")
        until("the team's answer") { nel.news.any { it.chat == SocialNotes.BUG + id && "Gra się nie włącza" in it.text } }
        // the log that anyone can open has no token in it
        val log = nel.social.call("GET", "/v1/bugs/$id").getJSONObject("bug").optString("logId")
        val text = String(nel.social.http("GET", "/v1/logs/$log", null, "", false))
        assertTrue(text, "Zwykła linia ąę" in text && "0123456789" !in text)
        assertArrayEquals(emptyArray(), oto.news.toTypedArray())
    }

    @Test
    fun votingIsHiddenWithoutTheListsKey() {
        assertNull(Votes.of(Phone("Pola").social, "abc", "Pola"))
    }
}
