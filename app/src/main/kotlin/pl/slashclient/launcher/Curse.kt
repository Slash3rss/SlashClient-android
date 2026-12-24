package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A file its author lets players take only from CurseForge's own page. The player downloads it and shows it to the launcher. */
class Hand(val project: String, val title: String, val name: String, val page: String, val folder: String, val sha1: String) {
    fun json(): JSONObject = JSONObject().put("project", project).put("title", title).put("name", name).put("page", page).put("folder", folder).put("sha1", sha1)
}

/**
 * CurseForge through our server, which keeps the key it needs. What it says is turned into what Modrinth would say, so the rest
 * of the launcher does not care where a mod is from; its projects are only marked "cf:".
 */
object Curse {
    const val MARK = "cf:"
    const val FABRIC_API = "cf:306612"
    private const val PAGES = "https://www.curseforge.com/"
    private const val DATAPACKS = 6945

    /** Another one only when a debug build talks to a server on the desk. */
    @Volatile var server = "https://slashclient.pl"

    /** CurseForge's sections, with the names they have in its addresses. */
    private val sections = mapOf(Kind.MODS to 6, Kind.PACKS to 12, Kind.SHADERS to 6552, Kind.MODPACKS to 4471, Kind.DATAPACKS to DATAPACKS)
    private val named = mapOf(6 to "mc-mods", 12 to "texture-packs", 6552 to "shaders", 4471 to "modpacks", DATAPACKS to "data-packs")
    private val loaderTypes = mapOf("forge" to 1, "fabric" to 4, "quilt" to 5, "neoforge" to 6)

    fun has(project: String) = project.startsWith(MARK)
    private fun number(project: String) = project.removePrefix(MARK).toLong()

    /** With `body` the question goes as a POST. */
    private fun ask(path: String, body: JSONObject? = null): JSONObject {
        val c = URL("$server/v1/curseforge$path").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "SlashClient-Android/${BuildConfig.VERSION_NAME}")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            if (code == 503 || code == 404 && path.startsWith("/mods/search")) throw Problem(t("CurseForge jest teraz niedostępny w SlashClient. Modrinth działa normalnie.", "CurseForge is not available in SlashClient now. Modrinth works as usual."))
            if (code == 429) throw Problem(t("Za dużo pytań do CurseForge naraz. Spróbuj za minutę.", "Too many questions to CurseForge at once. Try again in a minute."))
            if (code != 200) throw IOException("CurseForge $code")
            return JSONObject(c.inputStream.use { String(it.readBytes()) })
        } catch (e: JSONException) {
            throw IOException(e)
        } finally {
            c.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** Many at once, in portions the server takes. */
    private fun bulk(path: String, name: String, ids: List<Long>) = ids.distinct().chunked(500).flatMap { ask(path, JSONObject().put(name, JSONArray(it))).getJSONArray("data").objects() }

    fun found(mod: JSONObject) = Found(
        MARK + mod.getLong("id"), mod.getString("name"), mod.optString("summary"), mod.optJSONArray("authors")?.optJSONObject(0)?.optString("name").orEmpty(),
        mod.optJSONObject("logo")?.let { l -> l.text("thumbnailUrl").ifEmpty { l.text("url") } }.orEmpty().takeIf { it.startsWith("https://media.forgecdn.net/") }.orEmpty(), mod.optLong("downloadCount"),
    )

    /** `slug` asks for the one project with this name in its address. */
    fun search(query: String, kind: Kind, games: List<String>, offset: Int, loaders: List<String>, slug: String = ""): List<Found> {
        // Quilt runs Fabric's mods, and there are many more of those
        val loader = loaderTypes[loaders.last()].takeIf { kind == Kind.MODS }
        return ask(
            "/mods/search?classId=${sections[kind]}&sortField=${if (query.isBlank()) 6 else 2}&sortOrder=desc&pageSize=20&index=$offset" + (if (query.isBlank()) "" else "&searchFilter=${enc(query.take(100))}") +
                (if (games.size == 1) "&gameVersion=${enc(games[0])}" else "") + (if (loader == null) "" else "&modLoaderType=$loader") + if (slug.isEmpty()) "" else "&slug=${enc(slug)}",
        ).getJSONArray("data").objects().map(::found).filter { it.project != FABRIC_API }
    }

    fun named(projects: List<String>): List<Found> = if (projects.isEmpty()) emptyList() else bulk("/mods", "modIds", projects.map(::number)).map(::found)

    fun about(project: String) = About.curse(ask("/mods/${number(project)}").getJSONObject("data"))

    private fun sha1(file: JSONObject) = file.optJSONArray("hashes")?.objects().orEmpty().firstOrNull { it.optInt("algo") == 1 }?.optString("value").orEmpty().lowercase()

    /** A file as Modrinth describes a version. One without an address has no files: `take` says where the player gets it. */
    fun version(file: JSONObject): JSONObject {
        val tags = file.optJSONArray("gameVersions").let { a -> (0 until (a?.length() ?: 0)).map(a!!::getString) }
        val url = file.text("downloadUrl")
        val sum = sha1(file)
        val name = file.getString("fileName").substringAfterLast('/').substringAfterLast('\\')
        return JSONObject().put("id", file.getLong("id").toString()).put("project_id", MARK + file.getLong("modId")).put("version_number", file.text("displayName").ifEmpty { name })
            .put("version_type", when (file.optInt("releaseType")) { 2 -> "beta"; 3 -> "alpha"; else -> "release" }).put("date_published", file.optString("fileDate"))
            // games and loaders are in one list there
            .put("game_versions", JSONArray(tags.filter { it[0].isDigit() })).put("sha1", sum).put("name", name)
            .put("files", JSONArray(if (!url.startsWith("https://") || sum.isEmpty()) emptyList() else listOf(JSONObject().put("url", url).put("filename", name).put("primary", true).put("size", file.optLong("fileLength")).put("hashes", JSONObject().put("sha1", sum)))))
            .put("dependencies", JSONArray(file.optJSONArray("dependencies")?.objects().orEmpty().filter { it.optInt("relationType") == 3 }.map { JSONObject().put("project_id", MARK + it.getLong("modId")).put("dependency_type", "required") }))
    }

    /** The newest first, like Modrinth's. */
    fun versions(project: String, kind: Kind, games: List<String>, loaders: List<String>): List<JSONObject> {
        val asked = if (kind == Kind.MODS) loaders.mapNotNull(loaderTypes::get) else listOf(null)
        return asked.flatMap { l -> ask("/mods/${number(project)}/files?pageSize=50" + (if (games.size == 1) "&gameVersion=${enc(games[0])}" else "") + if (l == null) "" else "&modLoaderType=$l").getJSONArray("data").objects() }
            .filter { it.optBoolean("isAvailable", true) }.distinctBy { it.getLong("id") }.map(::version)
            .filter { v -> v.getJSONArray("game_versions").let { a -> (0 until a.length()).any { a.getString(it) in games } } }.sortedByDescending { it.getString("date_published") }
    }

    /** Whether the player has to take this version from CurseForge's page. */
    fun byHand(version: JSONObject) = has(version.optString("project_id")) && version.getJSONArray("files").length() == 0

    private fun hand(mod: JSONObject, version: JSONObject, folder: String): Hand {
        val page = mod.optJSONObject("links")?.text("websiteUrl").orEmpty().takeIf { it.startsWith(PAGES) }
            ?: named[mod.optInt("classId")]?.let { "${PAGES}minecraft/$it/${mod.optString("slug")}" } ?: "${PAGES}projects/${mod.getLong("id")}"
        return Hand(version.getString("project_id"), mod.optString("name"), version.getString("name"), "${page.trimEnd('/')}/download/${version.getString("id")}", folder, version.getString("sha1"))
    }

    fun hand(version: JSONObject, folder: String) = hand(ask("/mods/${number(version.getString("project_id"))}").getJSONObject("data"), version, folder)

    /**
     * What a pack from CurseForge (its manifest.json) needs, written like Modrinth's index of a pack, and the files the player has
     * to get by hand. `files` and `mods` answer for lists of ids.
     */
    fun index(
        manifest: JSONObject, files: (List<Long>) -> List<JSONObject> = { bulk("/mods/files", "fileIds", it) }, mods: (List<Long>) -> List<JSONObject> = { bulk("/mods", "modIds", it) },
    ): Pair<JSONObject, List<Hand>> {
        val game = manifest.getJSONObject("minecraft")
        val needs = JSONObject().put("minecraft", game.getString("version"))
        val named = game.optJSONArray("modLoaders")?.objects().orEmpty().let { all -> all.firstOrNull { it.optBoolean("primary") } ?: all.firstOrNull() }?.optString("id").orEmpty()
        Loader.entries.firstOrNull { named.startsWith(it.word + "-") }?.let { needs.put(it.pack, named.substringAfter('-')) }
        val wanted = manifest.optJSONArray("files")?.objects().orEmpty().filter { it.optBoolean("required", true) }.map { it.getLong("projectID") to it.getLong("fileID") }
        val known = (if (wanted.isEmpty()) emptyList() else files(wanted.map { it.second })).associateBy { it.getLong("id") }
        val projects = (if (wanted.isEmpty()) emptyList() else mods(wanted.map { it.first })).associateBy { it.getLong("id") }
        val list = JSONArray()
        val hands = mutableListOf<Hand>()
        for ((project, id) in wanted) {
            val v = version(known[id] ?: throw Problem(t("CurseForge nie zna już pliku z tej paczki (numer $id).", "CurseForge no longer knows a file of this pack (number $id).")))
            val mod = projects[project] ?: JSONObject().put("id", project).put("name", v.getString("name"))
            val folder = when (mod.optInt("classId")) { 12 -> Kind.PACKS; 6552 -> Kind.SHADERS; DATAPACKS -> Kind.DATAPACKS; else -> Kind.MODS }.folder
            val file = v.getJSONArray("files").optJSONObject(0)
            if (file == null) hands += hand(mod, v, folder)
            else list.put(
                JSONObject().put("path", "$folder/${v.getString("name")}").put("project", MARK + project).put("hashes", file.getJSONObject("hashes")).put("fileSize", file.getLong("size")).put("downloads", JSONArray().put(file.getString("url"))),
            )
        }
        return JSONObject().put("name", manifest.optString("name")).put("dependencies", needs).put("files", list) to hands
    }
}

/** The files a profile still waits for: the player gets them from CurseForge's page. */
object Hands {
    const val FILE = "manual.json"

    fun of(p: Profile): List<Hand> = try {
        JSONArray(File(p.dir, FILE).readText()).objects().map { Hand(it.optString("project"), it.optString("title"), it.getString("name"), it.optString("page"), it.getString("folder"), it.optString("sha1")) }
    } catch (e: IOException) {
        emptyList()
    } catch (e: JSONException) {
        emptyList()
    }

    fun save(p: Profile, all: List<Hand>) {
        val to = File(p.dir, FILE)
        if (all.isEmpty()) {
            to.delete()
            return
        }
        val part = File(to.path + ".part")
        part.writeText(JSONArray(all.distinctBy { it.folder + "/" + it.name }.map { it.json() }).toString())
        part.replace(to)
    }

    fun add(p: Profile, more: List<Hand>) { if (more.isNotEmpty()) save(p, of(p).filter { old -> more.none { it.project == old.project } } + more) }
}
