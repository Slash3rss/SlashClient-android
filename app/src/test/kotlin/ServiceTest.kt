package pl.slashclient.launcher

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceTest {
    private val files: File = Files.createTempDirectory("files").toFile()
    private val versions = listOf("26.4.1", "26.3")

    private fun put(at: File, text: String = "x") = at.apply { parentFile!!.mkdirs(); writeText(text) }

    private fun pack(vararg inside: Pair<String, String>) = File(files, "in.mrpack").also { f ->
        ZipOutputStream(f.outputStream()).use { z -> for ((n, t) in inside) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }

    @Test
    fun theAccountFromBeforeThereWereManyStaysSignedIn() {
        val old = Saved.read("""{"name":"Ala","uuid":"a","xuid":"1","token":"t","refresh":"r","expiresAt":5}""")
        assertEquals(Account("Ala", "a", "1", "t", "r", 5), old.chosen)
        val two = Saved.read(old.with(Account("Ola", "b", "2", "t2", "r2", 6)).choose("b").json())
        assertEquals("Ola", two.chosen!!.name)
        assertEquals(listOf("Ala", "Ola"), two.all.map { it.name })
        // a renewed session changes the account in place, not who plays
        assertEquals("Ola", two.with(Account("Ala2", "a", "1", "n", "n", 9)).chosen!!.name)
        assertEquals("Ala", two.without("b").chosen!!.name)
        assertNull(two.without("b").without("a").chosen)
    }

    @Test
    fun playTimeAddsUpByDayAndProfile() {
        val p = Profiles.create(files, "Pierwszy", "26.3")
        val today = LocalDate.of(2026, 12, 22)
        PlayTime.add(files, today, p, 30_000, true)
        PlayTime.add(files, today, p, 30_000, false)
        PlayTime.add(files, today.minusDays(1), Profiles.create(files, "Drugi", "26.3"), 10_000, true)
        PlayTime.add(files, today.minusDays(3), p, 1000, true)
        put(File(files, "playtime/2026-12-20.json"), "")
        val days = PlayTime.days(files).filter { it.ms > 0 }
        assertEquals(listOf(1000L, 10_000L, 60_000L), days.map { it.ms })
        assertEquals(2, PlayTime.streak(days, today))
        assertEquals(2, PlayTime.streak(days, today.plusDays(1)))
        assertEquals(0, PlayTime.streak(days, today.plusDays(2)))
        assertEquals("Pierwszy 61000 2", PlayTime.byProfile(days).values.first().let { "${it.name} ${it.ms} ${it.games}" })
        assertEquals("2 h 05 min", PlayTime.text(125 * 60_000L))
    }

    @Test
    fun aCopyHasModsButWorldsOnlyWhenAsked() {
        val old = Profiles.save(Profile(Install.shared(files), "26.3", "Stary", false, "block:stone", 3072))
        for (f in listOf("client.jar", "assets/a", "libraries/l", "mods/m.jar", "saves/w/level.dat", "logs/latest.log")) put(File(old.dir, f))
        val copy = Profiles.duplicate(files, versions, old, false)
        assertEquals(setOf("mods", "profile.json"), copy.dir.list()!!.toSet())
        assertEquals(copy, Profiles.all(files, versions).last())
        assertEquals("block:stone 3072", "${copy.icon} ${copy.memory}")
        val second = Profiles.duplicate(files, versions, old, true)
        assertTrue(File(second.dir, "saves/w/level.dat").exists() && second.name != copy.name)
        // a copy that fails leaves nothing behind
        assertThrows(IOException::class.java) { Profiles.build(files, old) { put(File(it, "a")); throw IOException() } }
        assertEquals(3, Profiles.all(files, versions).size)
        assertFalse(File(files, "profile.part").exists())
    }

    @Test
    fun aProfileGoesToAFileAndBack() {
        val p = Profiles.save(Profiles.create(files, "Moje: mody", "26.3").copy(icon = "custom"))
        for (f in listOf("mods/a.jar", "mods/off.jar.disabled", "mods/slashclient-hud.jar", "mods/fabric-api-1.jar", "config/a.json", "saves/w/level.dat", "servers.dat", ".slashclient/icon.webp")) put(File(p.dir, f), f)
        put(File(p.dir, "options.txt"), "lang:pl_pl\nrenderDistance:32\npreferredGraphicsBackend:\"vulkan\"\n")
        val out = File(files, "out.mrpack")
        ProfilePack.write(p, "0.20.1", false, out.outputStream()) { emptyMap() }
        ZipFile(out).use { z ->
            val names = z.entries().asSequence().map { it.name }.toSet()
            assertEquals(
                setOf("overrides/mods/a.jar", "overrides/mods/fabric-api-1.jar", "overrides/config/a.json", "overrides/servers.dat", "overrides/options.txt", "overrides/.slashclient/icon.webp", "slashclient.profile.json", "modrinth.index.json"), names,
            )
            val index = JSONObject(String(z.getInputStream(z.getEntry("modrinth.index.json")).readBytes()))
            assertEquals("0.20.1", index.getJSONObject("dependencies").getString("fabric-loader"))
            assertFalse("vulkan" in String(z.getInputStream(z.getEntry("overrides/options.txt")).readBytes()))
        }
        val read = ProfilePack.open(out, versions)
        assertEquals("Moje: mody 1 0", "${read.name} ${read.mods} ${read.worlds}")
        val back = ProfilePack.import(files, read, listOf("Moje: mody")) { _, _ -> }
        assertEquals("Moje: mody (2) 26.3 custom", "${back.name} ${back.version} ${back.icon}")
        assertEquals("mods/a.jar", File(back.dir, "mods/a.jar").readText())
        assertEquals(mapOf("lang" to "pl_pl"), Options.read(File(back.dir, "options.txt")))
        assertTrue(back.picture.exists() && !File(back.dir, "mods/fabric-api-1.jar").exists())

        ProfilePack.write(p, "0.20.1", true, out.outputStream()) { sums -> sums.associateWith { "https://cdn.modrinth.com/$it" } }
        val linked = ProfilePack.open(out, versions)
        assertEquals(listOf("mods/a.jar"), linked.links.map { it.getString("path") })
        assertEquals(1, linked.worlds)
    }

    @Test
    fun packsThatCannotRunHereSayWhy() {
        fun index(needs: String, more: String = "") = "modrinth.index.json" to """{"name":"P","files":[$more],"dependencies":{$needs}}"""
        fun refused(f: File) = assertThrows(Problem::class.java) { ProfilePack.open(f, versions) }.message!!
        assertEquals(Loader.NEOFORGE.kind, ProfilePack.open(pack(index(""""minecraft":"26.3","neoforge":"1"""")), listOf("26.3")).kind)
        assertTrue("1.21.4" in refused(pack(index(""""minecraft":"1.21.4","fabric-loader":"1""""))))
        refused(pack("manifest.json" to "{}"))
        refused(put(File(files, "x"), "nie zip"))
        // nothing gets out of the new profile's folder, and a failed one does not stay
        val good = """"minecraft":"26.3","fabric-loader":"1""""
        val evil = pack(index(good), "overrides/../../evil" to "x")
        assertThrows(IOException::class.java) { ProfilePack.import(files, ProfilePack.open(evil, versions), emptyList()) { _, _ -> } }
        val link = pack(index(good, """{"path":"../../evil","hashes":{"sha1":"0"},"downloads":["https://localhost/x"],"fileSize":1}"""))
        assertThrows(IOException::class.java) { ProfilePack.import(files, ProfilePack.open(link, versions), emptyList()) { _, _ -> } }
        assertFalse(File(files, "evil").exists() || File(files.parentFile, "evil").exists())
        assertEquals(0, Profiles.all(files, versions).size)
    }

    @Test
    fun cleaningTakesOnlyDownloadedFilesNobodyUses() {
        for (f in listOf("game/client.jar", "game/saves/w/level.dat", "game/mods/m.jar", "game/libraries/old.jar", "game/libraries/both.jar", "game/assets/objects/aa/aa1", "game/assets/skins/s", "versions/26.4.1/client.jar", "versions/26.4/client.jar", "versions/26.4/saves/w/level.dat")) put(File(files, f))
        val used = mapOf("26.4.1" to listOf("x 1 client.jar http://h", "x 1 libraries/both.jar http://h").map(::GameFile))
        assertEquals(
            setOf("game/client.jar", "versions/26.4/client.jar", "game/libraries/old.jar", "game/assets/objects/aa/aa1"),
            Storage.unused(files, used).map { it.relativeTo(files).invariantSeparatorsPath }.toSet(),
        )
    }

    @Test
    fun crashesAreExplained() {
        fun why(log: String) = Crash.explain("[main/INFO]: ok\n$log\n\tat x.y(Z.java)")
        val missing = why("\t - Mod 'REI' (roughlyenoughitems) 6.0+b requires any version of mod architectury, which is missing!")!!
        assertTrue(missing, "REI" in missing && "architectury" in missing)
        val wrong = why("\t - Mod 'Iris' (iris) 1.8 requires version 0.6 or later of mod 'Sodium' (sodium), but only the wrong version is present: 0.5.8!")!!
        assertTrue(wrong, "Iris" in wrong && "Sodium" in wrong && "0.5.8" in wrong)
        val game = why("\t - Mod 'Stary' (stary) 1.0 requires version 1.21.4 of 'Minecraft' (minecraft), but only the wrong version is present: 26.3!")!!
        assertTrue(game, "Stary" in game && "Minecraft" in game && "26.3" !in game)
        val fight = why("\t - Mod 'A' (a) 1 is incompatible with any version of mod 'B' (b), yet a conflicting version is present: 2!")!!
        assertTrue(fight, "A" in fight && "B" in fight)
        assertTrue("jade" in why("java.lang.RuntimeException: Could not execute entrypoint stage 'client' due to errors, provided by 'jade' at 'snownee.jade.X'!")!!)
        assertTrue("lithium" in why("org.spongepowered.asm.mixin.transformer.throwables.MixinTransformerError: x\nMixin apply for mod lithium failed lithium.mixins.json:a from mod lithium -> net.minecraft.X")!!)
        assertTrue(why("java.lang.OutOfMemoryError: Java heap space") != null)
        assertNull(why("java.lang.IllegalStateException: hm"))
    }
}
