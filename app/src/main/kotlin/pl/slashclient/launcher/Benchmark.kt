package pl.slashclient.launcher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.ceil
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
    const val WORLD = "SlashClient Quick Benchmark"
    /** After the game's arguments, asks GameActivity for the mod's own test, the same as on a PC: its scene, or a turn in the world named before it. */
    const val BY_MOD = "slashclient-benchmark-by-mod"
    /** What the mod calls the full test's world; the quick one had that name at first. */
    private const val FULL_WORLD = "SlashClient Benchmark"
    private const val MARK = "slashclient-benchmark"
    private const val KEEP = 20
    /** For the measured minute: no limit but the phone, and the same distance and mouse everywhere. */
    val OPTIONS = mapOf("maxFps" to "260", "enableVsync" to "false", "renderDistance" to "8", "simulationDistance" to "5", "mouseSensitivity" to "0.5", "invertXMouse" to "false", "inactivityFpsLimit" to "\"minimized\"", "pauseOnLostFocus" to "false")

    private fun world(profile: Profile) = File(profile.dir, "saves/$WORLD")
    /** For the full test only what holds the FPS back is lifted: the distance is the player's own, as on a PC. */
    val BY_MOD_OPTIONS = mapOf("maxFps" to "260", "enableVsync" to "false", "pauseOnLostFocus" to "false")
    /** The mod measures, writes the result down and closes the game; for the scene it opens a world of its own from the menu. */
    fun java(scene: Boolean) = listOf("-Dslashclient.benchmark=true", "-Dslashclient.benchmark.quit=true") + if (scene) listOf("-Dslashclient.benchmark.scene=true") else emptyList()

    /** Leaves the name of the full test's world to the mod: a quick one still called that gets its new name. */
    fun makeWay(profile: Profile) {
        val old = File(profile.dir, "saves/$FULL_WORLD")
        if (File(old, MARK).exists() && (world(profile).exists() || !old.renameTo(world(profile)))) old.deleteRecursively()
    }

    /** Its land is made in the first run and stays for the next ones. */
    fun fresh(profile: Profile) = listOf("region", "dimensions/minecraft/overworld/region").none { File(world(profile), it).exists() }

    /** The same land for each: 26.1 keeps worlds in other files, no game opens one from a newer version, and since 26.2 it first asks about a copy of one from before. */
    fun template(version: String) = when {
        Install.versionOrder.compare(version, "26.1") < 0 -> "benchmark-old.zip"
        Install.versionOrder.compare(version, "26.2") < 0 -> "benchmark-26.1.zip"
        else -> "benchmark.zip"
    }

    fun prepare(context: Context, profile: Profile) {
        makeWay(profile)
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
        context.assets.open(template(profile.version)).use { unzip(it, dir) }
    }

    /** Frames took so many microseconds each. The average, and the average of the slowest hundredth: what is felt as stutter. */
    fun fps(frames: IntArray): Pair<Float, Float> {
        if (frames.isEmpty()) return 0f to 0f
        fun of(some: List<Int>) = some.size * 1e6f / some.sumOf { it.toLong() }.coerceAtLeast(1)
        return of(frames.asList()) to of(frames.sortedDescending().take(max(1, frames.size / 100)))
    }

    /** The result the mod wrote after `since`, if any, in the form the launcher keeps. */
    fun byMod(dir: File, since: Long): JSONObject? {
        val r = try {
            JSONArray(File(dir, "config/slashclient-benchmarks.json").readText()).objects().filter { it.optLong("at") > since }.maxByOrNull { it.optLong("at") } ?: return null
        } catch (e: IOException) {
            return null
        } catch (e: org.json.JSONException) {
            return null // half written: there in a moment
        }
        val fps = r.getJSONObject("fps")
        val s = r.getJSONObject("settings")
        return JSONObject().put("at", r.getLong("at")).put("fps", fps.getDouble("avg").roundToInt()).put("low", fps.getDouble("low1").roundToInt()).put("low01", fps.getDouble("low01").roundToInt())
            .put("stutters", r.optInt("stutters")).put("frames", r.optInt("frames")).put("scenes", r.optJSONArray("scenes") ?: JSONArray())
            .put("size", "${s.getInt("width")}×${s.getInt("height")}").put("distance", s.getInt("renderDistance")).put("simulation", s.optInt("simulationDistance")).put("memory", s.optInt("memoryMb")).apply {
                if (r.has("scene")) put("full", true) else put("world", r.optString("world"))
                r.optJSONObject("hardware")?.let { put("hardware", it) }
                // 0 is a phone that does not say
                (r.optDouble("cpu", 0.0) * 100).roundToInt().takeIf { it > 0 }?.let { put("cpuLoad", it) }
                r.optDouble("gpu", 0.0).roundToInt().takeIf { it > 0 }?.let { put("gpuLoad", it) }
            }
    }

    fun scene(id: String) = when (id) {
        "forest" -> t("Las", "Forest")
        "panorama" -> t("Panorama", "Wide view")
        "village" -> t("Wioska", "Village")
        "water" -> t("Woda", "Water")
        "entities" -> t("Stworzenia", "Creatures")
        "particles" -> t("Cząsteczki", "Particles")
        "night" -> t("Noc", "Night")
        else -> id
    }

    /** The result before this one of the same test in the same profile; `results` are newest first. */
    fun before(results: List<JSONObject>, index: Int): JSONObject? = results[index].let { now ->
        results.drop(index + 1).firstOrNull { kind(it) == kind(now) && it.optString("profile") == now.optString("profile") }
    }

    fun change(now: JSONObject, before: JSONObject?): String {
        val was = before?.optInt("fps") ?: 0
        return if (was == 0) "" else String.format(Locale.ROOT, " (%+d%%)", ((now.optInt("fps") - was) * 100f / was).roundToInt())
    }

    /** What would help, from a full test: the PC launcher's advice (benchTips.ts). `mods`: ids of the mods that are on. */
    fun tips(j: JSONObject, mods: Set<String>): List<String> {
        val fps = j.optInt("fps")
        val gpu = j.optInt("gpuLoad")
        val memory = j.optInt("memory")
        val tips = mutableListOf<String>()
        if (j.optInt("low") < fps * .45 || j.optInt("stutters") > j.optInt("frames") * .02) {
            tips += t("Gra często się przycina: 1% low (${j.optInt("low")} FPS) jest dużo niżej niż średnia.", "The game stutters often: the 1% low (${j.optInt("low")} FPS) is far below the average.")
        }
        if (j.optInt("status") >= 2) tips += t("Telefon się nagrzał i Android zwalniał grę. Limit FPS (np. 60) albo mniejsza rozdzielczość w ustawieniach dają równiejszą grę.", "The phone got hot and Android slowed the game down. An FPS limit (such as 60) or a lower resolution in the settings makes the game steadier.")
        if (gpu >= 90) tips += t("Układ graficzny pracuje na $gpu%: to on ogranicza FPS. Zmniejsz rozdzielczość albo zasięg renderowania.", "The graphics chip works at $gpu%: it limits the FPS. Lower the resolution or the render distance.")
        else if (gpu in 1..54 && fps < 120) tips += t("Układ graficzny czeka ($gpu%): ogranicza procesor. Pomoże mniejszy zasięg symulacji (teraz ${j.optInt("simulation")}).", "The graphics chip waits ($gpu%): the processor limits the FPS. A shorter simulation distance helps (now ${j.optInt("simulation")}).")
        else if (fps < 60 && j.optInt("distance") > 8) tips += t("Zasięg renderowania ${j.optInt("distance")} przy niskim FPS: spróbuj 6–8.", "Render distance ${j.optInt("distance")} at low FPS: try 6–8.")
        val missing = mapOf("sodium" to "Sodium", "lithium" to "Lithium", "ferritecore" to "FerriteCore", "entityculling" to "Entity Culling").filterKeys { it !in mods }.values
        if (missing.isNotEmpty()) tips += t("Brakuje modów, które zwykle dają najwięcej FPS: ", "Mods that usually give the most FPS are missing: ") + missing.joinToString() + "."
        return tips.ifEmpty { listOf(t("Wygląda dobrze: równe klatki i nic wyraźnie nie hamuje gry.", "Looks good: steady frames and nothing clearly holds the game back.")) }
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
        // the signed app's files cannot be read over a cable, its log can
        android.util.Log.i("SlashBenchmark", result.toString())
        val part = File(file(context).path + ".part")
        part.writeText(JSONArray((listOf(result) + results(context)).take(KEEP)).toString())
        part.replace(file(context))
    }

    private fun one(v: Double) = String.format(Locale.getDefault(), "%.1f", v)

    fun warmth(j: JSONObject): String = listOfNotNull(
        if (j.has("cpu")) "CPU ${j.getInt("cpu")} °C" else null,
        if (j.has("gpu")) "GPU ${j.getInt("gpu")} °C" else null,
        if (j.optDouble("battery") > 0) t("bateria ", "battery ") + one(j.optDouble("battery")) + " °C" else null,
        if (j.has("watts")) one(j.getDouble("watts")) + " W" else null,
        if (j.optInt("status") >= 2) t("Android zwalniał grę", "Android slowed the game down") else null,
    ).joinToString(" · ")

    fun conditions(j: JSONObject): String = "Minecraft ${j.optString("version")} · ${j.optString("size")} · " + t("mody: ", "mods: ") + j.optInt("mods") +
        if (detailed(j)) " · " + t("zasięg ", "distance ") + j.optInt("distance") else ""

    /** Measured by the mod, with everything a PC's result has. */
    fun detailed(j: JSONObject) = j.has("low01")

    fun kind(j: JSONObject) = if (j.optBoolean("full")) t("Pełny benchmark", "Full benchmark") else if (j.has("world")) t("Własny świat", "Own world") else t("Szybki test", "Quick test")

    fun numbers(j: JSONObject) = "1% low: ${j.optInt("low")} FPS" + if (detailed(j)) " · 0.1% low: ${j.optInt("low01")} FPS · " + t("przycięcia: ", "stutters: ") + j.optInt("stutters") else ""

    fun share(j: JSONObject) = listOf(
        "SlashClient Benchmark · ${kind(j)} · ${j.optString("device")}", "${j.optInt("fps")} FPS · ${numbers(j)}",
        j.optJSONArray("scenes")?.objects().orEmpty().joinToString(" · ") { "${scene(it.optString("id"))} ${it.optDouble("avg").roundToInt()}" }, conditions(j), warmth(j),
    ).filter { it.isNotEmpty() }.joinToString("\n")

    /** What the server keeps for a link, as the PC launcher sends it (benchShare.ts): never the player, the profile or the world's name. */
    fun payload(j: JSONObject, phone: JSONObject): JSONObject {
        val (width, height) = j.getString("size").split('×').map { it.toInt() }
        val hardware = j.optJSONObject("hardware") ?: JSONObject()
        for (k in listOf("cpu", "gpu")) hardware.optString(k).takeIf { it.isNotEmpty() }?.let { phone.put(k, it) }
        hardware.optString("java").takeIf { it.isNotEmpty() }?.let { phone.put("java", it.replace(Regex("^(\\d+(?:\\.\\d+)*)[^ ]*"), "$1")) }
        return JSONObject().put("kind", if (j.optBoolean("full")) "scene" else "world").put("version", j.getString("version")).put("at", j.getLong("at")).put("frames", j.optInt("frames")).put("stutters", j.optInt("stutters"))
            .put("fps", JSONObject().put("avg", j.getInt("fps")).put("low1", j.getInt("low")).put("low01", j.getInt("low01")))
            .put("scenes", JSONArray(j.optJSONArray("scenes")?.objects().orEmpty().map { JSONObject().put("id", it.getString("id")).put("avg", it.getDouble("avg")).put("low1", it.getDouble("low1")) }))
            .put("settings", JSONObject().put("renderDistance", j.getInt("distance")).put("width", width).put("height", height).put("vsync", false).put("fullscreen", true).put("mods", j.optInt("mods")).put("memoryMb", j.optInt("memory")))
            .put("device", phone).apply {
                if (j.has("cpuLoad")) put("cpuUse", j.getInt("cpuLoad"))
                if (j.has("gpuLoad")) put("gpuUse", j.getInt("gpuLoad"))
            }
    }

    /** Names and sizes only. The chip stands in for a processor's name, which Android gives no other way. */
    private fun phone(context: Context, j: JSONObject): JSONObject {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return JSONObject().put("os", "Android ${Build.VERSION.RELEASE}, ${j.optString("device")}").put("threads", Runtime.getRuntime().availableProcessors())
            .put("ramGb", ceil(memory.totalMem / 1073741824.0).toInt()).apply { if (Build.VERSION.SDK_INT >= 31) put("cpu", "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}") }
    }

    /** Puts the result on the SlashClient server and gives its address; null when the server has no such pages (switched off). */
    fun link(context: Context, j: JSONObject): String? {
        val server = Social.address(context)
        val c = URL("$server/v1/benchmarks").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("User-Agent", "SlashClient-Android/${BuildConfig.VERSION_NAME}")
            c.outputStream.use { it.write(payload(j, phone(context, j)).toString().toByteArray()) }
            return when (c.responseCode) {
                404, 503 -> null
                429 -> throw Problem(t("Za dużo wyników naraz. Spróbuj za chwilę.", "Too many results at once. Try again in a moment."))
                in 200..299 -> server + JSONObject(c.inputStream.use { String(it.readBytes()) }).getString("url")
                else -> throw Problem(t("Serwer nie przyjął wyniku (${c.responseCode}).", "The server did not take the result (${c.responseCode})."))
            }
        } catch (e: org.json.JSONException) {
            throw Problem(t("Serwer nie przyjął wyniku.", "The server did not take the result."))
        } finally {
            c.disconnect()
        }
    }
}

/**
 * Runs the benchmark over the game: waits for the world, lets it load, turns around for a minute, writes the result down and
 * leaves the game. With `byMod` the mod does all that; this adds the phone's heat to its result.
 */
@SuppressLint("ViewConstructor")
class BenchmarkRun(private val game: GameActivity, private val profile: Profile, private val size: String, private val byMod: Boolean) : TextView(game) {
    private enum class Step { WAIT, WARM, MEASURE, BY_MOD, END }
    private val began = System.currentTimeMillis()
    private var step = Step.WAIT
    private var since = SystemClock.elapsedRealtime()
    private var turned = 0L
    private var warm = if (Benchmark.fresh(profile)) 60 else 30
    @Volatile private var heats = emptyList<Heat>()

    private val tick = object : Runnable {
        override fun run() {
            round()
            if (step != Step.END) postDelayed(this, if (byMod) 250 else 8)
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
            Step.WAIT -> if (inWorld && byMod) {
                next(Step.BY_MOD)
                visibility = GONE // the mod shows how far it is
                watchHeat(Step.BY_MOD)
            } else if (inWorld) next(Step.WARM) else if (passed > if (byMod) 900 else 300) stop(t("Świat się nie wczytał. Spróbuj jeszcze raz.", "The world did not load. Try again."))
            Step.WARM, Step.MEASURE -> {
                // a menu or another app in the way would spoil the result
                if (!inWorld) return if (step == Step.WARM) next(Step.WAIT) else stop(t("Benchmark przerwany: gra straciła ekran.", "Benchmark stopped: the game lost the screen."))
                turn(now)
                if (step == Step.WARM) {
                    say(t("Benchmark: rozgrzewka, ${warm - passed} s", "Benchmark: warming up, ${warm - passed} s"))
                    if (passed >= warm) {
                        next(Step.MEASURE)
                        Game.frames(true)
                        watchHeat(Step.MEASURE)
                    }
                } else {
                    // the text changes once a second, so drawing it costs nothing worth measuring
                    say(t("Benchmark: jeszcze ${LENGTH - passed} s", "Benchmark: ${LENGTH - passed} s left"))
                    if (passed >= LENGTH) finish()
                }
            }
            // it closes the game right after writing, but saving the world takes it longer than this looks
            Step.BY_MOD -> Benchmark.byMod(profile.dir, began)?.let { step = Step.END; keep(it) } ?: run { if (passed > 900) stop(t("Benchmark się nie skończył. Spróbuj jeszcze raz.", "The benchmark did not finish. Try again.")) }
            Step.END -> {}
        }
    }

    private fun watchHeat(during: Step) = thread(isDaemon = true) { while (step == during) { heats = heats + Heat.read(game); Thread.sleep(5_000) } }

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
        keep(JSONObject().put("at", System.currentTimeMillis()).put("size", size).put("fps", fps.roundToInt()).put("low", low.roundToInt()))
        stop("${fps.roundToInt()} FPS · 1% low: ${low.roundToInt()} FPS")
    }

    private fun keep(result: JSONObject) {
        val h = heats
        Benchmark.keep(game, result.put("device", "${Build.MANUFACTURER} ${Build.MODEL}").put("version", profile.version).put("profile", profile.name).put("mods", Mods.list(profile).count { it.on })
            .put("battery", h.maxOfOrNull { it.battery }?.toDouble() ?: 0.0).put("status", h.maxOfOrNull { it.status } ?: 0).apply {
                h.mapNotNull { it.cpu }.maxOrNull()?.let { put("cpu", it.roundToInt()) }
                h.mapNotNull { it.gpu }.maxOrNull()?.let { put("gpu", it.roundToInt()) }
                h.map { it.watts }.filter { it > 0 }.takeIf { it.isNotEmpty() }?.let { put("watts", it.average()) }
            })
        Settings(game).benchmark = System.currentTimeMillis()
    }

    /** The game closes as if the player left it: it saves and ends by itself. */
    private fun stop(why: String) {
        step = Step.END
        visibility = VISIBLE
        say(why)
        postDelayed({ SDLActivity.nativeSendQuit() }, 3_000)
    }

    fun cancel() { if (step != Step.END) stop(t("Benchmark przerwany.", "Benchmark stopped.")) }

    private companion object { const val LENGTH = 60 }
}

/** The mod's test on its own scene, a turn in one of the player's worlds, or the quick one. */
internal fun MainActivity.benchmark(byMod: Boolean, world: String? = null) {
    if (busy()) return
    if (byMod && !Install.withHud(this, profile)) { message = t("Ten benchmark robi mod SlashClient, a dla Minecrafta ${profile.version} go nie ma. Spróbuj szybkiego testu.", "This benchmark is done by the SlashClient mod, which Minecraft ${profile.version} does not have. Try the quick test."); return }
    if (Game.running(this)) { message = t("Najpierw wyjdź z gry.", "Leave the game first."); return }
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { if (byMod) Benchmark.makeWay(profile) else Benchmark.prepare(this@benchmark, profile) }
        } catch (e: IOException) {
            message = (e as? Problem)?.message ?: t("Nie udało się przygotować świata. Sprawdź wolne miejsce.", "The world could not be prepared. Check the free space.")
            return@launch
        }
        screen = MainActivity.Screen.HOME // it shows the download and the start
        play(if (byMod) world?.let { LastPlace(null, it).arguments }.orEmpty() + Benchmark.BY_MOD else LastPlace(null, Benchmark.WORLD).arguments)
    }
}

@Composable
internal fun MainActivity.BenchmarkPage() = Page("Benchmark") {
    val byMod = remember(profile) { Install.withHud(this@BenchmarkPage, profile) }
    val results by produceState(emptyList<JSONObject>()) { value = withContext(Dispatchers.IO) { Benchmark.results(this@BenchmarkPage) } }
    val mods by produceState<Set<String>?>(null, profile.dir) { value = withContext(Dispatchers.IO) { Mods.list(profile).filter { it.on }.map { it.id }.toSet() } }
    Card {
        Heading(Icon.BENCHMARK, t("Sprawdź, ile FPS wyciąga telefon", "See how many FPS the phone reaches"))
        Text(
            t(
                "Pełny benchmark jest taki sam jak na komputerze: kamera przelatuje przez las, panoramę, wioskę, wodę, stworzenia, cząsteczki i noc, a każda scena ma swój wynik. Pierwszy raz trwa dłużej, bo gra tworzy świat. Nie dotykaj ekranu; przycisk Wstecz przerywa. Limit FPS wyłącza się tylko na czas testu.",
                "The full benchmark is the same as on a computer: the camera flies through a forest, a wide view, a village, water, creatures, particles and the night, and every scene has its own result. The first time takes longer, because the game makes the world. Do not touch the screen; the Back button stops it. The FPS limit is off only for the test.",
            ), color = Muted, fontSize = 13.sp,
        )
        Text(t("Profil: ", "Profile: ") + "${profile.name} (Minecraft ${profile.version})", fontWeight = FontWeight.Bold)
        if (byMod) Primary(t("Pełny benchmark", "Full benchmark"), Modifier.fillMaxWidth()) { benchmark(true) }
        else Text(t("Pełny benchmark i test we własnym świecie robi mod SlashClient, a dla Minecrafta ${profile.version} go nie ma.", "The full benchmark and the test in your own world are done by the SlashClient mod, which Minecraft ${profile.version} does not have."), color = Muted, fontSize = 13.sp)
        // older games cannot go straight into a world
        if (Install.versionOrder.compare(profile.version, "1.20") >= 0) Item(Icon.FPS, t("Szybki test", "Quick test"), t("Minuta w jednym miejscu, kamera się obraca", "A minute in one place, the camera turns")) { benchmark(false) }
        if (byMod) Item(Icon.WORLDS, t("Własny świat", "Own world"), t("Pół minuty: dotknij licznika przy świecie", "Half a minute: tap the gauge next to a world")) { screen = MainActivity.Screen.WORLDS }
    }
    for ((i, j) in results.withIndex()) Card {
        val before = Benchmark.before(results, i)
        Text(Benchmark.kind(j) + if (j.optString("world").isEmpty()) "" else ": ${j.getString("world")}", color = Muted, fontSize = 13.sp)
        Text("${j.optInt("fps")} FPS" + Benchmark.change(j, before), color = look.light, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(Benchmark.numbers(j), fontWeight = FontWeight.Bold)
        val scenes = j.optJSONArray("scenes")?.objects().orEmpty()
        val most = scenes.maxOfOrNull { it.optDouble("avg") }?.toFloat() ?: 0f
        for (s in scenes) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Text(Benchmark.scene(s.optString("id")), fontSize = 13.sp)
                Text("${s.optDouble("avg").roundToInt()} FPS · 1% low ${s.optDouble("low1").roundToInt()}", color = Muted, fontSize = 13.sp)
            }
            if (most > 0) LinearProgressIndicator({ s.optDouble("avg").toFloat() / most }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = look.accent, trackColor = Well, drawStopIndicator = {})
        }
        if (i == 0 && Benchmark.detailed(j) && j.optString("profile") == profile.name) mods?.let { on -> for (tip in Benchmark.tips(j, on)) Text("• $tip", fontSize = 13.sp) }
        val load = listOfNotNull(if (j.has("cpuLoad")) "CPU ${j.getInt("cpuLoad")}%" else null, if (j.has("gpuLoad")) "GPU ${j.getInt("gpuLoad")}%" else null)
        if (load.isNotEmpty()) Text(t("Obciążenie: ", "Load: ") + load.joinToString(" · "), color = Muted, fontSize = 13.sp)
        Text(Benchmark.conditions(j), color = Muted, fontSize = 13.sp)
        Text(Benchmark.warmth(j), color = Muted, fontSize = 13.sp)
        Text("${j.optString("profile")} · ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(j.optLong("at")))}", color = Muted, fontSize = 13.sp)
        fun send(text: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        if (Benchmark.detailed(j)) Item(Icon.LINK, t("Udostępnij link", "Share a link"), t("Strona z wynikiem i nazwą telefonu, bez Twojego nicku", "A page with the result and the phone's name, without yours")) {
            var text = ""
            work(null, after = { if (text.isNotEmpty()) send(text) }) { text = Benchmark.link(this@BenchmarkPage, j) ?: Benchmark.share(j) }
        }
        Item(Icon.EXPORT, t("Udostępnij jako tekst", "Share as text"), t("Na Discorda albo do wiadomości", "For Discord or a message")) { send(Benchmark.share(j)) }
    }
}
