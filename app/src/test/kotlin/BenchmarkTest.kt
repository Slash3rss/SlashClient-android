package pl.slashclient.launcher

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarkTest {
    @Test fun `the average and the slowest hundredth`() {
        val frames = IntArray(200) { 10_000 }.also { it[7] = 100_000; it[90] = 50_000 }
        val (fps, low) = Benchmark.fps(frames)
        assertEquals(200 / 2.13f, fps, .1f)
        assertEquals(2 / .15f, low, .1f)
        assertEquals(0f to 0f, Benchmark.fps(IntArray(0)))
    }

    @Test fun `the mod's full result, only a new one`() {
        val dir = Files.createTempDirectory("full").toFile()
        assertNull(Benchmark.byMod(dir, 0))
        fun run(at: Int, scene: String) = """{"at":$at,"version":"26.3",$scene"fps":{"avg":99.6,"low1":40.2,"low01":20.0,"median":1,"min":1,"max":1},"frames":900,"stutters":3,"cpu":0.5,"world":"Mój świat","hardware":{"gpu":"Xclipse 940","java":"25.0.1+8-LTS (Eclipse Adoptium)"},"settings":{"renderDistance":8,"width":2340,"height":1080,"mods":4}}"""
        val part = """"scene":"slashclient-1","scenes":[{"id":"forest","avg":80.4,"low1":30,"frames":9,"stutters":0}],"""
        File(dir, "config").mkdirs()
        File(dir, "config/slashclient-benchmarks.json").writeText("[${run(5, "")},${run(9, part)}]")
        assertNull(Benchmark.byMod(dir, 9))
        val r = Benchmark.byMod(dir, 5)!!
        assertEquals(listOf(100, 40, 20, 50), listOf("fps", "low", "low01", "cpuLoad").map { r.getInt(it) })
        assertEquals("2340×1080", r.getString("size"))
        assertEquals(1, r.getJSONArray("scenes").length())
        r.put("profile", "A").put("version", "26.3")
        val sent = Benchmark.payload(r, org.json.JSONObject().put("cpu", "Samsung s5e9945"))
        assertEquals("scene", sent.getString("kind"))
        assertEquals(2340, sent.getJSONObject("settings").getInt("width"))
        assertEquals("25.0.1 (Eclipse Adoptium)", sent.getJSONObject("device").getString("java"))
        assertEquals("Samsung s5e9945", sent.getJSONObject("device").getString("cpu"))
        assertFalse("world" in "$sent".replace("\"kind\":\"world\"", "") || "Mój" in "$sent" || "profile" in "$sent")
        val quick = org.json.JSONObject().put("fps", 10).put("profile", "A")
        val older = org.json.JSONObject().put("fps", 80).put("profile", "A").put("full", true)
        assertEquals(" (+25%)", Benchmark.change(r, Benchmark.before(listOf(r, quick, older), 0)))
        assertEquals("", Benchmark.change(quick, Benchmark.before(listOf(r, quick, older), 1)))
    }

    @Test fun `the quick test's world leaves its first name to the mod`() {
        val profile = Profile(Files.createTempDirectory("world").toFile(), "26.3", "A", false)
        val old = File(profile.dir, "saves/SlashClient Benchmark").apply { mkdirs() }
        File(old, "level.dat").writeText("the mod's or the player's")
        Benchmark.makeWay(profile)
        assertTrue(old.exists())
        File(old, "slashclient-benchmark").writeText("26.3")
        Benchmark.makeWay(profile)
        assertFalse(old.exists())
        assertTrue(File(profile.dir, "saves/${Benchmark.WORLD}/level.dat").exists())
    }

    @Test fun `the player's options come back, and nothing else changes`() {
        val f = File(Files.createTempDirectory("options").toFile(), "options.txt")
        f.writeText("maxFps:60\nlang:pl_pl\n")
        Options.lend(f, mapOf("maxFps" to "260", "enableVsync" to "false"))
        assertEquals("260", Options.read(f)["maxFps"])
        // the game writes the file anew when it ends
        Options.change(f, mapOf("fov" to "0.5"))
        Options.giveBack(f)
        assertEquals(mapOf("maxFps" to "60", "lang" to "pl_pl", "fov" to "0.5"), Options.read(f))
        Options.giveBack(f)
        assertEquals("60", Options.read(f)["maxFps"])
    }
}
