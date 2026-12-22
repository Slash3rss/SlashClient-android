package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * A profile as one file, the same as the PC launcher writes and reads (its profilePack.ts): a Modrinth .mrpack, where mods that
 * Modrinth hosts are only links, plus the launcher's own settings in one more file. Accounts are never in it.
 */
object ProfilePack {
    private const val INDEX = "modrinth.index.json"
    private const val SETTINGS = "slashclient.profile.json"
    private val content = listOf("mods", "resourcepacks", "shaderpacks")
    private val config = listOf("config", "defaultconfigs", "kubejs", "scripts")

    /** What the launcher itself keeps in a profile's folder; a file from someone else has no say in it. */
    private val launchers = setOf("profile.json", "modrinth.json", "installed")

    /** `links` finds where files can be downloaded, by their SHA-1; those it does not know go into the pack whole. */
    fun write(p: Profile, loader: String, worlds: Boolean, to: OutputStream, links: (List<String>) -> Map<String, String>) {
        // mods switched off and our own mod, which every launcher of ours adds by itself, stay home; so do they on a PC
        val files = content.flatMap { d -> File(p.dir, d).listFiles().orEmpty().filter { !it.name.startsWith(".") && !it.name.endsWith(".disabled") && !it.name.endsWith(".part") && !it.name.startsWith("slashclient-hud") } }
        val sums = files.filter { it.isFile }.associateWith(::sums)
        val urls = links(sums.values.map { it.first })
        val listed = JSONArray()
        ZipOutputStream(to.buffered()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            fun pack(f: File): Unit = f.walkTopDown().filter { it.isFile && it.name != "session.lock" }.forEach { one ->
                zip.putNextEntry(ZipEntry("overrides/" + one.relativeTo(p.dir).invariantSeparatorsPath))
                one.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            for (f in files) {
                val (sha1, sha512) = sums[f] ?: Pair("", "")
                val url = urls[sha1]
                if (url == null) pack(f)
                else listed.put(
                    JSONObject().put("path", f.relativeTo(p.dir).invariantSeparatorsPath).put("hashes", JSONObject().put("sha1", sha1).put("sha512", sha512))
                        .put("env", JSONObject().put("client", "required").put("server", "required")).put("downloads", JSONArray().put(url)).put("fileSize", f.length()),
                )
            }
            for (name in config + "servers.dat" + if (worlds) listOf("saves") else emptyList()) File(p.dir, name).let { if (it.exists()) pack(it) }
            // Vulkan is this phone's need, a PC picks for itself
            File(p.dir, "options.txt").let { f -> if (f.exists()) put("overrides/options.txt", f.readLines().filter { !it.startsWith("preferredGraphicsBackend:") }.joinToString("\n", postfix = "\n").toByteArray()) }
            if (p.icon == "custom" && p.picture.exists()) pack(p.picture)
            val parts = JSONArray(content + listOf("config", "options", "servers", "settings") + if (worlds) listOf("worlds") else emptyList())
            // without the memory: what is right for a phone is wrong for a PC and the other way round
            put(SETTINGS, JSONObject().put("format", 1).put("parts", parts).put("name", p.name).put("versionId", p.version).put("loader", "fabric").put("loaderVersion", "").put("icon", p.icon).put("hud", true).toString(2).toByteArray())
            put(
                INDEX,
                JSONObject().put("formatVersion", 1).put("game", "minecraft").put("versionId", "1.0.0").put("name", p.name).put("summary", t("Profil wyeksportowany z SlashClient", "Profile exported from SlashClient"))
                    .put("files", listed).put("dependencies", JSONObject().put("minecraft", p.version).put("fabric-loader", loader)).toString(2).toByteArray(),
            )
        }
    }

    private fun sums(f: File): Pair<String, String> {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val sha512 = MessageDigest.getInstance("SHA-512")
        DigestInputStream(DigestInputStream(f.inputStream(), sha1), sha512).use { i -> ByteArray(64 * 1024).let { b -> while (i.read(b) >= 0) Unit } }
        return Install.hex(sha1.digest()) to Install.hex(sha512.digest())
    }

    /** Where Modrinth keeps files with these sums. Without a connection nothing: then the pack just carries them all. */
    fun modrinth(sha1s: List<String>): Map<String, String> = try {
        if (sha1s.isEmpty()) emptyMap() else {
            val c = URL("https://api.modrinth.com/v2/version_files").openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", "SlashClient-Android/${BuildConfig.VERSION_NAME}")
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                c.outputStream.use { it.write(JSONObject().put("hashes", JSONArray(sha1s)).put("algorithm", "sha1").toString().toByteArray()) }
                if (c.responseCode != 200) throw IOException("Modrinth ${c.responseCode}")
                val found = JSONObject(c.inputStream.use { String(it.readBytes()) })
                sha1s.mapNotNull { sha1 ->
                    found.optJSONObject(sha1)?.getJSONArray("files")?.each()?.firstOrNull { it.getJSONObject("hashes").optString("sha1") == sha1 }?.getString("url")?.takeIf { it.startsWith("https://") }?.let { sha1 to it }
                }.toMap()
            } finally {
                c.disconnect()
            }
        }
    } catch (e: IOException) {
        emptyMap()
    } catch (e: JSONException) {
        emptyMap()
    }

    private fun JSONArray.each() = (0 until length()).map { getJSONObject(it) }

    // ---- reading

    /** A pack the player picked: what it holds, before anything is done with it. */
    class Pack(val file: File, val name: String, val version: String, val icon: String, val links: List<JSONObject>, val mods: Int, val worlds: Int, val size: Long, /** Mods their authors let one download only by hand. */ val byHand: List<String>)

    fun open(file: File, versions: List<String>): Pack = try {
        ZipFile(file).use { zip ->
            fun json(name: String) = zip.getEntry(name)?.let { e -> JSONObject(zip.getInputStream(e).use { String(it.readBytes()) }) }
            val index = json(INDEX) ?: throw notOne()
            // a damaged settings file: the profile itself is still fine
            val own = try { json(SETTINGS) } catch (e: JSONException) { null }
            val needs = index.getJSONObject("dependencies")
            val other = listOf("neoforge" to "NeoForge", "forge" to "Forge", "quilt-loader" to "Quilt").firstOrNull { needs.has(it.first) }?.second
            if (other != null) throw Problem(t("Ten profil jest dla $other. Na telefonie działają tylko profile z Fabric.", "This profile is for $other. Only Fabric profiles work on a phone."))
            val version = needs.getString("minecraft")
            if (version !in versions) throw Problem(t("Ten profil jest dla Minecrafta $version. Na telefonie działają: ${versions.joinToString()}.", "This profile is for Minecraft $version. These work on a phone: ${versions.joinToString()}."))
            val links = index.getJSONArray("files").each().filter { it.optJSONObject("env")?.optString("client") != "unsupported" && !ours(it.getString("path")) }
            val inside = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            val packed = inside.map { it.name.replace('\\', '/') }.filter { "overrides/" in it }.map { it.substringAfter("overrides/") }
            val hand = own?.optJSONArray("manualFiles")
            Pack(
                file, (own?.optString("name")?.ifEmpty { null } ?: index.optString("name")).trim().take(40).ifEmpty { "Minecraft $version" }, version,
                own?.optString("icon")?.takeIf { it == "custom" || Regex("block:[a-z-]+").matches(it) } ?: "", links,
                (links.map { it.getString("path") } + packed.filter { !ours(it) }).count { it.startsWith("mods/") && it.endsWith(".jar") },
                packed.filter { it.startsWith("saves/") }.map { it.split('/')[1] }.distinct().size,
                links.sumOf { it.optLong("fileSize") } + inside.sumOf { it.size.coerceAtLeast(0) },
                if (hand == null) emptyList() else hand.each().map { it.optString("title") },
            )
        }
    } catch (e: ZipException) {
        throw notOne()
    } catch (e: JSONException) {
        throw notOne()
    }

    private fun notOne() = Problem(t("To nie jest profil z SlashClient (plik .mrpack).", "This is not a profile from SlashClient (an .mrpack file)."))

    /** Fabric API and our mod come with the app, each version with the one that fits it. */
    private fun ours(path: String) = path.startsWith("mods/") && Mods.ours(path.removePrefix("mods/"))

    /** Always a new profile: nothing the player has is touched. `progress` gets how many files are here and how many there are. */
    fun import(files: File, pack: Pack, taken: List<String>, progress: (Int, Int) -> Unit): Profile {
        val need = pack.size + (100L shl 20)
        if (files.usableSpace < need) throw Storage.full(need, files)
        return Profiles.build(files, Profile(files, pack.version, Profiles.freeName(pack.name, taken), false, pack.icon)) { dir ->
            for ((i, f) in pack.links.withIndex()) {
                progress(i, pack.links.size)
                val to = File(dir, f.getString("path").replace('\\', '/'))
                if (!to.canonicalPath.startsWith(dir.canonicalPath + File.separator)) throw IOException("bad path in pack: ${f.getString("path")}")
                val links = f.getJSONArray("downloads")
                val url = (0 until links.length()).map { links.getString(it) }.firstOrNull { it.startsWith("https://") } ?: throw IOException("no address: ${to.name}")
                Install.download(GameFile("${f.getJSONObject("hashes").getString("sha1").lowercase()} ${f.optLong("fileSize")} $i $url"), to) {}
            }
            // the files meant for the player's side win over those for both sides
            for (side in listOf("overrides/", "client-overrides/")) unzip(pack.file.inputStream(), dir) { n ->
                n.replace('\\', '/').takeIf { it.startsWith(side) }?.removePrefix(side)?.takeIf { it.isNotEmpty() && it !in launchers && !ours(it) }
            }
            // a PC's distances and frame limits would choke a phone: without them the game starts with ours
            val options = File(dir, "options.txt")
            if (options.exists()) options.writeText(options.readLines().filter { it.substringBefore(':') !in setOf("renderDistance", "simulationDistance", "maxFps", "guiScale", "fullscreenResolution") }.joinToString("\n", postfix = "\n"))
        }
    }
}
