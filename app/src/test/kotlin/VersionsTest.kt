package pl.slashclient.launcher

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VersionsTest {
    @get:Rule
    val folder = TemporaryFolder()
    private val now = listOf("26.4.1", "26.4", "26.3")

    @Test
    fun olderVersionsAreToldApart() {
        assertEquals(listOf("1.19.4", "1.20"), (now + listOf("26.2", "1.21.11", "1.20.1", "1.19.4", "1.20", "26.10")).filter(Install::older))
        assertNull(Install.unsupported("26.3", now))
        assertTrue(listOf("1.19.4", "26.4.1").all { it in Install.unsupported("1.19.4", now)!! })
        assertTrue(Install.unsupported("1.19.4", now) != Install.unsupported("27.1", now)!!.replace("27.1", "1.19.4"))
        assertEquals(mapOf("26" to listOf("26.2", "26.1.2"), "1.21" to listOf("1.21.11", "1.21.1"), "1.20" to listOf("1.20.1")), Install.lines(listOf("26.2", "26.1.2", "1.21.11", "1.21.1", "1.20.1")))
    }

    @Test
    fun brokenFabricCopiesGoAndWholeOnesStay() {
        val dir = folder.newFolder()
        val mod = java.io.File(dir, "mods/a.jar").apply { parentFile!!.mkdirs(); writeText("the player's") }
        val good = java.io.File(dir, ".fabric/processedMods/a.jar").apply { parentFile!!.mkdirs() }
        ZipOutputStream(good.outputStream()).use { it.putNextEntry(ZipEntry("a")); it.closeEntry() }
        Game.mendFabric(dir)
        assertTrue(good.exists())
        java.io.File(dir, ".fabric/remappedJars/client.jar").apply { parentFile!!.mkdirs(); writeText("") }
        Game.mendFabric(dir)
        assertTrue(!java.io.File(dir, ".fabric").exists() && mod.exists())
        Game.mendFabric(folder.newFolder())
    }

    @Test
    fun benchmarkWorldFitsTheGame() {
        assertEquals(listOf("benchmark-old.zip", "benchmark-old.zip", "benchmark-26.1.zip", "benchmark.zip", "benchmark.zip"), listOf("1.20.1", "1.21.11", "26.1.2", "26.2", "26.4.1").map(Benchmark::template))
    }

    @Test
    fun indexNamesEveryFileOnce() {
        val index = folder.newFile()
        index.writeText("""{"objects":{"a.ogg":{"hash":"ab12","size":5},"b.ogg":{"hash":"ab12","size":5},"c.json":{"hash":"cd34","size":7}}}""")
        val all = Install.objects(index, index.length())
        assertEquals(setOf("assets/objects/ab/ab12 ab12 5 https://resources.download.minecraft.net/ab/ab12", "assets/objects/cd/cd34 cd34 7 https://resources.download.minecraft.net/cd/cd34"), all.map { "${it.path} ${it.sha1} ${it.size} ${it.url}" }.toSet())
        assertEquals(2, all.size)
        // cut short: as if it was not there, so it is downloaded again
        assertEquals(0, Install.objects(index, index.length() + 1).size)
    }

    @Test
    fun ourModIsPutTogetherFromSharedParts() {
        val parts = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z -> for ((n, t) in listOf("1" to "one", "2" to "other version's", "3" to "three")) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        }.toByteArray()
        val jar = folder.root.resolve("mods/slashclient-hud.jar")
        Install.putHud(ByteArrayInputStream(parts), listOf("3 fabric.mod.json", "1 assets/a b.png", "1 assets/copy.png"), jar)
        ZipFile(jar).use { z -> assertEquals(mapOf("fabric.mod.json" to "three", "assets/a b.png" to "one", "assets/copy.png" to "one"), z.entries().asSequence().associate { it.name to String(z.getInputStream(it).readBytes()) }) }
        // a part that is missing leaves the jar that was there
        assertThrows(IOException::class.java) { Install.putHud(ByteArrayInputStream(parts), listOf("9 x"), jar) }
        ZipFile(jar).use { assertEquals(3, it.size()) }
    }

    @Test
    fun modpackIsTakenForTheNewestGame() {
        fun file(id: String, vararg games: String) = JSONObject().put("id", id).put("game_versions", JSONArray(games))
        val files = listOf(file("backport", "1.21.1"), file("new", "26.3", "26.4"), file("newer", "26.4.1-rc1", "26.4"), file("old", "26.3"))
        assertEquals("new", Mods.forNewest(files, now + "1.21.1")?.getString("id"))
        assertNull(Mods.forNewest(emptyList(), now))
    }

    @Test
    fun gameWithoutAWindowIsExplained() {
        assertTrue(Crash.explain("GLFW error 65543: no OpenGL. Please make sure you have up-to-date drivers (see aka.ms/mcdriver for instructions).") != null)
        assertTrue(Crash.explain("com.mojang.blaze3d.systems.BackendCreationException: No supported graphics backend was found") != null)
        assertNull(Crash.explain("[Render thread/WARN]: GLFW error collected during initialization: 65548"))
    }
}
