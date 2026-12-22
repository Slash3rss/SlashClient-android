package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import org.json.JSONException
import org.json.JSONObject

/**
 * How long each profile was played on each day: one small file per day, written only by the game's process while it runs.
 * It needs no account, and a game that Android ends without a word loses at most the last half a minute.
 */
object PlayTime {
    class Played(val name: String, val ms: Long, val games: Int)
    class Day(val date: LocalDate, val profiles: Map<String, Played>) {
        val ms = profiles.values.sumOf { it.ms }
    }

    private fun dir(files: File) = File(files, "playtime")

    /** `start` is true once in every game, to count games as well. */
    fun add(files: File, day: LocalDate, p: Profile, ms: Long, start: Boolean) {
        val file = File(dir(files).apply { mkdirs() }, "$day.json")
        val all = read(file)
        val old = all.optJSONObject(p.key(files))
        all.put(p.key(files), JSONObject().put("name", p.name).put("ms", (old?.optLong("ms") ?: 0) + ms).put("games", (old?.optInt("games") ?: 0) + if (start) 1 else 0))
        val part = File(file.path + ".part")
        part.writeText(all.toString())
        part.replace(file)
    }

    private fun read(file: File) = try {
        JSONObject(file.readText())
    } catch (e: IOException) {
        JSONObject()
    } catch (e: JSONException) {
        JSONObject()
    }

    /** Days with any play, the oldest first. */
    fun days(files: File): List<Day> = dir(files).listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
        val date = try {
            LocalDate.parse(f.name.removeSuffix(".json"))
        } catch (e: DateTimeParseException) {
            return@mapNotNull null
        }
        val j = read(f)
        Day(date, j.keys().asSequence().toList().associateWith { k -> j.getJSONObject(k).let { Played(it.optString("name"), it.optLong("ms"), it.optInt("games")) } })
    }

    /** Days in a row with any play, up to today or yesterday. */
    fun streak(days: List<Day>, today: LocalDate): Int {
        val played = days.map { it.date }.toSet()
        return generateSequence(if (today in played) today else today.minusDays(1)) { it.minusDays(1) }.takeWhile { it in played }.count()
    }

    /** Every profile ever played with its whole time, the most played first. A name is the last one it had. */
    fun byProfile(days: List<Day>): Map<String, Played> = days.flatMap { it.profiles.entries }.groupBy({ it.key }, { it.value })
        .mapValues { (_, l) -> Played(l.last().name, l.sumOf { it.ms }, l.sumOf { it.games }) }.entries.sortedByDescending { it.value.ms }.associate { it.key to it.value }

    /** "2 h 05 min", "12 min", "40 s". */
    fun text(ms: Long): String {
        val s = ms / 1000
        return if (s < 60) "$s s" else if (s < 3600) "${s / 60} min" else "${s / 3600} h ${"%02d".format(s / 60 % 60)} min"
    }
}
