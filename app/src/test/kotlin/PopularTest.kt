package pl.slashclient.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PopularTest {
    private val answer = JSONObject(
        """{"enabled":true,"content":[{"source":"modrinth","id":"AANobbMI","type":"mod","count":3,"friends":[{"id":"a","name":"Ola"},{"id":"b","name":"Kuba"}]},
        {"source":"curseforge","id":"1234","type":"mod","count":1,"friends":[]},{"source":"modrinth","id":"../x","type":"mod","count":1,"friends":[]},{"source":"curseforge","id":"1&x=2","type":"mod","count":1,"friends":[]}],
        "servers":[{"address":"mc.example.org","count":1,"friends":[{"id":"a","name":"Ola"}]},{"address":"zły adres","count":1}]}""",
    )

    @Test fun `only what the phone can use, with who and how many more`() {
        assertEquals(listOf("AANobbMI", "cf:1234"), Popular.content(answer).map { it.key })
        val mod = Popular.content(answer).first()
        assertEquals(1, mod.count - mod.who.split(" i ", " and ")[0].split(", ").size)
        assertEquals(listOf("mc.example.org" to "Ola"), Popular.servers(answer).map { it.name to it.who })
    }

    @Test fun `nothing when the admin turned it off or the server is older`() {
        assertEquals(0, Popular.content(answer.put("enabled", false)).size)
        assertEquals(0, Popular.servers(JSONObject()).size)
    }
}
