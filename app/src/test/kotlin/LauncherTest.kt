package pl.slashclient.launcher

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherTest {
    private val dir: File = Files.createTempDirectory("slash").toFile().apply { deleteOnExit() }

    private fun zip(vararg files: Pair<String, String>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, t) in files) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    @Test
    fun optionsKeepWhatThePlayerChanged() {
        val f = File(dir, "options.txt")
        Options.beforeStart(f, true, "26.3")
        assertEquals("pl_pl", Options.read(f)["lang"])
        f.writeText("lang:en_us\nmaxFps:120\nstartedCleanly:false\nkey_key.jump:key.keyboard.space\npreferredGraphicsBackend:\"opengl\"\n")
        Options.beforeStart(f, true, "26.3")
        val o = Options.read(f)
        assertEquals("en_us", o["lang"])
        assertEquals("120", o["maxFps"])
        assertEquals("true", o["startedCleanly"])
        assertEquals("\"vulkan\"", o["preferredGraphicsBackend"])
        assertEquals("key.keyboard.space", o["key_key.jump"])
    }

    @Test
    fun limitSetBeforeTheFirstGameLeavesTheOtherDefaults() {
        val f = File(dir, "options.txt")
        Options.change(f, mapOf("maxFps" to "30"))
        Options.beforeStart(f, false, "26.3")
        assertEquals("30", Options.read(f)["maxFps"])
        assertEquals("en_us", Options.read(f)["lang"])
        // the oldest games stop at a language they do not know
        Options.beforeStart(f, false, "1.8.9")
        assertEquals("en_US", Options.read(f)["lang"])
        Options.beforeStart(f, true, "1.8.9")
        assertEquals("en_US", Options.read(f)["lang"])
    }

    @Test
    fun missingFilesAreFoundBySize() {
        File(dir, "a").writeText("12345")
        val files = listOf("x 5 a http://h/a", "x 6 a http://h/a", "x 1 b http://h/b").map(::GameFile)
        assertEquals(listOf(6L, 1L), Install.missing(dir, Profile(dir, "26.3", "", false), files).map { it.size })
    }

    @Test
    fun profilesShareTheGameButNotWorlds() {
        val old = Profile(File(dir, "game"), "26.3", "a", false)
        val new = Profile(File(dir, "profiles/1"), "26.4.1", "b", false)
        assertEquals(File(dir, "game/assets/objects/ab"), Install.place(dir, new, "assets/objects/ab"))
        assertEquals(File(dir, "game/client.jar"), Install.place(dir, old, "client.jar"))
        assertEquals(File(dir, "versions/26.4.1/client.jar"), Install.place(dir, new, "client.jar"))
        assertEquals(File(dir, "profiles/1/mods/x.jar"), Install.place(dir, new, "mods/x.jar"))
        assertEquals(listOf("26.10", "26.4.1", "26.4", "26.3"), listOf("26.3", "26.4.1", "26.10", "26.4").sortedWith(compareByDescending(Install.versionOrder) { it }))
    }

    @Test
    fun worldsFromBeforeProfilesBecomeOne() {
        val files = Files.createTempDirectory("files").toFile()
        val versions = listOf("26.4.1", "26.3")
        File(files, "game/saves/w").mkdirs()
        File(files, "game/options.txt").writeText("lang:pl_pl")
        // only the game of a version, which other profiles use, is no profile
        File(files, "versions/26.4.1").mkdirs()
        File(files, "versions/26.4.1/client.jar").writeText("x")
        val first = Profiles.all(files, versions).single()
        assertEquals("26.3 Minecraft 26.3", "${first.version} ${first.name}")
        val second = Profiles.create(files, " Z modami ", "26.4.1")
        assertEquals(listOf("Minecraft 26.3", "Z modami"), Profiles.all(files, versions).map { it.name })
        Profiles.rename(first, "Stary")
        val gone = Profiles.delete(Profiles.all(files, versions).first { it.name == "Stary" })
        assertTrue(gone.deleted && File(files, "game/saves/w").exists())
        File(files, "game/client.jar").writeText("x")
        File(files, "game/assets").mkdirs()
        Profiles.erase(files, gone)
        assertTrue(File(files, "game/client.jar").exists() && File(files, "game/assets").exists() && !File(files, "game/saves").exists())
        Profiles.erase(files, second)
        assertEquals(0, Profiles.all(files, versions).size)
        assertTrue(second.dir.list()!!.isEmpty() && File(files, "versions/26.4.1/client.jar").exists())
    }

    @Test
    fun modsAreListedAndSwitched() {
        val p = Profiles.create(Files.createTempDirectory("files").toFile(), "", "26.3")
        File(p.dir, "mods").mkdirs()
        File(p.dir, "mods/a.jar").writeBytes(zip("fabric.mod.json" to """{"id":"a","name":"Ala","version":"1"}"""))
        File(p.dir, "mods/fabric-api-1.jar").writeBytes(zip("fabric.mod.json" to """{"id":"fabric-api"}"""))
        File(p.dir, "mods/zly.jar").writeText("nie zip")
        assertEquals(listOf("Ala", "zly.jar"), Mods.list(p).map { it.name })
        Mods.turn(Mods.list(p).first(), false)
        assertTrue(!Mods.list(p).first().on && File(p.dir, "mods/a.jar.disabled").exists())
    }

    @Test
    fun everyActionIsOnTheScreenOrInThePanel() {
        val buttons = Button.defaults()
        val reachable = (buttons + Button.rest(buttons)).map { it.code }
        assertEquals(Button.actions.map { it.first }.toSet(), reachable.toSet() - Button.MORE)
        assertEquals(reachable.size, reachable.toSet().size)
    }

    @Test
    fun worldGoesOutAndBackWithoutWritingOverAnother() {
        val saves = File(dir, "saves")
        val w = File(saves, "Mój świat/region").apply { mkdirs() }.parentFile!!
        File(w, "level.dat").writeText("L")
        File(w, "region/r.0.0.mca").writeText("R")
        File(w, "session.lock").writeText("x")
        val out = ByteArrayOutputStream().also { Worlds.export(w, it) }.toByteArray()
        assertEquals("Mój świat (2)", Worlds.import(saves) { ByteArrayInputStream(out) })
        assertEquals("R", File(saves, "Mój świat (2)/region/r.0.0.mca").readText())
        assertFalse(File(saves, "Mój świat (2)/session.lock").exists())
        assertEquals("L", File(w, "level.dat").readText())
    }

    @Test
    fun zipCannotLeaveItsFolder() {
        val saves = File(dir, "saves")
        val bad = zip("w/level.dat" to "L", "w/../../../evil" to "E")
        assertThrows(IOException::class.java) { Worlds.import(saves) { ByteArrayInputStream(bad) } }
        assertFalse(File(dir, "../evil").exists())
        assertTrue(saves.listFiles().orEmpty().isEmpty())
        assertThrows(Problem::class.java) { Worlds.import(saves) { ByteArrayInputStream(zip("a.txt" to "x")) } }
    }

    @Test
    fun logLosesTokens() {
        val log = Game.clean("--accessToken, abc123 x\nBearer eyJhbGci.eyJzdWIi.sig-1_2 end")
        assertFalse(log, "abc123" in log || "eyJ" in log || "sig-1_2" in log)
        assertTrue("end" in log)
    }

    @Test
    fun buttonsSurviveSaving() {
        val b = Button.load(Button.save(Button.defaults()))
        assertEquals(Button.defaults().map { it.code to it.label }, b.map { it.code to it.label })
        assertEquals(Button.defaults().size, Button.load("broken").size)
    }

    @Test
    fun accountHelpers() {
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", Accounts.dashed("069a79f444e94726a5befca90e38aaf5"))
        assertTrue(Accounts.xstsProblem(2148916233, 401).message!!.contains("Xbox"))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Install.hex(java.security.MessageDigest.getInstance("SHA-1").digest("abc".toByteArray())))
    }
}
