package pl.slashclient.launcher

import java.io.File
import java.util.Locale
import java.util.zip.ZipFile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RewardsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun sparksAreCountedInPolish() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("pl-PL"))
            assertEquals(listOf("1 Iskra", "3 Iskry", "5 Iskier", "12 Iskier", "22 Iskry", "0 Iskier"), listOf(1, 3, 5, 12, 22, 0).map(::sparks))
            assertEquals("−40 Iskier", change(-40))
            Locale.setDefault(Locale.ENGLISH)
            assertEquals(listOf("1 Spark", "2 Sparks"), listOf(1, 2).map(::sparks))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun codesAreReadAsOnAPc() {
        assertEquals("ABCDEFGH", Cloud.code(" abcd-efgh "))
        assertEquals("ABCDEFGH", Cloud.code("Mój profil: ABCD-EFGH, bierz"))
        // letters that look alike are never in a code
        for (bad in listOf("", "ABCD-EFG", "ABCD-EFG0", "ABCDEFGHJ", "x".repeat(201))) assertNull(bad, Cloud.code(bad))
        assertEquals("ABCD-EFGH", Cloud.shown("ABCDEFGH"))
        assertEquals("B9EYVD", inviteCode("https://slashclient.pl/z/b9eyvd?x=1"))
        assertEquals("AB_1", inviteCode(" ab_1 "))
    }

    @Test
    fun aCharacterWithItsOwnSetWearsThat() {
        val me = JSONObject("""{"cape":"ocean","loadout":{"hat":"crown"},"minecraft":[{"uuid":"a","name":"A","loadout":null},{"uuid":"b","name":"B","loadout":{"pet":"bee"}}]}""")
        assertEquals(mapOf("cape" to "ocean", "hat" to "crown"), Cosmetics.worn(me, ""))
        assertEquals(mapOf("cape" to "ocean", "hat" to "crown"), Cosmetics.worn(me, "a"))
        assertEquals(mapOf("pet" to "bee"), Cosmetics.worn(me, "b"))
        assertEquals(JSONObject("""{"character":"b","cape":"","loadout":{"hat":"cap"}}""").toString(), Cosmetics.request(mapOf("cape" to "", "hat" to "cap"), "b").toString())
        assertEquals(JSONObject("""{"cape":"ocean"}""").toString(), Cosmetics.request(mapOf("cape" to "ocean"), "").toString())
    }

    @Test
    fun secretsStayOnThePhone() {
        assertEquals(listOf("api_key"), ProfilePack.secrets("""{"api_key": "abcd1234", "tokenCount": 12345, "password": "", "useToken": true}"""))
        assertEquals(listOf("webhook URL"), ProfilePack.secrets("x https://discord.com/api/webhooks/123/ab-c"))
        assertEquals(emptyList<String>(), ProfilePack.secrets("renderDistance=12\nname=\"Ala\""))
        val p = Profiles.create(folder.root, "P", "26.3")
        fun put(name: String, text: String) = File(p.dir, name).apply { parentFile!!.mkdirs(); writeText(text) }
        put("config/bot.toml", "token = \"abcd1234\"")
        put("config/fine.toml", "a = 1")
        put("config/big.json", " ".repeat((1 shl 20) + 1))
        put("options.txt", "lang:pl_pl\n")
        put("servers.dat", "x")
        val risky = ProfilePack.risky(p, false)
        assertEquals(mapOf("config/bot.toml" to listOf("token"), "config/big.json" to emptyList()), risky)
        val out = File(folder.root, "o.mrpack")
        ProfilePack.write(p, "0.20.1", false, out.outputStream(), options = false, servers = false, skip = risky.keys) { emptyMap() }
        assertEquals(setOf("overrides/config/fine.toml", "slashclient.profile.json", "modrinth.index.json"), ZipFile(out).use { z -> z.entries().asSequence().map { it.name }.toSet() })
    }

    @Test
    fun theCopyOnTheAccountBelongsToOneProfile() {
        val p = Profiles.create(folder.root, "P", "26.3")
        assertNull(CloudLink.of(p))
        CloudLink("x", 3).save(p)
        assertEquals("x 3", CloudLink.of(p)!!.let { "${it.id} ${it.revision}" })
        assertNull(CloudLink.of(Profiles.duplicate(folder.root, listOf("26.3"), p, true)))
    }
}
