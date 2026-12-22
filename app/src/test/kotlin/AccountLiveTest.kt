package pl.slashclient.launcher

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Cosmetics, the shop, achievements, invites and profiles on the account, on a server on this machine; run by `node tools/konto.mjs`, skipped otherwise. */
class AccountLiveTest {
    private val server = System.getenv("SLASH_SERVER").orEmpty()
    @get:Rule val folder = TemporaryFolder()

    @Before fun needsServer() = assumeTrue(server.isNotEmpty())

    private fun phone(name: String) = Social(server, "Telefon $name", "0.0.0", { null }) {}.apply { signInTest(name) }
    private fun refused(what: () -> Unit) = assertThrows(SocialError::class.java) { what() }.code
    private fun until(what: String, yes: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!yes()) {
            if (System.currentTimeMillis() > end) throw AssertionError("not in time: $what")
            Thread.sleep(50)
        }
    }

    @Test
    fun wearingAndBuying() {
        val ala = phone("Kosma")
        val news = CopyOnWriteArrayList<Ping>()
        ala.onNews = { news += it }
        until("connected") { ala.state.value.connected }
        fun catalog() = Catalog(ala.call("GET", "/v1/cosmetics"))
        val all = catalog()
        assertTrue("${all.items.size}", all.items.size > 200 && all.sets.isNotEmpty())
        // each picture is on the server, and effects without one have a sign of their own
        val lost = all.items.mapNotNull { c -> Cosmetics.picture(c.slot, c.id)?.path }.distinct().filter { (URL("$server/vendor/$it.png").openConnection() as HttpURLConnection).run { responseCode != 200 || contentType != "image/png" } }
        assertEquals(emptyList<String>(), lost)

        val item = all.items.filter { it.forSale }.minBy { it.price }
        assertEquals(0, all.balance)
        assertEquals("not_enough_sparks", refused { ala.call("POST", "/v1/shop/${item.id}/buy", JSONObject()) })
        phone("Szef").call("POST", "/v1/admin/users/${ala.me()}/wallet", JSONObject().put("amount", 5000).put("reason", "proba"))
        until("the Sparks") { ala.state.value.rewards > 0 }
        val left = ala.call("POST", "/v1/shop/${item.id}/buy", JSONObject()).getInt("balance")
        assertEquals(left, catalog().balance)
        assertTrue(catalog().items.first { it.id == item.id }.available)
        assertEquals("owned", refused { ala.call("POST", "/v1/shop/${item.id}/buy", JSONObject()) })
        until("word of the achievement") { news.isNotEmpty() }
        assertTrue(ala.call("GET", "/v1/wallet?limit=100").list("ledger").any { it.getInt("amount") == -item.price })

        fun worn() = Cosmetics.worn(ala.call("GET", "/v1/me"), "")
        val hat = all.items.first { it.slot == "hat" && it.available }.id
        ala.wear(Cosmetics.request(mapOf(item.slot to item.id, "hat" to hat), ""))
        assertEquals(mapOf(item.slot to item.id, "hat" to hat), worn())
        ala.wear(Cosmetics.request(mapOf("hat" to ""), ""))
        assertEquals(mapOf(item.slot to item.id), worn())
        val locked = all.items.first { it.slot == "cape" && !it.available && !it.forSale }
        assertTrue(refused { ala.wear(Cosmetics.request(mapOf("cape" to locked.id), "")) } in setOf("bad_cape", "bad_item"))
    }

    @Test
    fun achievementsAndInvites() {
        val ala = phone("Hania")
        val ola = phone("Iza")
        val a = ala.call("GET", "/v1/achievements")
        assertTrue(a.list("achievements").size > 50 && a.getJSONArray("categories").strings().contains("play"))
        assertTrue(ala.call("GET", "/v1/challenges").getJSONObject("daily").list("challenges").isNotEmpty())
        assertEquals("Hania", ola.call("GET", "/v1/profiles/Hania").getJSONObject("profile").getString("name"))
        assertEquals("not_friends", refused { ola.call("GET", "/v1/achievements/${ala.me()}") })
        val r = ala.call("GET", "/v1/referrals")
        fun redeem(s: Social, code: String) = s.call("POST", "/v1/referrals/redeem", JSONObject().put("code", inviteCode(code)))
        assertEquals("own_code", refused { redeem(ala, r.getString("code")) })
        assertEquals("bad_code", refused { redeem(ola, "ZZZZZZ") })
        assertEquals("Hania", redeem(ola, r.getString("link")).getJSONObject("inviter").getString("name"))
        assertEquals("pending", ala.call("GET", "/v1/referrals").list("invited").single().getString("status"))
    }

    @Test
    fun profilesOnTheAccountAndByCode() {
        val ala = phone("Celina")
        val files = folder.root
        val versions = listOf("26.3")
        val p = Profiles.create(files, "Zażółć & co", "26.3")
        File(p.dir, "config").mkdirs()
        File(p.dir, "config/a.json").writeText("{}")
        fun list() = ala.call("GET", "/v1/cloud-profiles").list("profiles")
        fun keep(force: Boolean = false) = Cloud.keep(ala, p, list().map { it.getString("id") }.toSet(), 50L shl 20, files, "Pixel", force) { f -> ProfilePack.write(p, "0.20.1", false, f.outputStream()) { emptyMap() } }
        keep()
        keep()
        val there = list().single()
        assertEquals("Zażółć & co 26.3 fabric Pixel 2", listOf("name", "gameVersion", "loader", "device", "revision").joinToString(" ") { there.get(it).toString() })
        // another device wrote over it: this phone asks before it does the same
        CloudLink(there.getString("id"), 1).save(p)
        assertEquals("cloud_conflict", refused { keep() })
        keep(true)
        assertEquals(3, CloudLink.of(p)!!.revision)

        val got = File(files, "got.mrpack")
        Cloud.get(ala, "/v1/cloud-profiles/${there.getString("id")}/file", got, true)
        assertEquals(list().single().getLong("size"), got.length())
        val back = ProfilePack.import(files, ProfilePack.open(got, versions), listOf(p.name)) { _, _ -> }
        assertEquals("Zażółć & co (2)", back.name)
        assertTrue(File(back.dir, "config/a.json").exists() && CloudLink.of(back) == null)

        // deleted on another device: a copy of its own again, not an error
        ala.call("DELETE", "/v1/cloud-profiles/${there.getString("id")}")
        keep()
        assertTrue(list().single().getString("id") != there.getString("id"))
        assertThrows(Problem::class.java) { Cloud.keep(ala, p, emptySet(), 1, files, "") { it.writeText("za duży") } }

        val code = Cloud.share(ala, p, 0, files) { f -> ProfilePack.write(p, "0.20.1", false, f.outputStream(), options = false, servers = false) { emptyMap() } }
        assertEquals(code, Cloud.code("Kod: ${Cloud.shown(code)}"))
        // a friend without an account
        val guest = Social(server, "", "0.0.0", { null }) {}
        Cloud.get(guest, "/v1/profile-shares/$code/file", got, false)
        assertEquals(p.name, ProfilePack.open(got, versions).name)
        ala.call("DELETE", "/v1/profile-shares/$code")
        assertThrows(Problem::class.java) { Cloud.get(guest, "/v1/profile-shares/$code/file", got, false) }
        assertFalse(got.exists() || File(files, "sent.mrpack").exists())
    }
}
