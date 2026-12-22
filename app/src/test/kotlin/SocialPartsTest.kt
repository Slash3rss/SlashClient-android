package pl.slashclient.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialPartsTest {
    private fun message(from: String, at: Long, more: String = "{}") = JSONObject(more).put("id", 1).put("from", from).put("at", at).let { Message(it, it.optString("text", "hej"), true, false, null, 0, 0) }

    @Test
    fun whoChangesAMessage() {
        val dm = Chat("ola", false, editMs = 1000)
        assertTrue(dm.canEdit(message("ja", 500), "ja", 1000))
        assertFalse("too late", dm.canEdit(message("ja", 500), "ja", 1500))
        assertFalse("someone else's", dm.canEdit(message("ola", 500), "ja", 1000))
        assertFalse("an invitation", dm.canEdit(message("ja", 500, """{"invite":{"server":"a.pl"}}"""), "ja", 1000))
        assertFalse("an older server", Chat("ola", false).canEdit(message("ja", 500), "ja", 1000))
        assertTrue("one's own at any time", dm.canDelete(message("ja", 0), "ja", null))
        assertFalse(dm.canDelete(message("ola", 0), "ja", null))
        assertFalse(dm.canDelete(message("ja", 0, """{"deleted":true}"""), "ja", null))
        val clan = Chat("klan", true, editMs = 1000, moderator = "members")
        assertTrue(clan.canDelete(message("ola", 0), "ja", "member"))
        assertFalse("an officer does not delete the founder's", clan.canDelete(message("ola", 0), "ja", "owner"))
    }

    @Test
    fun gifsGoOnlyFromTheTwoPlaces() {
        fun result(full: String) = JSONObject().put("id", "abc").put("title", "Kot\n\"tak\"").put("w", 200).put("h", 100).put("preview", "https://media.giphy.com/a.gif").put("full", full)
        val g = Gif.of("giphy", result("https://media1.giphy.com/b.gif"))!!
        assertTrue(g.message.startsWith("[GIF] Kot \"tak\"\nslashgif:{\"v\":1,\"p\":\"giphy\",\"k\":\"gif\",\"id\":\"abc\""))
        assertEquals("https://media.giphy.com/a.gif" to 2f, gif(g.message))
        assertEquals("[GIF] Kot \"tak\"", gifless(g.message))
        for (bad in listOf("http://media.giphy.com/b.gif", "https://media.giphy.com.evil.pl/b.gif", "https://evil.pl/media.giphy.com/b.gif")) assertNull(bad, Gif.of("giphy", result(bad)))
        assertNull(Gif.of("inny", result("https://media1.giphy.com/b.gif")))
    }

    @Test
    fun whoIsAboveWhom() {
        fun community(role: String, custom: String? = null) = Community(
            JSONObject().put("id", "c").put("role", role).put("permissions", JSONObject().put("kick", true).put("manageRoles", true))
                .put("roles", JSONArray("""[{"id":"low","position":1,"permissions":[]},{"id":"high","position":2,"permissions":["invite"]}]""")).put("customRole", custom?.let { JSONObject().put("id", it) }),
        )
        val low = JSONObject().put("id", "low")
        assertTrue(community("moderator").can("kick", "member", null))
        assertFalse("the same role", community("moderator").can("kick", "moderator", null))
        assertFalse("not allowed at all", community("owner").can("ban", "member", null))
        assertTrue("a higher own role", community("member", "high").can("kick", "member", low))
        assertFalse(community("member", "low").can("kick", "member", low))
        assertEquals(listOf("member", "moderator", "admin"), community("owner").gives("member"))
        assertEquals(emptyList<String>(), community("admin").gives("admin"))
        assertEquals(emptyList<String>(), community("moderator").gives("member"))
        assertTrue(community("member", "high").manages(community("owner").roles!![0]))
        assertFalse(community("member", "high").manages(community("owner").roles!![1]))
        assertTrue(community("member", "high").links && community("admin").links)
        assertFalse(community("member", "low").links || community("moderator").links)
    }

    @Test
    fun whatIsPushedKeepsWhatIDid() {
        val post = Post(JSONObject("""{"id":5,"community":"c","channel":"g","from":"ola","at":1,"text":"hej","reactions":[{"emoji":"🔥","count":1,"me":true}]}"""))
        val pushed = Post(JSONObject("""{"id":5,"community":"c","channel":"g","from":"ola","at":1,"text":"cześć","editedAt":2,"reactions":[{"emoji":"🔥","count":2}]}""")).after(post)
        assertEquals("cześć", pushed.text)
        assertTrue(pushed.edited && pushed.reactions.single().let { it.me && it.count == 2 })
        assertEquals(listOf("🔥", "👍"), pushed.react("👍", 1, null).reactions.map { it.emoji })
        assertTrue("the last one taken off", post.react("🔥", 0, false).reactions.isEmpty())
        assertFalse(post.react("👍", 1, null).reactions.last().me)
    }

    @Test
    fun polls() {
        val one = Poll(JSONObject("""{"question":"?","options":[{"text":"a","votes":1},{"text":"b","votes":2}],"voters":3,"mine":[1],"endsAt":100}"""))
        assertEquals(listOf(33, 67), one.options.map { one.percent(it.second) })
        assertEquals(listOf(1), one.mine)
        assertTrue(one.open(99) && !one.open(100))
        val many = Poll(JSONObject("""{"options":[{"text":"a","votes":2},{"text":"b","votes":2}],"voters":2,"multiple":true}"""))
        assertEquals("of the people", 100, many.percent(2))
        assertEquals(0, Poll(JSONObject()).percent(0))
    }

    @Test
    fun streamsOpenOnlyTheirSites() {
        fun of(url: String) = Stream.of(JSONObject().put("platform", "twitch").put("url", url))
        assertNotNull(of("https://www.twitch.tv/slash3rss"))
        assertNotNull(of("https://kick.com/a_b"))
        for (bad in listOf("http://www.twitch.tv/a", "https://www.twitch.tv/a/../b", "https://kick.com.evil.pl/a", "intent://kick.com/a", "")) assertNull(bad, of(bad))
        assertNull(Stream.of(null))
    }

    @Test
    fun oneVoteADay() {
        assertEquals(0, Votes(true, 0).next(200_000_000))
        assertEquals(400_000, Votes(true, 200_000_000).next(200_000_000 + 86_000_000))
    }
}
