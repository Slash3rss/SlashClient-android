package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.time.LocalTime
import java.time.format.DateTimeParseException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What one game was: `json` as it is kept, with numbers from our mod under "stats" (none without the mod). */
class Session(val json: JSONObject) {
    val start = json.getLong("start")
    val ms = json.getLong("ms")
    val name: String = json.optString("name")
    val about: String = json.optString("about")
    val shots = json.optInt("shots")
    val clips = json.optInt("clips")
    /** Servers and worlds with the time in each, 0 when it is not known; the longest first. */
    val places = json.optJSONArray("places")?.objects().orEmpty().map { it.getString("name") to it.optLong("ms") }

    /** Only what happened: a quiet game has few lines. */
    fun lines(): List<Pair<String, String>> {
        val s = json.optJSONObject("stats") ?: JSONObject()
        fun n(key: String) = s.optDouble(key, 0.0)
        fun whole(key: String) = "${n(key).toLong()}"
        fun hearts(key: String) = "%.1f ❤".format(n(key) / 2)
        val blocks = n("distance")
        return listOfNotNull(
            if (n("players") + n("mobs") > 0) t("Zabójstwa", "Kills") to t("gracze: ${whole("players")}, moby: ${whole("mobs")}", "players: ${whole("players")}, mobs: ${whole("mobs")}") else null,
            if (n("deaths") > 0) t("Śmierci", "Deaths") to whole("deaths") else null,
            if (n("dealt") + n("taken") > 0) t("Obrażenia", "Damage") to t("zadane ${hearts("dealt")}, otrzymane ${hearts("taken")}", "dealt ${hearts("dealt")}, taken ${hearts("taken")}") else null,
            if (n("mined") + n("placed") > 0) t("Bloki", "Blocks") to t("wykopane: ${whole("mined")}, postawione: ${whole("placed")}", "mined: ${whole("mined")}, placed: ${whole("placed")}") else null,
            if (blocks >= 1) t("Dystans", "Distance") to (if (blocks >= 1000) "%.1f km".format(blocks / 1000) else "${blocks.toLong()} m") else null,
            if (n("messages") > 0) t("Wiadomości", "Messages") to whole("messages") else null,
            if (n("frames") >= 100 && n("avg") > 0) t("Średnie FPS", "Average FPS") to t("${whole("avg")} (najwolniejszy 1%: ${whole("low1")})", "${whole("avg")} (slowest 1%: ${whole("low1")})") else null,
            if (shots > 0) t("Zrzuty ekranu", "Screenshots") to "$shots" else null,
            if (clips > 0) t("Klipy", "Clips") to "$clips" else null,
        )
    }
}

/**
 * Summaries of games, as sessionSummary.ts of the PC launcher makes them. The game's process keeps a note while it runs, for
 * Android can end it at any moment; the launcher makes the summary of it once the game is gone.
 */
object Sessions {
    /** Shorter ones are a quick look or a crash at the start. */
    private const val SHORTEST = 30_000L
    private const val MOST = 100

    private fun note(files: File) = File(files, "session.json")
    private fun kept(files: File) = File(files, "sessions.json")

    private fun put(to: File, text: String) {
        val part = File("$to.part")
        part.writeText(text)
        part.replace(to)
    }

    private fun json(file: File) = try { JSONObject(file.readText()) } catch (e: IOException) { null } catch (e: JSONException) { null }

    fun begin(files: File, p: Profile, now: Long = System.currentTimeMillis()) = try {
        put(note(files), JSONObject().put("start", now).put("end", now).put("ms", 0).put("profile", p.key(files)).put("name", p.name).put("about", p.about).toString())
    } catch (e: IOException) {
        android.util.Log.w("SlashClient", "session", e) // the game starts without it
    }

    /** `ms` more on the screen. */
    fun tick(files: File, ms: Long, now: Long = System.currentTimeMillis()) {
        val j = json(note(files)) ?: return // a benchmark is not a game
        put(note(files), j.put("ms", j.getLong("ms") + ms).put("end", now).toString())
    }

    fun all(files: File): List<Session> = try {
        JSONArray(kept(files).readText()).objects().map(::Session)
    } catch (e: IOException) {
        emptyList()
    } catch (e: JSONException) {
        emptyList()
    }

    /** Once after every game, when it is gone; null when there is nothing new to tell. */
    @Synchronized
    fun finish(files: File): Session? = try {
        summary(files)
    } catch (e: IOException) {
        android.util.Log.w("SlashClient", "session", e)
        null
    }

    private fun summary(files: File): Session? {
        val j = json(note(files)) ?: return null
        val made = if (j.getLong("ms") < SHORTEST) null else Session(collect(File(files, j.getString("profile")), j))
        if (made != null) put(kept(files), JSONArray((listOf(made) + all(files).filter { it.start != made.start }).take(MOST).map { it.json }).toString())
        note(files).delete()
        return made
    }

    private fun collect(dir: File, j: JSONObject): JSONObject {
        val start = j.getLong("start")
        val end = j.getLong("end")
        // left by another game when the mod was not in this one
        val mod = json(File(dir, "config/slashclient-session.json"))?.takeIf { it.optInt("v") == 1 && it.optLong("startedAt") >= start - 5000 }
        val told = mod?.optJSONArray("places")?.let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }.orEmpty().filter { it.optLong("ms") >= 1000 }.map { it.optString("name").ifEmpty { it.optString("address") } to it.optLong("ms") }
        val log = File(dir, "logs/latest.log")
        val places = told.ifEmpty { if (log.lastModified() >= start) servers(log.readLines()) else emptyList() }
            .ifEmpty { File(dir, "saves").listFiles().orEmpty().filter { File(it, "level.dat").lastModified() in start..end + 60_000 }.map { it.name to 0L } }
        j.put("places", JSONArray(places.filter { it.first.isNotEmpty() }.sortedByDescending { it.second }.take(12).map { (name, ms) -> JSONObject().put("name", name.take(80)).put("ms", minOf(ms, end - start)) }))
        if (mod != null) {
            val stats = JSONObject()
            fun take(from: JSONObject?, vararg keys: String) = keys.forEach { k -> from?.optDouble(k, 0.0)?.takeIf { it > 0 && it.isFinite() }?.let { stats.put(k, it) } }
            take(mod, "deaths", "messages")
            take(mod.optJSONObject("kills"), "players", "mobs")
            take(mod.optJSONObject("damage"), "dealt", "taken")
            take(mod.optJSONObject("blocks"), "mined", "placed")
            take(mod.optJSONObject("fps"), "avg", "low1", "frames")
            mod.optJSONObject("distance")?.let { d -> stats.put("distance", listOf("walk", "sprint", "swim", "fly", "elytra", "ride").sumOf { d.optDouble(it, 0.0).coerceAtLeast(0.0) }) }
            j.put("stats", stats)
        }
        val new = Gallery.list(dir).filter { it.at in start..end + 60_000 }
        return j.put("shots", new.count { !it.clip }).put("clips", new.count { it.clip })
    }

    /** Servers joined, from the game's log: each counts until the next one, or the end of the log. */
    fun servers(log: List<String>): List<Pair<String, Long>> {
        fun time(line: String) = LastPlace.clock.find(line)?.let { try { LocalTime.parse(it.groupValues[1]).toSecondOfDay() } catch (e: DateTimeParseException) { null } }
        val joins = log.mapNotNull { line -> LastPlace.join.find(line)?.let { m -> time(line)?.let { at -> (m.groupValues[2] + if (m.groupValues[3] == "25565") "" else ":" + m.groupValues[3]) to at } } }
        val last = log.asReversed().firstNotNullOfOrNull(::time) ?: return emptyList()
        return joins.mapIndexed { i, (server, at) -> server to Math.floorMod((joins.getOrNull(i + 1)?.second ?: last) - at, 86_400) * 1000L }.groupBy({ it.first }, { it.second }).map { (server, all) -> server to all.sum() }
    }
}
