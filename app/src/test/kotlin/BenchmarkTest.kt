package pl.slashclient.launcher

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class BenchmarkTest {
    @Test fun `the average and the slowest hundredth`() {
        val frames = IntArray(200) { 10_000 }.also { it[7] = 100_000; it[90] = 50_000 }
        val (fps, low) = Benchmark.fps(frames)
        assertEquals(200 / 2.13f, fps, .1f)
        assertEquals(2 / .15f, low, .1f)
        assertEquals(0f to 0f, Benchmark.fps(IntArray(0)))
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
