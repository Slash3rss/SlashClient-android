package pl.slashclient.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.libsdl.app.MouseMode
import org.libsdl.app.SDLActivity

/** How smoothly a phone draws the game: always the same world, view and time, with the player's own mods and resolution. */
object Benchmark {
    const val WORLD = "SlashClient Benchmark"
    private const val MARK = "slashclient-benchmark"
    private const val KEEP = 20
    /** For the measured minute: no limit but the phone, and the same distance and mouse everywhere. */
    val OPTIONS = mapOf("maxFps" to "260", "enableVsync" to "false", "renderDistance" to "8", "simulationDistance" to "5", "mouseSensitivity" to "0.5", "invertXMouse" to "false", "inactivityFpsLimit" to "\"minimized\"", "pauseOnLostFocus" to "false")

    private fun world(profile: Profile) = File(profile.dir, "saves/$WORLD")
    /** Its land is made in the first run and stays for the next ones. */
    fun fresh(profile: Profile) = !File(world(profile), "dimensions/minecraft/overworld/region").exists()

    fun prepare(context: Context, profile: Profile) {
        val dir = world(profile)
        val mark = File(dir, MARK)
        // never somebody's own world of that name
        if (dir.exists() && !mark.exists()) throw Problem(t("Masz własny świat o nazwie „$WORLD”. Zmień jego nazwę i spróbuj jeszcze raz.", "You have a world of your own called “$WORLD”. Rename it and try again."))
        // land from a newer game would not open in an older one
        if (dir.exists() && mark.readText() != profile.version) dir.deleteRecursively()
        dir.mkdirs()
        mark.writeText(profile.version)
        // back to the start: the player stands where the world begins
        for (name in listOf("players", "playerdata")) File(dir, name).deleteRecursively()
        context.assets.open("benchmark.zip").use { unzip(it, dir) }
    }

    /** Frames took so many microseconds each. The average, and the average of the slowest hundredth: what is felt as stutter. */
    fun fps(frames: IntArray): Pair<Float, Float> {
        if (frames.isEmpty()) return 0f to 0f
        fun of(some: List<Int>) = some.size * 1e6f / some.sumOf { it.toLong() }.coerceAtLeast(1)
        return of(frames.asList()) to of(frames.sortedDescending().take(max(1, frames.size / 100)))
    }

    private fun file(context: Context) = File(context.filesDir, "benchmarks.json")

    fun results(context: Context): List<JSONObject> = try {
        JSONArray(file(context).readText()).objects()
    } catch (e: IOException) {
        emptyList()
    } catch (e: org.json.JSONException) {
        emptyList()
    }

    fun keep(context: Context, result: JSONObject) {
        val part = File(file(context).path + ".part")
        part.writeText(JSONArray((listOf(result) + results(context)).take(KEEP)).toString())
        part.replace(file(context))
    }

    private fun one(v: Double) = String.format(Locale.getDefault(), "%.1f", v)

    fun warmth(j: JSONObject): String = listOfNotNull(
        if (j.has("cpu")) "CPU ${j.getInt("cpu")} °C" else null,
        if (j.has("gpu")) "GPU ${j.getInt("gpu")} °C" else null,
        t("bateria ", "battery ") + one(j.optDouble("battery")) + " °C",
        if (j.has("watts")) one(j.getDouble("watts")) + " W" else null,
        if (j.optInt("status") >= 2) t("Android zwalniał grę", "Android slowed the game down") else null,
    ).joinToString(" · ")

    fun conditions(j: JSONObject): String = "Minecraft ${j.optString("version")} · ${j.optString("size")} · " + t("mody: ", "mods: ") + j.optInt("mods")

    fun share(j: JSONObject) = "SlashClient Benchmark · ${j.optString("device")}\n${j.optInt("fps")} FPS · 1% low: ${j.optInt("low")} FPS\n${conditions(j)}\n${warmth(j)}"
}

/** Runs the benchmark over the game: waits for the world, lets it load, turns around for a minute, writes the result down and leaves the game. */
@SuppressLint("ViewConstructor")
class BenchmarkRun(private val game: GameActivity, private val profile: Profile, private val size: String) : TextView(game) {
    private enum class Step { WAIT, WARM, MEASURE, END }
    private var step = Step.WAIT
    private var since = SystemClock.elapsedRealtime()
    private var turned = 0L
    private var warm = if (Benchmark.fresh(profile)) 60 else 30
    @Volatile private var heats = emptyList<Heat>()

    private val tick = object : Runnable {
        override fun run() {
            round()
            if (step != Step.END) postDelayed(this, 8)
        }
    }

    init {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(Color.WHITE)
        setBackgroundColor(0x99000000.toInt())
        val side = (10 * resources.displayMetrics.density).toInt()
        setPadding(side, side / 2, side, side / 2)
        say(t("Benchmark: wczytuję świat…", "Benchmark: loading the world…"))
        System.loadLibrary("slashvulkan")
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    private fun say(s: String) { if (text.toString() != s) text = s }

    private fun next(to: Step) {
        step = to
        since = SystemClock.elapsedRealtime()
        turned = since
    }

    private fun round() {
        val now = SystemClock.elapsedRealtime()
        val passed = (now - since) / 1000
        val inWorld = MouseMode.inGame()
        when (step) {
            Step.WAIT -> if (inWorld) next(Step.WARM) else if (passed > 300) stop(t("Świat się nie wczytał. Spróbuj jeszcze raz.", "The world did not load. Try again."))
            Step.WARM, Step.MEASURE -> {
                // a menu or another app in the way would spoil the result
                if (!inWorld) return if (step == Step.WARM) next(Step.WAIT) else stop(t("Benchmark przerwany: gra straciła ekran.", "Benchmark stopped: the game lost the screen."))
                turn(now)
                if (step == Step.WARM) {
                    say(t("Benchmark: rozgrzewka, ${warm - passed} s", "Benchmark: warming up, ${warm - passed} s"))
                    if (passed >= warm) {
                        next(Step.MEASURE)
                        Game.frames(true)
                        thread(isDaemon = true) { while (step == Step.MEASURE) { heats = heats + Heat.read(game); Thread.sleep(5_000) } }
                    }
                } else {
                    // the text changes once a second, so drawing it costs nothing worth measuring
                    say(t("Benchmark: jeszcze ${LENGTH - passed} s", "Benchmark: ${LENGTH - passed} s left"))
                    if (passed >= LENGTH) finish()
                }
            }
            Step.END -> {}
        }
    }

    /** One full turn takes twelve seconds: 2400 steps of the mouse at the middle sensitivity. */
    private fun turn(now: Long) {
        val steps = (now - turned) / 5
        if (steps == 0L) return
        turned += steps * 5
        SDLActivity.onNativeMouse(0, android.view.MotionEvent.ACTION_MOVE, steps.toFloat(), 0f, true)
    }

    private fun finish() {
        val (fps, low) = Benchmark.fps(Game.frames(false))
        next(Step.END)
        if (fps == 0f) return stop(t("Nie udało się policzyć klatek.", "The frames could not be counted."))
        val h = heats
        Benchmark.keep(game, JSONObject().put("at", System.currentTimeMillis()).put("device", "${Build.MANUFACTURER} ${Build.MODEL}").put("version", profile.version).put("profile", profile.name)
            .put("mods", Mods.list(profile).count { it.on }).put("size", size).put("fps", fps.roundToInt()).put("low", low.roundToInt())
            .put("battery", h.maxOfOrNull { it.battery }?.toDouble() ?: 0.0).put("status", h.maxOfOrNull { it.status } ?: 0).apply {
                h.mapNotNull { it.cpu }.maxOrNull()?.let { put("cpu", it.roundToInt()) }
                h.mapNotNull { it.gpu }.maxOrNull()?.let { put("gpu", it.roundToInt()) }
                h.map { it.watts }.filter { it > 0 }.takeIf { it.isNotEmpty() }?.let { put("watts", it.average()) }
            })
        Settings(game).benchmark = System.currentTimeMillis()
        stop("${fps.roundToInt()} FPS · 1% low: ${low.roundToInt()} FPS")
    }

    /** The game closes as if the player left it: it saves and ends by itself. */
    private fun stop(why: String) {
        step = Step.END
        say(why)
        postDelayed({ SDLActivity.nativeSendQuit() }, 3_000)
    }

    fun cancel() { if (step != Step.END) stop(t("Benchmark przerwany.", "Benchmark stopped.")) }

    private companion object { const val LENGTH = 60 }
}

private fun MainActivity.benchmark() {
    if (busy()) return
    if (Game.running(this)) { message = t("Najpierw wyjdź z gry.", "Leave the game first."); return }
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { Benchmark.prepare(this@benchmark, profile) }
        } catch (e: IOException) {
            message = (e as? Problem)?.message ?: t("Nie udało się przygotować świata. Sprawdź wolne miejsce.", "The world could not be prepared. Check the free space.")
            return@launch
        }
        screen = MainActivity.Screen.HOME // it shows the download and the start
        play(LastPlace(null, Benchmark.WORLD).arguments)
    }
}

@Composable
internal fun MainActivity.BenchmarkPage() = Page("Benchmark") {
    val results by produceState(emptyList<JSONObject>()) { value = withContext(Dispatchers.IO) { Benchmark.results(this@BenchmarkPage) } }
    Card {
        Heading(Icon.FPS, t("Sprawdź, ile FPS wyciąga telefon", "See how many FPS the phone reaches"))
        Text(
            t(
                "Gra otworzy zawsze ten sam świat, kamera sama się obraca, a po minucie zobaczysz wynik. Z wczytaniem trwa to parę minut. Nie dotykaj ekranu; przycisk Wstecz przerywa. Limit FPS wyłącza się tylko na czas testu.",
                "The game opens the same world every time, the camera turns by itself, and after a minute you see the result. With loading it takes a few minutes. Do not touch the screen; the Back button stops it. The FPS limit is off only for the test.",
            ), color = Muted, fontSize = 13.sp,
        )
        Text(t("Profil: ", "Profile: ") + "${profile.name} (Minecraft ${profile.version})", fontWeight = FontWeight.Bold)
        Primary("Start", Modifier.fillMaxWidth()) { benchmark() }
    }
    for (j in results) Card {
        Text("${j.optInt("fps")} FPS", color = look.light, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(t("Najsłabsze momenty (1% low): ${j.optInt("low")} FPS", "Slowest moments (1% low): ${j.optInt("low")} FPS"), fontWeight = FontWeight.Bold)
        Text(Benchmark.conditions(j), color = Muted, fontSize = 13.sp)
        Text(Benchmark.warmth(j), color = Muted, fontSize = 13.sp)
        Text("${j.optString("profile")} · ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(j.optLong("at")))}", color = Muted, fontSize = 13.sp)
        Item(Icon.EXPORT, t("Udostępnij wynik", "Share the result"), t("Wyślij go jako tekst", "Send it as text")) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Benchmark.share(j)), null))
        }
    }
}
