package pl.slashclient.launcher

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipException
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class Mod(val file: File, val id: String, val name: String, val version: String, val on: Boolean)

class Found(val project: String, val title: String, val text: String, val author: String, val icon: String, val downloads: Long)

/** Fabric mods of one profile. Fabric API and our own mod come with the app and are not in the list. */
object Mods {
    private const val API = "https://api.modrinth.com/v2"
    private const val FABRIC_API = "P7dR8mSH"
    private const val OFF = ".disabled"

    private fun ours(name: String) = name.startsWith("fabric-api-") || name.startsWith("slashclient-hud")

    fun list(profile: Profile): List<Mod> = File(profile.dir, "mods").listFiles().orEmpty()
        .filter { (it.name.endsWith(".jar") || it.name.endsWith(".jar$OFF")) && !ours(it.name) }
        .map { f -> describe(f) ?: Mod(f, "", f.name.removeSuffix(OFF), t("nieznany plik", "unknown file"), !f.name.endsWith(OFF)) }
        .sortedBy { it.name.lowercase() }

    /** What the jar says about itself; null when it is not a Fabric mod. */
    fun describe(f: File): Mod? = try {
        ZipFile(f).use { zip ->
            zip.getEntry("fabric.mod.json")?.let { e ->
                val j = JSONObject(zip.getInputStream(e).use { String(it.readBytes()) })
                Mod(f, j.getString("id"), j.optString("name").ifEmpty { j.getString("id") }, j.optString("version"), !f.name.endsWith(OFF))
            }
        }
    } catch (e: ZipException) {
        null
    } catch (e: JSONException) {
        null
    }

    fun turn(m: Mod, on: Boolean) = m.file.replace(File(m.file.parentFile, m.file.name.removeSuffix(OFF) + if (on) "" else OFF))

    /** Puts a checked jar in place of any older one of the same mod. */
    private fun put(profile: Profile, jar: File, mod: Mod, name: String) {
        val dir = File(profile.dir, "mods").apply { mkdirs() }
        val before = list(profile).filter { it.id == mod.id }
        val clean = name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^\\w .+()\\[\\]-]"), "_").removeSuffix(".jar").trim('.', ' ').ifEmpty { mod.id }
        val taken = list(profile).filter { it.id != mod.id }.map { it.file.name.removeSuffix(OFF) }
        val free = generateSequence(1) { it + 1 }.map { if (it == 1) "$clean.jar" else "$clean-$it.jar" }.first { it !in taken && !ours(it) }
        // a mod the player switched off stays off after an update
        val to = File(dir, free + if (before.isNotEmpty() && before.none { it.on }) OFF else "")
        jar.replace(to)
        before.filter { it.file != to }.forEach { it.file.delete() }
    }

    /** Adds a jar the player picked; returns the mod's name. */
    fun add(context: Context, profile: Profile, name: String, open: () -> InputStream): String {
        val part = File(context.cacheDir, "mod.jar")
        open().use { i -> part.outputStream().use { i.copyTo(it) } }
        try {
            val m = describe(part) ?: throw Problem(t("To nie jest mod do Fabrica.", "This is not a Fabric mod."))
            put(profile, part, m, name)
            return m.name
        } finally {
            part.delete()
        }
    }

    fun search(query: String, version: String, offset: Int = 0): List<Found> {
        val facets = """[["project_type:mod"],["versions:$version"],["categories:fabric"]]"""
        val hits = JSONObject(get("$API/search?query=${enc(query)}&facets=${enc(facets)}&limit=20&offset=$offset&index=${if (query.isBlank()) "downloads" else "relevance"}")).getJSONArray("hits")
        return (0 until hits.length()).map { hits.getJSONObject(it) }.filter { it.getString("project_id") != FABRIC_API }
            .map { Found(it.getString("project_id"), it.getString("title"), it.optString("description"), it.optString("author"), it.optString("icon_url"), it.optLong("downloads")) }
    }

    /** Modrinth projects added from here: project -> file name. */
    private fun added(profile: Profile) = try {
        JSONObject(File(profile.dir, "modrinth.json").readText())
    } catch (e: IOException) {
        JSONObject()
    } catch (e: JSONException) {
        JSONObject()
    }

    fun projects(profile: Profile): Set<String> {
        val here = list(profile).map { it.id }.toSet()
        return added(profile).let { j -> j.keys().asSequence().filter { j.optString(it) in here }.toSet() }
    }

    /** Downloads the newest fitting version with the mods it needs, and puts them in place only when all are here. */
    fun install(context: Context, profile: Profile, project: String) {
        val work = File(context.cacheDir, "mods").apply { deleteRecursively(); mkdirs() }
        try {
            val queue = ArrayDeque(listOf(project))
            val seen = mutableSetOf(FABRIC_API) + projects(profile) - project
            val done = seen.toMutableSet()
            val ready = mutableListOf<Triple<String, File, String>>()
            while (queue.isNotEmpty()) {
                val id = queue.removeFirst()
                if (!done.add(id)) continue
                val fits = JSONArray(get("$API/project/$id/version?game_versions=${enc("[\"${profile.version}\"]")}&loaders=${enc("[\"fabric\"]")}"))
                if (fits.length() == 0) throw Problem(t("Potrzebny mod nie ma wersji dla Minecrafta ${profile.version}.", "A mod this needs has no version for Minecraft ${profile.version}."))
                val v = fits.getJSONObject(0)
                val files = v.getJSONArray("files").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                val f = files.firstOrNull { it.optBoolean("primary") } ?: files.first()
                val url = f.getString("url")
                if (!url.startsWith("https://")) throw IOException("not https: $url")
                val jar = File(work, "${ready.size}.jar")
                Install.download(GameFile("${f.getJSONObject("hashes").getString("sha1")} ${f.getLong("size")} ${jar.name} $url"), jar) {}
                ready.add(Triple(id, jar, f.getString("filename")))
                val needs = v.getJSONArray("dependencies")
                for (i in 0 until needs.length()) needs.getJSONObject(i).let { if (it.optString("dependency_type") == "required" && !it.isNull("project_id")) queue.add(it.getString("project_id")) }
            }
            val here = list(profile).map { it.id }
            val known = added(profile)
            for ((id, jar, name) in ready) {
                val m = describe(jar) ?: throw Problem(t("Ten plik nie jest modem do Fabrica.", "This file is not a Fabric mod."))
                known.put(id, m.id)
                // one the player already has stays the way it is
                if (id == project || m.id !in here) put(profile, jar, m, name)
            }
            val part = File(profile.dir, "modrinth.json.part")
            part.writeText(known.toString())
            part.replace(File(profile.dir, "modrinth.json"))
        } finally {
            work.deleteRecursively()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "SlashClient-Android/${BuildConfig.VERSION_NAME}")
            if (c.responseCode != 200) throw IOException("Modrinth ${c.responseCode}")
            return c.inputStream.use { String(it.readBytes()) }
        } finally {
            c.disconnect()
        }
    }
}
