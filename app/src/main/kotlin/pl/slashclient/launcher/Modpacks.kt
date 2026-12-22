package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipException
import java.util.zip.ZipFile
import org.json.JSONException
import org.json.JSONObject

/** Modpacks from Modrinth (.mrpack). Each one becomes a new profile, so nothing the player has can break. */
object Modpacks {
    /** What the launcher itself keeps in a profile's folder; a pack has no say in it. */
    private val launchers = setOf("profile.json", "profile.json.part", "installed", "modrinth.json", "modrinth.json.part")
    private val project = Regex("^https://cdn\\.modrinth\\.com/data/([A-Za-z0-9]+)/")

    /**
     * Makes a profile out of the pack. Everything is gathered in a folder of its own, which becomes a profile only when whole.
     * `progress` gets the downloaded and all bytes.
     */
    @Synchronized
    fun install(files: File, pack: File, versions: List<String>, progress: (Long, Long) -> Unit = { _, _ -> }): Profile {
        val stage = File(files, "modpack.part").apply { deleteRecursively(); mkdirs() }
        try {
            val (index, unpacked) = read(pack)
            val needs = index.getJSONObject("dependencies")
            val version = needs.getString("minecraft")
            if (!needs.has("fabric-loader")) {
                val other = listOf("neoforge" to "NeoForge", "forge" to "Forge", "quilt-loader" to "Quilt").firstOrNull { needs.has(it.first) }?.second
                throw Problem(if (other != null) t("Ta paczka jest dla $other. Na telefonie działają tylko paczki dla Fabrica.", "This pack is for $other. Only Fabric packs work on a phone.") else t("Ta paczka nie jest dla Fabrica.", "This pack is not for Fabric."))
            }
            if (version !in versions) throw Problem(t("Ta paczka jest dla Minecrafta $version. Na telefonie działają: ${versions.joinToString()}.", "This pack is for Minecraft $version. These work on a phone: ${versions.joinToString()}."))

            val known = mutableMapOf<String, String>()
            val todo = mutableListOf<Pair<GameFile, File>>()
            for (f in index.getJSONArray("files").objects()) {
                if (f.optJSONObject("env")?.optString("client") == "unsupported") continue
                val links = f.getJSONArray("downloads")
                val url = (0 until links.length()).map { links.getString(it) }.firstOrNull { it.startsWith("https://") } ?: throw IOException("no https: ${f.getString("path")}")
                val from = project.find(url)?.groupValues?.get(1)
                if (from == Mods.FABRIC_API) continue
                val to = inside(stage, f.getString("path")) ?: continue
                if (from != null) known[from] = to.relativeTo(stage).invariantSeparatorsPath
                todo.add(GameFile("${f.getJSONObject("hashes").getString("sha1").lowercase()} ${f.getLong("fileSize")} ${todo.size} $url") to to)
            }
            val total = todo.sumOf { it.first.size }
            val need = total + unpacked + (100L shl 20)
            if (files.usableSpace < need) throw Problem(t("Za mało miejsca: potrzeba ${need shr 20} MB, a wolne jest ${files.usableSpace shr 20} MB.", "Not enough space: ${need shr 20} MB needed, ${files.usableSpace shr 20} MB free."))
            val done = AtomicLong()
            Install.downloadAll(todo) { progress(done.addAndGet(it.toLong()), total) }

            // the pack's files for the player's side win over those for both sides
            for (part in listOf("overrides/", "client-overrides/")) unzip(pack.inputStream(), stage) { n ->
                n.replace('\\', '/').takeIf { it.startsWith(part) }?.removePrefix(part)?.takeIf { it.isNotEmpty() && File(it).normalize().path !in launchers }
            }
            val jars = File(stage, "mods").listFiles().orEmpty().associateWith { Mods.describe(it)?.id }
            jars.filter { (f, id) -> Mods.ours(f.name) || id in Mods.oursIds }.keys.forEach { it.delete() }

            val name = index.optString("name").trim().take(40).ifEmpty { "Minecraft $version" }
            Profiles.save(Profile(stage, version, name, false))
            val ids = jars.mapKeys { it.key.relativeTo(stage).invariantSeparatorsPath }
            Mods.remember(Profile(stage, version, name, false), known.mapNotNull { (p, path) -> (if (path.startsWith("mods/")) ids[path] else File(path).name)?.let { p to it } }.toMap())
            val dir = Profiles.next(files)
            dir.parentFile!!.mkdirs()
            if (!stage.renameTo(dir)) throw IOException("profile not moved")
            return Profile(dir, version, name, false)
        } finally {
            stage.deleteRecursively()
        }
    }

    /** The pack's list of files and how much its own files take unpacked. */
    private fun read(pack: File): Pair<JSONObject, Long> = try {
        ZipFile(pack).use { zip ->
            val e = zip.getEntry("modrinth.index.json") ?: throw JSONException("no index")
            val index = JSONObject(zip.getInputStream(e).use { String(it.readBytes()) })
            index.getJSONObject("dependencies").getString("minecraft")
            index to zip.entries().asSequence().sumOf { it.size.coerceAtLeast(0) }
        }
    } catch (e: ZipException) {
        throw Problem(t("To nie jest paczka modów z Modrinth (.mrpack).", "This is not a modpack from Modrinth (.mrpack)."))
    } catch (e: JSONException) {
        throw Problem(t("To nie jest paczka modów z Modrinth (.mrpack).", "This is not a modpack from Modrinth (.mrpack)."))
    }

    /** Where the pack's file goes; null for the launcher's own files. A path that leads outside the profile stops the pack. */
    private fun inside(stage: File, path: String): File? {
        val file = File(stage, path.replace('\\', '/')).canonicalFile
        val root = stage.canonicalFile
        if (file == root || !file.startsWith(root)) throw IOException("bad path in modpack: $path")
        return file.relativeTo(root).path.let { if (it in launchers) null else File(stage, it) }
    }
}
