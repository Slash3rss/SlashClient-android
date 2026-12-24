package pl.slashclient.launcher

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PackTest {
    private val files: File = Files.createTempDirectory("pack").toFile()
    private val games = listOf("26.4.1", "26.3")

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, b) in files) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun jar(id: String, version: String = "1", more: String = "", vararg inside: Pair<String, ByteArray>) =
        zip("fabric.mod.json" to """{"id":"$id","name":"$id","version":"$version"$more}""".toByteArray(), *inside)

    private fun pack(name: String, game: String, vararg more: Pair<String, ByteArray>, listed: String = "") = File(files, "$name.mrpack").apply {
        writeBytes(zip("modrinth.index.json" to """{"name":"Paczka","files":[$listed],"dependencies":{"minecraft":"$game","fabric-loader":"1"}}""".toByteArray(), *more))
    }

    private fun origin(n: Int) = Modpacks.Origin("AAAAAAAA", "Paczka", "v$n", "$n.0", "2026-0$n-01")

    @Test
    fun updateKeepsWhatIsThePlayersAndCanBeUndone() {
        val a = jar("a")
        val p = Modpacks.install(files, pack(
            "jeden", "26.3", "overrides/mods/a.jar" to a, "overrides/mods/old-1.jar" to jar("old"), "overrides/mods/b-1.jar" to jar("b"), "overrides/mods/c-1.jar" to jar("c"),
            "overrides/config/m.txt" to "1".toByteArray(), "overrides/options.txt" to "fov:1\n".toByteArray(),
        ), games, origin(1))
        assertEquals("1.0", Modpacks.origin(p)!!.number)
        fun f(path: String) = File(p.dir, path)
        fun mods() = f("mods").list()!!.sorted()
        f("mods/b-1.jar").renameTo(f("mods/b-1.jar.disabled"))
        // the player updated one alone and added one
        f("mods/c-1.jar").delete(); f("mods/c-5.jar").writeBytes(jar("c", "5"))
        f("mods/moj.jar").writeBytes(jar("moj"))
        f("options.txt").writeText("fov:7\n")
        f("saves/Mapa").mkdirs(); f("saves/Mapa/level.dat").writeText("gracza")
        val sum = Mods.sha1(f("mods/a.jar"))

        // its address answers nothing: the file is here already, so it must not be asked for
        val two = pack(
            "dwa", "26.4.1", "overrides/mods/b-2.jar" to jar("b", "2"), "overrides/mods/c-2.jar" to jar("c", "2"), "overrides/config/m.txt" to "2".toByteArray(), "overrides/options.txt" to "fov:2\n".toByteArray(),
            "overrides/saves/Mapa/level.dat" to "paczki".toByteArray(), "overrides/saves/Nowa/level.dat" to "n".toByteArray(), "overrides/saves/Nowa/region/r.mca" to "n".toByteArray(),
            listed = """{"path":"mods/a.jar","hashes":{"sha1":"$sum"},"fileSize":${a.size},"downloads":["https://localhost:1/a.jar"]}""",
        )
        val now = Modpacks.update(files, p, two, games, origin(2))
        assertEquals("26.4.1", now.version)
        assertEquals(listOf("a.jar", "b-2.jar.disabled", "c-2.jar", "moj.jar"), mods())
        assertEquals("2", f("config/m.txt").readText())
        assertEquals("fov:7\n", f("options.txt").readText())
        assertEquals("gracza", f("saves/Mapa/level.dat").readText())
        assertTrue(f("saves/Nowa/level.dat").exists() && f("saves/Nowa/region/r.mca").exists())
        assertEquals("2.0", Modpacks.origin(now)!!.number)

        val back = Snapshots.restore(now, Snapshots.list(now).last())
        assertEquals("26.3", back.version)
        assertEquals(listOf("a.jar", "b-1.jar.disabled", "c-5.jar", "moj.jar", "old-1.jar"), mods())
        assertEquals("1.0", Modpacks.origin(back)!!.number)
    }

    @Test
    fun updateThatCannotDownloadChangesNothing() {
        val p = Modpacks.install(files, pack("a", "26.3", "overrides/mods/a.jar" to jar("a")), games, origin(1))
        val before = p.dir.walkTopDown().filter { it.isFile }.associate { it.path to it.readText() }
        val bad = pack("b", "26.4.1", listed = """{"path":"../../x.jar","hashes":{"sha1":"0"},"fileSize":1,"downloads":["https://localhost:1/x"]}""")
        assertThrows(IOException::class.java) { Modpacks.update(files, p, bad, games, origin(2)) }
        assertThrows(Problem::class.java) { Modpacks.update(files, p, pack("c", "1.2.3"), games, origin(2)) }
        assertEquals(before, p.dir.walkTopDown().filter { it.isFile }.associate { it.path to it.readText() })
    }

    @Test
    fun newerPackStaysOnTheGameAndOffersTheNextOne() {
        fun v(id: String, at: String, type: String, vararg on: String) = JSONObject().put("id", id).put("project_id", "AAAAAAAA").put("date_published", at).put("version_type", type).put("game_versions", JSONArray(on.toList())).put("files", JSONArray())
        val o = Modpacks.Origin("AAAAAAAA", "", "x", "x", "2026-02-01")
        val all = listOf(v("beta", "2026-05-01", "beta", "26.3"), v("n", "2026-04-01", "release", "26.4.1"), v("s", "2026-03-01", "release", "26.3"), v("x", "2026-02-01", "release", "26.3"), v("old", "2026-01-01", "release", "26.4.1"))
        assertEquals(listOf("s", "n"), Modpacks.newer(o, all, "26.3", games).map { it.getString("id") })
        assertEquals(emptyList<String>(), Modpacks.newer(o, all.drop(3), "26.3", games).map { it.getString("id") })
        assertEquals(listOf("beta"), Modpacks.newer(o, all.take(1), "26.3", games).map { it.getString("id") })
    }

    private fun curseFile(id: Int, mod: Int, name: String, url: String?, type: Int = 1, sha1: String = "AB$id") = JSONObject().put("id", id).put("modId", mod).put("fileName", name).put("displayName", "").put("releaseType", type)
        .put("fileDate", "2026-01-0$id").put("fileLength", 5).put("downloadUrl", url ?: JSONObject.NULL).put("gameVersions", JSONArray(listOf("26.3", "Fabric", "Client")))
        .put("hashes", JSONArray().put(JSONObject().put("algo", 2).put("value", "md5")).put(JSONObject().put("algo", 1).put("value", sha1)))
        .put("dependencies", JSONArray().put(JSONObject().put("modId", 9).put("relationType", 3)).put(JSONObject().put("modId", 8).put("relationType", 2)))

    @Test
    fun curseForgeLooksLikeModrinth() {
        val v = Curse.version(curseFile(1, 7, "a.jar", "https://edge.forgecdn.net/a.jar"))
        assertEquals("cf:7", v.getString("project_id"))
        assertEquals("""["26.3"]""", v.getJSONArray("game_versions").toString())
        assertEquals("ab1", v.getJSONArray("files").getJSONObject(0).getJSONObject("hashes").getString("sha1"))
        assertEquals(listOf("cf:9"), v.getJSONArray("dependencies").objects().map { it.getString("project_id") })
        assertFalse(Curse.byHand(v))
        assertTrue(Curse.byHand(Curse.version(curseFile(1, 7, "a.jar", null))))

        val all = listOf(curseFile(4, 7, "d", null), curseFile(3, 7, "c", "https://x/c", 2), curseFile(2, 7, "b", "https://x/b"), curseFile(1, 7, "a", "https://x/a")).map(Curse::version)
        assertEquals("2", Mods.newer(all, "ab1")!!.getString("id"))
        assertNull(Mods.newer(all, "ab2"))
        assertNull(Mods.newer(all, "ab4"))
    }

    @Test
    fun curseForgePackListsWhatItsAuthorsKeep() {
        val manifest = JSONObject("""{"manifestType":"minecraftModpack","name":"P","overrides":"overrides","minecraft":{"version":"26.3","modLoaders":[{"id":"neoforge-26.3.1","primary":true}]},
            "files":[{"projectID":7,"fileID":1},{"projectID":12,"fileID":2},{"projectID":13,"fileID":3},{"projectID":14,"fileID":4,"required":false}]}""")
        val (index, hands) = Curse.index(
            manifest, { ids -> assertEquals(listOf(1L, 2L, 3L), ids); listOf(curseFile(1, 7, "a.jar", "https://x/a"), curseFile(2, 12, "p.zip", "https://x/p"), curseFile(3, 13, "c.jar", null)) },
            { listOf(JSONObject("""{"id":7,"name":"A","classId":6}"""), JSONObject("""{"id":12,"name":"P","classId":12}"""), JSONObject("""{"id":13,"name":"C","slug":"cc","classId":6}""")) },
        )
        assertEquals(Loader.NEOFORGE, Loader.of(index.getJSONObject("dependencies")))
        assertEquals(listOf("mods/a.jar", "resourcepacks/p.zip"), index.getJSONArray("files").objects().map { it.getString("path") })
        assertEquals("https://www.curseforge.com/minecraft/mc-mods/cc/download/3", hands.single().page)

        // the player shows the file, found by its sum whatever it is called
        val p = Profiles.create(files, "", "26.3")
        val got = jar("c")
        val sum = File(files, "x").apply { writeBytes(got) }.let(Mods::sha1)
        Hands.add(p, listOf(Hand("cf:13", "C", "c.jar", "", "mods", sum), Hand("cf:14", "D", "d.jar", "", "mods", "0")))
        assertEquals(1, Mods.byHand(files, p, listOf({ got.inputStream() }, { "inny".byteInputStream() })))
        assertTrue(File(p.dir, "mods/c.jar").exists())
        assertEquals(listOf("D"), Hands.of(p).map { it.title })
        assertEquals(setOf("cf:13"), Mods.projects(p))
    }

    @Test
    fun checkFindsWhatStopsTheGame() {
        val p = Profiles.create(files, "", "26.3")
        val dir = File(p.dir, "mods").apply { mkdirs() }
        fun put(name: String, data: ByteArray) = File(dir, name).writeBytes(data)
        put("a.jar", jar("a", more = ""","depends":{"minecraft":">=26.4","brak":"*","lib":">=2","fabric-api":"*","fabric-events-v1":"*","fabricloader":">=99","pakowany":"1.x"},"breaks":{"zly":"<2"}"""))
        put("lib.jar", jar("lib", "1.5+mc26"))
        put("z1.jar", jar("zly", "1.0", ""","jars":[{"file":"META-INF/jars/p.jar"}]""", "META-INF/jars/p.jar" to jar("pakowany", "1.7")))
        put("z2.jar", jar("zly", "1.0"))
        put("off.jar.disabled", jar("off", more = ""","depends":{"nic":"*"}"""))
        put("n.jar", zip("META-INF/neoforge.mods.toml" to "[[mods]]\nmodId=\"n\"\ndisplayName=\"N\"".toByteArray()))
        val all = ModCheck.of(p)
        assertEquals(listOf("brak"), all.map { it.missing }.filter { it.isNotEmpty() })
        assertEquals(all.joinToString("\n") { it.text }, 6, all.size)
        assertEquals(1, all.count { !it.stops })

        // one that is only switched off needs no internet
        put("brak.jar.disabled", jar("brak"))
        assertEquals(emptyList<String>(), ModCheck.add(files, p, ModCheck.of(p).map { it.missing }.filter { it.isNotEmpty() }))
        assertTrue(File(dir, "brak.jar").exists())
    }

    @Test
    fun versionsAreReadTheWayLoadersWriteThem() {
        fun fabric(v: String, r: String) = ModCheck.fits(v, ModCheck.Need("x", Loader.FABRIC, listOf(r)))
        fun maven(v: String, r: String) = ModCheck.fits(v, ModCheck.Need("x", Loader.FORGE, listOf(r)))
        for (r in listOf("*", ">=1.21 <1.22", "~1.21.1", "1.21.x", "^1.20", "1.21.4", ">1.21.3", ">=1.21.4-")) assertEquals(r, true, fabric("1.21.4", r))
        for (r in listOf("<1.21.4", "1.20.x", "~1.20", ">=1.21.5", "1.21")) assertEquals(r, false, fabric("1.21.4", r))
        assertEquals(false, fabric("26.1-rc1", ">=26.1"))
        assertEquals(true, fabric("26.1-rc1", ">=26.1-"))
        assertEquals(false, fabric("26.3-6.9.1", "<=26.3-6.8.6"))
        assertEquals(true, fabric("26.3-6.10.0", ">26.3-6.9.1"))
        assertEquals(true, fabric("1.0-rc1", "<1.0-rc2"))
        assertNull(fabric("dziwna", ">=1"))
        for (r in listOf("[1.21,1.22)", "[1.21.4]", "(,2]", "[1,)", "", "1.0")) assertEquals(r, true, maven("1.21.4", r))
        for (r in listOf("[1.21.5,)", "(1.21.4,)", "[1.20,1.21.4)")) assertEquals(r, false, maven("1.21.4", r))
    }

    @Test
    fun switchingALibraryOffNamesAllThatNeedIt() {
        val p = Profiles.create(files, "", "26.3")
        val dir = File(p.dir, "mods").apply { mkdirs() }
        for ((id, needs) in listOf("lib" to "", "a" to "lib", "b" to "a", "c" to "")) File(dir, "$id.jar").writeBytes(jar(id, more = if (needs.isEmpty()) "" else ""","depends":{"$needs":"*"}"""))
        val mods = Mods.list(p)
        assertEquals(listOf("a", "b"), Mods.dependent(mods, mods.filter { it.id == "lib" }).map { it.id })
        assertEquals(emptyList<String>(), Mods.dependent(mods, mods.filter { it.id == "c" }).map { it.id })
    }

    @Test
    fun anOlderLoaderIsNotTheModsFault() {
        val log = "\t - Mod 'Lithium' (lithium) 0.26.6+mc26.3 requires version 0.19.5 or later of mod 'Fabric Loader' (fabricloader), but only the wrong version is present: 0.19.4!"
        assertTrue("Lithium" in Crash.explain(log)!!)
        assertFalse("Lithium" in Crash.explain(log, pinned = true)!!)
        val quilt = "SlashClient requires version [0.19.5, \u221e) of fabricloader, but only wrong versions are present:"
        assertEquals(Crash.explain(log, pinned = true), Crash.explain(quilt, pinned = true))
    }
}
