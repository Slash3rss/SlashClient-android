package pl.slashclient.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedLinksTest {
    @Test
    fun invitesToCommunities() {
        fun code(text: String) = communityCode(text, "http://127.0.0.1:8811")
        assertEquals("abcd2345", code("Wpadaj: https://slashclient.pl/c/ABCD2345, jest fajnie"))
        assertEquals("abcd2345", code("slashclient.pl/c/abcd2345"))
        assertEquals("abcd2345", code("http://127.0.0.1:8811/c/abcd2345?x=1"))
        for (other in listOf("https://evil.pl/c/abcd2345", "https://evil.pl/slashclient.pl/c/abcd2345", "https://slashclient.pl.evil.pl/c/abcd2345", "https://slashclient.pl/c/abc", "https://slashclient.pl/c/abcd2345/x", "abcd2345")) assertNull(other, code(other))
    }

    @Test
    fun whoReacted() {
        val res = JSONObject("""{"reactions":[{"emoji":"🔥","count":3,"users":[{"name":"Ala"},{"name":"Ola"}]},{"emoji":"👍","count":1,"users":[{"name":"Jan"}]}]}""")
        assertEquals("Ala, Ola " + t("i 1 innych", "and 1 more"), reactors(res, "🔥"))
        assertEquals("Jan", reactors(res, "👍"))
        assertEquals(t("Nikt", "Nobody"), reactors(res, "💎"))
    }

    @Test
    fun waypoints() {
        fun of(more: String) = Waypoint(JSONObject("""{"name":"Baza","x":-10,"y":64,"z":200,$more}"""))
        assertEquals("-10 64 200", of(""""dimension":"minecraft:the_nether","world":"server:skyup.pl","mode":"AnyBlock"""").coords)
        assertEquals("-10 64 200 · Nether · skyup.pl · AnyBlock", of(""""dimension":"minecraft:the_nether","world":"server:skyup.pl","mode":"AnyBlock"""").where)
        assertEquals("-10 64 200 · mod:moon · " + t("świat Test", "world Test"), of(""""dimension":"mod:moon","world":"world:Test"""").where)
    }

    @Test
    fun onlyKnownWaysToSignIn() {
        assertEquals(listOf("discord", "microsoft"), Logins.offered(JSONObject("""{"providers":["discord","myspace","microsoft"]}""")))
        assertEquals(emptyList<String>(), Logins.offered(JSONObject()))
        assertEquals(emptyList<String>(), Logins.offered(null))
    }
}
