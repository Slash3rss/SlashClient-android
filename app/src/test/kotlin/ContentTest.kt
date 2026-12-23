package pl.slashclient.launcher

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentTest {
    private val files: File = Files.createTempDirectory("content").toFile()
    private val games = listOf("26.4.1", "26.3")

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, b) in files) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private fun jar(id: String) = zip("fabric.mod.json" to """{"id":"$id","name":"$id","version":"1"}""".toByteArray())

    private fun pack(index: String, vararg more: Pair<String, ByteArray>) = File(files, "p.mrpack").apply { writeBytes(zip("modrinth.index.json" to index.toByteArray(), *more)) }

    @Test
    fun modpackBecomesAProfileWithoutOurMods() {
        val first = Profiles.create(files, "a", "26.3")
        val p = Modpacks.install(files, pack(
            """{"name":" Moja paczka ","files":[{"path":"mods/s.jar","env":{"client":"unsupported"},"downloads":["https://x/s.jar"]},
               {"path":"mods/fa.jar","hashes":{"sha1":"0"},"fileSize":1,"downloads":["https://cdn.modrinth.com/data/P7dR8mSH/versions/1/fa.jar"]}],
               "dependencies":{"minecraft":"26.3","fabric-loader":"0.20.1"}}""",
            "client-overrides/config/a.txt" to "gracz".toByteArray(), "overrides/config/a.txt" to "wspolne".toByteArray(),
            "overrides/mods/ok.jar" to jar("ok"), "overrides/mods/inna-nazwa.jar" to jar("fabric-api"), "overrides/mods/slashclient-hud-26.3.jar" to jar("x"),
            "overrides/profile.json" to """{"deleted":true}""".toByteArray(), "overrides/x/../installed" to "1".toByteArray(), "server-overrides/b.txt" to "x".toByteArray(),
        ), games)
        assertEquals(listOf("a", "Moja paczka"), Profiles.all(files, games).map { it.name })
        assertFalse(p.deleted || p.dir == first.dir || File(p.dir, "installed").exists() || File(p.dir, "b.txt").exists())
        assertEquals("gracz", File(p.dir, "config/a.txt").readText())
        assertEquals(listOf("ok.jar"), File(p.dir, "mods").list()!!.toList())
        assertFalse(File(files, "modpack.part").exists())
    }

    @Test
    fun modpackThatDoesNotFitLeavesNothing() {
        fun index(needs: String, path: String = "mods/a.jar") = """{"name":"x","files":[{"path":"$path","hashes":{"sha1":"0"},"fileSize":1,"downloads":["https://x/a"]}],"dependencies":{$needs}}"""
        val fabric = """"minecraft":"26.3","fabric-loader":"1""""
        assertTrue("Forge" in assertThrows(Problem::class.java) { Modpacks.install(files, pack(index(""""minecraft":"1.16.5","forge":"1"""")), games + "1.16.5") }.message!!)
        assertTrue("1.21.4" in assertThrows(Problem::class.java) { Modpacks.install(files, pack(index(""""minecraft":"1.21.4","fabric-loader":"1"""")), games) }.message!!)
        assertThrows(IOException::class.java) { Modpacks.install(files, pack(index(fabric, "../../evil")), games) }
        assertThrows(IOException::class.java) { Modpacks.install(files, pack("""{"files":[],"dependencies":{$fabric}}""", "overrides/../../evil" to ByteArray(1)), games) }
        assertThrows(Problem::class.java) { Modpacks.install(files, File(files, "n.mrpack").apply { writeText("nie zip") }, games) }
        assertTrue(Profiles.all(files, games).isEmpty() && !File(files, "modpack.part").exists())
    }

    @Test
    fun shadersAndDatapacksGoToTheirOwnPlaces() {
        val p = Profiles.create(files, "", "26.3")
        val shader = zip("shaders/final.fsh" to ByteArray(1))
        val datapack = zip("pack.mcmeta" to """{"pack":{"pack_format":1,"description":"d"}}""".toByteArray(), "data/a/x.json" to ByteArray(1))
        val pack = zip("pack.mcmeta" to """{"pack":{"pack_format":1,"description":"d"}}""".toByteArray())
        val world = Mods.within(p, File(p.dir, "saves/Swiat").apply { mkdirs() })
        Mods.add(files, p, Kind.SHADERS, "Ladny.zip") { shader.inputStream() }
        Mods.add(files, world, Kind.DATAPACKS, "Dane.zip") { datapack.inputStream() }
        assertEquals(listOf("Ladny"), Mods.list(p, Kind.SHADERS).map { it.name })
        assertEquals(listOf("Dane"), Mods.list(world, Kind.DATAPACKS).map { it.name })
        assertTrue(File(p.dir, "shaderpacks/Ladny.zip").exists() && File(p.dir, "saves/Swiat/datapacks/Dane.zip").exists())
        assertThrows(Problem::class.java) { Mods.add(files, p, Kind.SHADERS, "x.zip") { datapack.inputStream() } }
        assertThrows(Problem::class.java) { Mods.add(files, world, Kind.DATAPACKS, "x.zip") { pack.inputStream() } }
    }

    @Test
    fun packsAreListedAndStayOnAfterAnUpdate() {
        val p = Profiles.create(files, "", "26.3")
        val dir = File(p.dir, "resourcepacks").apply { mkdirs() }
        File(dir, "Ladna 1.0.zip").writeBytes(zip("pack.mcmeta" to """{"pack":{"pack_format":1,"description":"§aOpis\nx"}}""".toByteArray()))
        File(dir, "folder").mkdirs()
        File(dir, "folder/pack.mcmeta").writeText("""{"pack":{"description":{"text":"x"}}}""")
        File(dir, "notatki.txt").writeText("x")
        assertEquals(listOf("folder", "Ladna 1.0"), Mods.list(p, Kind.PACKS).map { it.name })
        assertEquals("Opis x", Mods.list(p, Kind.PACKS).last().version)
        File(p.dir, "options.txt").writeText("resourcePacks:[\"vanilla\",\"file/Ladna 1.0.zip\"]\nlang:pl_pl\n")
        Mods.keepOn(p, "Ladna 1.0.zip", "Ladna 1.1.zip")
        assertEquals("[\"vanilla\",\"file/Ladna 1.1.zip\"]", Options.read(File(p.dir, "options.txt"))["resourcePacks"])
    }

    @Test
    fun worldComesBackAndThePresentOneStays() {
        val p = Profiles.create(files, "", "26.3")
        val w = File(p.dir, "saves/Mój świat").apply { mkdirs() }
        val level = File(w, "level.dat").apply { writeText("stary") }
        Worlds.backup(p, w)
        level.writeText("nowy")
        val b = Worlds.backups(p).single()
        assertEquals("Mój świat", b.world)
        assertEquals("Mój świat (2)", Worlds.restore(p, b, false))
        assertEquals("nowy", level.readText())
        assertEquals("Mój świat", Worlds.restore(p, b, true))
        assertEquals("stary", level.readText())
        assertEquals(1, File(p.dir, "saves").listFiles()!!.count { File(it, "level.dat").readText() == "nowy" })
        assertEquals(3, File(p.dir, "saves").list()!!.size)
    }

    /** Laid out like the mod's AviWriter does it. */
    @Test
    fun clipGivesItsFramesAlsoWhenCutShort() {
        fun chunk(id: String, data: ByteArray) = ByteBuffer.allocate(8 + data.size + data.size % 2).order(ByteOrder.LITTLE_ENDIAN).put(id.toByteArray()).putInt(data.size).put(data).array()
        val head = chunk("LIST", "hdrl".toByteArray() + chunk("avih", ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN).putInt(50_000).array()))
        val movi = chunk("LIST", "movi".toByteArray() + chunk("00dc", byteArrayOf(1, 2, 3)) + chunk("00dc", byteArrayOf(4, 5)))
        val all = chunk("RIFF", "AVI ".toByteArray() + head + movi + chunk("idx1", ByteArray(32)))
        val f = File(files, "a.avi").apply { writeBytes(all) }
        Clip(f).use {
            assertEquals(50L, it.frameMs)
            assertEquals(2, it.frames.size)
            assertArrayEquals(byteArrayOf(1, 2, 3), it.frame(0))
            assertArrayEquals(byteArrayOf(4, 5), it.frame(1))
        }
        f.writeBytes(all.copyOf(all.size - 41))
        Clip(f).use { assertEquals(1, it.frames.size) }
        f.writeText("nie film")
        Clip(f).use { assertEquals(0, it.frames.size) }
    }
}
