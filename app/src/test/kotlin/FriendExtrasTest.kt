package pl.slashclient.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FriendExtrasTest {
    private val off = JSONObject("""{"status":"offline"}""")
    private val on = JSONObject("""{"status":"online","activity":{"kind":"launcher"}}""")
    private val plays = JSONObject("""{"status":"online","activity":{"kind":"server","server":"a.pl"}}""")

    @Test
    fun tellsOnceWhenAFriendComesAndPlays() {
        val w = PlayingWatch()
        var now = 100_000_000L
        assertNull("a new friend is only remembered", w.update("a", on, now))
        w.know("b", off, now)
        assertEquals("online", w.update("b", on, now))
        assertEquals("playing", w.update("b", plays, now + 1000))
        now += 60_000
        w.update("b", off, now)
        assertNull("a short break is a reconnect", w.update("b", plays, now + 1000))
        w.update("b", off, now + 2000)
        assertEquals("playing", w.update("b", plays, now + 20 * 60_000))
        assertNull("another server is no news", w.update("b", plays, now + 21 * 60_000))
    }

    @Test
    fun ranksTakeOnlySafeValues() {
        assertNull(Rank.of(null))
        assertNull(Rank.of(JSONObject("""{"name":"x"}""")))
        assertNull(Rank.of(JSONObject("""{"id":"a","name":"A","color":"red","icon":"https://zly.pl/x.png"}"""))!!.icon)
    }
}
