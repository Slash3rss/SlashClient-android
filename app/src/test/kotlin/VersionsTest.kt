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
        assertEquals(listOf("0.9"), (now + listOf("26.2", "1.21.11", "1.14", "1.19.4", "1.5.2", "1.0", "0.9", "26.10")).filter(Install::older))
        assertNull(Install.unsupported("26.3", now))
        assertTrue(listOf("1.19.4", "26.4.1").all { it in Install.unsupported("1.19.4", now)!! })
        assertTrue(Install.unsupported("0.9", now) != Install.unsupported("27.1", now)!!.replace("27.1", "0.9"))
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
    fun mojangsListIsReadToTheOldest() {
        fun one(id: String, type: String) = JSONObject().put("id", id).put("type", type).put("url", "https://x/$id").put("sha1", "ab")
        fun list(vararg v: JSONObject) = JSONObject().put("versions", JSONArray(v.toList())).toString()
        val oldest = one(Install.OLDEST, "release")
        val all = Mojang.read(list(one("26.5-snapshot-2", "snapshot"), one("26.4", "release"), one("26.4-rc-1", "snapshot"), one("1.21.5", "release"), one("25w14a", "snapshot"), one("../x", "release"), oldest, one("rd-1", "old_alpha")))
        assertEquals(listOf("26.5-snapshot-2 26.5", "26.4 26.4", "26.4-rc-1 26.4", "1.21.5 1.21.5", "25w14a 1.21.5", "${Install.OLDEST} ${Install.OLDEST}"), all.map { "${it.id} ${it.like}" })
        // cut short or something else: the old list stays
        assertTrue(Mojang.read(list(one("26.4", "release"))).isEmpty())
        assertTrue(Install.versionOrder.compare("26.5-snapshot-2", "26.4.1") > 0 && Install.versionOrder.compare("26.4-rc-1", "26.4") == 0)
    }

    @Test
    fun oldGamesGoStraightToServersToo() {
        fun to(version: String, server: String) = Game.straight(version, listOf("--quickPlayMultiplayer", server)).joinToString(" ")
        assertEquals("--quickPlayMultiplayer a.pl:5", to("1.20.1", "a.pl:5"))
        assertEquals("--server a.pl --port 5", to("1.19.4", "a.pl:5"))
        assertEquals("--server a.pl", to("1.14", "a.pl"))
        assertEquals("--server ::1", to("1.14", "::1"))
        assertEquals("--server [::1] --port 7", to("1.14", "[::1]:7"))
        assertTrue(Game.straight("1.16.5", listOf("--quickPlaySingleplayer", "World")).isEmpty())
    }

    @Test
    fun ourModKnowsWhereItRuns() {
        assertEquals(listOf("1.21.6", "1.21.7", "1.21.8"), listOf("1.21.5", "1.21.6", "1.21.7", "1.21.8", "1.21.9", "1.21.6-rc1", "25w14a").filter { Mojang.within(it, ">=1.21.6 <1.21.9") })
        assertEquals(listOf("26.2", "26.2.1"), listOf("26.1.2", "26.2", "26.2.1", "26.20", "26.3").filter { Mojang.within(it, "~26.2") })
        assertEquals(listOf("1.20", "1.20.1"), listOf("1.19.4", "1.20", "1.20.1", "1.20.2").filter { Mojang.within(it, ">=1.20 <=1.20.1") })
        // its own build first, then the newest that says it runs there
        val builds = linkedMapOf("26.1.2" to ">=26.1 <26.2", "1.21.1" to ">=1.21 <=1.21.1", "1.20.1" to "~1.20.1").mapValues { Install.Build(it.value, "1") }
        assertEquals(listOf("26.1.2", "26.1.2", "1.21.1", "1.20.1", null, null), listOf("26.1.2", "26.1", "1.21", "1.20.1", "1.20.2", "26.2").map { Install.buildFor(it, builds) })
        assertTrue(!Mojang.within("1.21", ""))
    }

    /** With SLASH_ASSETS=build/assets/common: the phone makes of each version that comes with the app what tools/assets.mjs made. */
    @Test
    fun phoneMakesTheSameFiles() {
        val root = System.getenv("SLASH_ASSETS").orEmpty()
        org.junit.Assume.assumeTrue(root.isNotEmpty())
        val own = java.io.File(root, "versions").listFiles()!!
        fun lines(d: java.io.File) = java.io.File(d, "files.txt").readLines().map(::GameFile)
        val known = own.flatMap(::lines).associateBy { it.path }
        fun get(url: String) = JSONObject(java.net.URL(url).readText())
        val list = Mojang.read(java.net.URL("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json").readText())
        for (d in own) {
            val (files, launch) = Mojang.describe(d.name, get(list.first { it.id == d.name }.url), get("https://meta.fabricmc.net/v2/versions/loader/${d.name}/0.20.1/profile/json"), lines(d).first { it.path.startsWith("mods/") }, known)
            // not the address: Mojang and Maven Central both have JNA; the index of the sounds and the like changes with new translations
            fun text(l: List<GameFile>) = l.filter { !it.path.startsWith("assets/") }.map { "${it.sha1} ${it.size} ${it.path}" }.sorted().joinToString("\n")
            assertEquals(d.name, text(lines(d)), text(files))
            val theirs = JSONObject(java.io.File(d, "launch.json").readText())
            for (k in listOf("mainClass", "classpath", "assetIndex", "version", "jvm", "game")) assertEquals("${d.name} $k", theirs.get(k).toString(), launch.get(k).toString())
        }
        // without Fabric, and before 1.13 with our LWJGL 2
        fun old(id: String) = Mojang.describe(id, get(list.first { it.id == id }.url), null, null, known).let { (files, launch) -> launch to files.map { it.path } }
        for (id in listOf("1.13.2", "1.12.2", "1.8.9", "1.7.2", "1.6.1")) {
            val (launch, paths) = old(id)
            assertEquals(id, id != "1.13.2", launch.getBoolean("lwjgl2"))
            assertEquals(id, "net.minecraft.client.main.Main", launch.getString("mainClass"))
            assertEquals(id, id == "1.7.2" || id == "1.6.1", launch.getBoolean("named"))
            assertEquals(id, id != "1.6.1", launch.has("log")) // 1.6 has no Log4j
            assertTrue(id, paths.none { "lwjgl-platform" in it || it.endsWith("/lwjgl-2.9.4-nightly-20150209.jar") || it.endsWith("/jna-4.4.0.jar") })
            for (m in listOf("lwjgl", "lwjgl-glfw", "lwjgl-opengl", "lwjgl-openal")) assertEquals("$id $m", 1, paths.count { it.endsWith("/$m-3.3.3.jar") })
        }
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
        // Forge asks Java for the manifest the way that finds it only at the start
        val forge = folder.root.resolve("mods/forge.jar")
        val more = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> for ((n, t) in listOf("a" to "x", "m" to "Manifest-Version: 1.0\nMixinConfigs: ours.json\n")) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
        Install.putHud(ByteArrayInputStream(more), listOf("a pack.mcmeta", "m META-INF/MANIFEST.MF"), forge)
        assertEquals("ours.json", java.util.jar.JarInputStream(forge.inputStream()).use { it.manifest?.mainAttributes?.getValue("MixinConfigs") })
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
