package pl.slashclient.launcher

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileOptionsTest {
    private val files: File = Files.createTempDirectory("files").toFile()
    private var clock = 1_700_000_000_000

    /** Written at a time of its own, as the phone's clock would do it. */
    private fun put(at: File, text: String) = at.apply { parentFile!!.mkdirs(); writeText(text); setLastModified(System.currentTimeMillis() + 5000) }
    private fun profile(name: String, version: String = "26.3") = Profiles.save(Profiles.create(files, name, version).copy(shared = true))
    private fun options(p: Profile) = Options.read(File(p.dir, "options.txt"))
    private fun servers(f: File) = ServerFile.entries(f.readBytes())!!.map { it.first }
    /** The start of a game, after which nothing is newer than its mark. */
    private fun start(all: List<Profile>, p: Profile) {
        Sync.before(files, all, p)
        for (one in all) File(one.dir, ".slashclient/synced").let { if (it.exists()) it.setLastModified(System.currentTimeMillis() + 5000) }
        clock++
    }
    private fun later(f: File) = f.setLastModified(System.currentTimeMillis() + 10_000 + clock % 1000 * 1000)

    @Test
    fun whatAProfileIsStaysAfterReading() {
        val p = Profiles.save(Profiles.create(files, "P", "26.3").copy(account = "u", kind = Profile.NO_HUD, weak = "light", shared = true, packs = true))
        assertEquals(p, Profiles.all(files, listOf("26.3")).single())
        val moved = Profiles.toVersion(Profiles.create(files, "", "26.3"), "26.4")
        assertEquals("Minecraft 26.4 26.4", "${moved.name} ${moved.version}")
        // the oldest profile lies in a folder named after its version, and can move all the same
        val old = Profiles.save(Profile(Install.shared(files), "26.3", "Stary", false))
        Profiles.toVersion(old, "26.4")
        assertEquals("26.4", Profiles.all(files, listOf("26.4", "26.3")).first { it.name == "Stary" }.version)
        assertTrue(p.copy(kind = Profile.PLAIN).plain && !p.plain && p.copy(version = "1.8.9").plain)
        assertEquals("u", Saved(listOf(Account("A", "a", "", "", "", 0), Account("U", "u", "", "", "", 0)), "a").playing(p)!!.uuid)
        assertEquals("a", Saved(listOf(Account("A", "a", "", "", "", 0)), "a").playing(p)!!.uuid)
    }

    @Test
    fun settingsAndServersGoRoundTheProfilesThatShareThem() {
        val a = profile("A")
        val b = profile("B")
        val alone = Profiles.create(files, "C", "26.3")
        put(File(a.dir, "options.txt"), "fov:0.5\nresourcePacks:[\"a\"]\nkey_x:1\n")
        File(a.dir, "servers.dat").writeBytes(ServerFile.add(null, "Jeden", "one.pl")!!)
        put(File(b.dir, "options.txt"), "fov:0.1\nresourcePacks:[\"b\"]\nmine:2\n")
        File(b.dir, "servers.dat").writeBytes(ServerFile.add(null, "Dwa", "two.pl")!!)
        put(File(alone.dir, "options.txt"), "fov:0.9\n")
        val all = listOf(a, b, alone)
        start(all, a) // the first one gives its own
        start(all, b)
        assertEquals(mapOf("fov" to "0.5", "resourcePacks" to "[\"b\"]", "key_x" to "1", "mine" to "2"), options(b))
        assertEquals(listOf("one.pl", "two.pl"), servers(File(b.dir, "servers.dat")))
        assertTrue(File(b.dir, "options.txt.bak").readText().contains("fov:0.1"))
        // changed in B's game, seen in A's
        File(b.dir, "options.txt").let { it.writeText("fov:0.7\nresourcePacks:[\"b\"]\n"); later(it) }
        File(b.dir, "servers.dat").let { it.writeBytes(ServerFile.add(it.readBytes(), "Trzy", "three.pl")!!); later(it) }
        start(all, a)
        assertEquals("0.7", options(a)["fov"])
        assertEquals("[\"a\"]", options(a)["resourcePacks"])
        assertEquals("1", options(a)["key_x"])
        assertEquals(listOf("one.pl", "two.pl", "three.pl"), servers(File(a.dir, "servers.dat")))
        // a list the game was cut off writing takes nothing away
        File(a.dir, "servers.dat").let { f -> f.writeBytes(f.readBytes().copyOf(20)); later(f) }
        start(all, a)
        assertEquals(3, servers(File(a.dir, "servers.dat")).size)
        Sync.before(files, all, alone)
        assertEquals(mapOf("fov" to "0.9"), options(alone))
        assertNull(ServerFile.entries(byteArrayOf(10, 0)))
    }

    @Test
    fun theModeForSlowerPhonesGivesTheSettingsBack() {
        val dir = Profiles.create(files, "P", "26.3").dir
        val f = put(File(dir, "options.txt"), "renderDistance:20\nfov:0.5\n")
        Weak.apply(dir, "light")
        assertEquals("8", Options.read(f)["renderDistance"])
        Options.change(f, mapOf("renderDistance" to "12"))
        Weak.apply(dir, "light") // the player's change in the game stays
        assertEquals("12", Options.read(f)["renderDistance"])
        Weak.apply(dir, "lighter")
        assertEquals("6 60", Options.read(f).let { "${it["renderDistance"]} ${it["maxFps"]}" })
        Weak.apply(dir, "")
        assertEquals(mapOf("renderDistance" to "20", "fov" to "0.5"), Options.read(f))
        assertEquals("lighter light ", listOf(4L, 6L, 8L).joinToString(" ") { Weak.fitting((it shl 30) - (400L shl 20)) })
    }

    @Test
    fun copiesOfModsBringThemBack() {
        val p = Profiles.create(files, "P", "26.3")
        put(File(p.dir, "mods/a.jar"), "a1")
        put(File(p.dir, "config/a.json"), "{}")
        put(File(p.dir, "saves/w/level.dat"), "w")
        val s = Snapshots.make(p, "x", 1)
        put(File(p.dir, "mods/a.jar"), "a2")
        put(File(p.dir, "mods/b.jar"), "b")
        put(File(p.dir, "scripts/s.js"), "s")
        for (n in 2L..5L) Snapshots.make(p, "n", n)
        val back = Snapshots.restore(Profiles.toVersion(p, "26.4"), s) // the oldest of five, which the new one pushes out
        assertEquals("26.3", back.version)
        assertEquals("a1", File(p.dir, "mods/a.jar").readText())
        assertFalse(File(p.dir, "mods/b.jar").exists() || File(p.dir, "scripts").exists())
        assertTrue(File(p.dir, "saves/w/level.dat").exists() && File(p.dir, "config/a.json").exists())
        val all = Snapshots.list(p)
        assertEquals(5, all.size)
        assertEquals("a2", File(all[0].dir, "files/mods/a.jar").readText())
        assertFalse(File(Profiles.duplicate(files, listOf("26.3"), back, false).dir, Snapshots.FOLDER).exists())
    }

    @Test
    fun aMoveThatFailsLeavesTheProfileAsItWas() {
        val p = Profiles.create(files, "P", "26.3")
        put(File(p.dir, "mods/a.jar"), "a1")
        put(File(p.dir, "saves/w/level.dat"), "w")
        val bad = Update("a.jar", "x", JSONObject("""{"files":[{"filename":"a.jar","primary":true,"size":2,"url":"http://x","hashes":{"sha1":"0"}}]}"""))
        assertThrows(java.io.IOException::class.java) { Moves.run(files, p, Move("26.4", listOf(bad), 0, emptyList(), emptyList()), true) }
        assertEquals("26.3 a1", Profiles.all(files, listOf("26.3", "26.4")).single().version + " " + File(p.dir, "mods/a.jar").readText())
        fun jar(name: String, needs: String) = java.util.zip.ZipOutputStream(File(p.dir, "mods/$name.jar").outputStream()).use { it.putNextEntry(java.util.zip.ZipEntry("fabric.mod.json")); it.write("""{"id":"$name","depends":{"minecraft":"*"$needs}}""".toByteArray()) }
        File(p.dir, "mods/a.jar").delete()
        jar("lib", ""); jar("one", ""","lib":"*""""); jar("two", ""","one":"*""""); jar("free", "")
        val mod = Mods.list(p).first { it.id == "lib" }
        val (moved, off) = Moves.run(files, p, Move("26.4", emptyList(), 0, listOf(mod), emptyList()), true)
        assertEquals("26.4 lib one two", "${moved.version} ${off.joinToString(" ")}")
        assertEquals(listOf("free"), Mods.list(moved).filter { it.on }.map { it.id })
        assertTrue(Worlds.backups(moved).isNotEmpty())
    }

    @Test
    fun commonPacksNeverReplaceOneAnother() {
        val a = Profiles.create(files, "A", "26.3").copy(packs = true)
        val b = Profiles.create(files, "B", "26.3").copy(packs = true)
        put(File(a.dir, "resourcepacks/x.zip"), "a")
        put(File(b.dir, "resourcepacks/X.zip"), "b")
        put(File(b.dir, "resourcepacks/y/pack.mcmeta"), "y")
        SharedPacks.join(files, a)
        SharedPacks.join(files, b)
        val there = File(SharedPacks.of(files, a).dir, "resourcepacks")
        assertEquals(setOf("x.zip", "y"), there.list()!!.toSet())
        assertEquals("a", File(there, "x.zip").readText())
        assertTrue(File(b.dir, "resourcepacks/X.zip").exists())
    }
}
