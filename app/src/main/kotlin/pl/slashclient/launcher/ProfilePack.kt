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
    const val SETTINGS = "slashclient.profile.json"
    private val content = listOf("mods", "resourcepacks", "shaderpacks")
    private val config = listOf("config", "defaultconfigs", "kubejs", "scripts")

    /** What the launcher itself keeps in a profile's folder; a file from someone else has no say in it. */
    private val launchers = setOf("profile.json", "modrinth.json", "installed", CloudLink.FILE, Modpacks.FILE, Hands.FILE)

    /**
     * `links` finds where files can be downloaded, by their SHA-1; those it does not know go into the pack whole.
     * For someone else the pack can go without the player's `options` and `servers`, and without the files and folders in `skip`.
     * A copy for the `cloud` also says what was left out, so another device does not take that for deleted.
     */
    fun write(p: Profile, loader: String, worlds: Boolean, to: OutputStream, options: Boolean = true, servers: Boolean = true, skip: Set<String> = emptySet(), cloud: Boolean = false, links: (List<String>) -> Map<String, String>) {
        // mods switched off and our own mod, which every launcher of ours adds by itself, stay home; so do they on a PC
        val files = content.flatMap { d -> own(p, d) }.filter { !left(it.relativeTo(p.dir).invariantSeparatorsPath, skip) }
        val sums = files.filter { it.isFile }.associateWith(::sums)
        val urls = links(sums.values.map { it.first })
        val listed = JSONArray()
        ZipOutputStream(to.buffered()).use { zip ->
            fun put(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            fun pack(f: File): Unit = f.walkTopDown().filter { it.isFile && it.name != "session.lock" && !left(it.relativeTo(p.dir).invariantSeparatorsPath, skip) }.forEach { one ->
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
            for (name in config + (if (servers) listOf("servers.dat") else emptyList()) + if (worlds) listOf("saves") else emptyList()) File(p.dir, name).let { if (it.exists()) pack(it) }
            // Vulkan is this phone's need, a PC picks for itself
            File(p.dir, "options.txt").let { f -> if (options && f.exists() && f.name !in skip) put("overrides/options.txt", f.readLines().filter { !it.startsWith("preferredGraphicsBackend:") }.joinToString("\n", postfix = "\n").toByteArray()) }
            if (p.icon == "custom" && p.picture.exists()) pack(p.picture)
            val parts = JSONArray(content + listOfNotNull("config", "options".takeIf { options }, "servers".takeIf { servers }, "settings", "worlds".takeIf { worlds }))
            // without the memory: what is right for a phone is wrong for a PC and the other way round
            put(SETTINGS, JSONObject().put("format", 1).put("parts", parts).put("name", p.name).put("versionId", p.version).put("loader", if (p.plain) "vanilla" else p.loader.word).put("loaderVersion", if (p.plain) "" else p.loaderVersion).put("icon", p.icon).put("hud", p.hud).put("jvmArgs", if (SETTINGS in skip) "" else travelling(p.java)).apply { if (cloud) put("cloudSkip", JSONArray(skip.sorted())) }.toString(2).toByteArray())
            put(
                INDEX,
                JSONObject().put("formatVersion", 1).put("game", "minecraft").put("versionId", "1.0.0").put("name", p.name).put("summary", t("Profil wyeksportowany z SlashClient", "Profile exported from SlashClient"))
                    .put("files", listed).put("dependencies", JSONObject().put("minecraft", p.version).apply { if (!p.plain) put(p.loader.pack, loader) }).toString(2).toByteArray(),
            )
        }
    }

    /** Options for Java that are right on another device too: the memory of a phone is wrong for a PC and the other way round. */
    fun travelling(java: String) = java.replace(Regex("(?<!\\S)-Xm[xsn]\\S*"), " ").trim().replace(Regex(" {2,}"), " ")

    private fun own(p: Profile, folder: String) = File(p.dir, folder).listFiles().orEmpty().filter { !it.name.startsWith(".") && !it.name.endsWith(".disabled") && !it.name.endsWith(".part") && !it.name.startsWith("slashclient-hud") }

    /** Whether a path is left out, by itself or with a folder it is in. */
    fun left(path: String, skip: Set<String>) = skip.isNotEmpty() && path.split('/').let { parts -> parts.indices.any { parts.take(it + 1).joinToString("/") in skip } }

    /** Where everything a copy for the account carries is. */
    fun parts(p: Profile) = (content + config + "options.txt" + "servers.dat").map { File(p.dir, it) }.filter { it.exists() }

    /** What a player can leave out of the copy, by folders, each file with its size; single files are under an empty name. */
    fun choices(p: Profile): Map<String, List<Pair<String, Long>>> = (content + config).associateWith { d -> own(p, d).sortedBy { it.name.lowercase() }.map { f -> "$d/${f.name}" to f.walkTopDown().filter { it.isFile }.sumOf { it.length() } } }
        .filterValues { it.isNotEmpty() } + mapOf("" to listOf("options.txt", "servers.dat").map { File(p.dir, it) }.filter { it.exists() }.map { it.name to it.length() })

    /** Settings files of the kinds searched for secrets, as in the PC launcher's profileShare.ts. */
    private val texts = Regex("\\.(json5?|jsonc|toml|properties|cfg|conf|ini|ya?ml|txt|js|snbt)$", RegexOption.IGNORE_CASE)
    private val secret = Regex("(pass(word|wd|phrase)?|token|secret|api[_-]?key|private[_-]?key|access[_-]?key|auth[_-]?key|webhook|credentials?)", RegexOption.IGNORE_CASE)
    private val setting = Regex("""["']?([\w.-]{2,64})["']?\s*[:=]\s*(?:"([^"\n]*)"|'([^'\n]*)'|([^\s,;#}\]"']+))""")
    private val harmless = Regex("""(true|false|null|none|nil|undefined|yes|no|on|off|default|changeme|your[\w-]*|<[^>]*>|\$\{[^}]*\}|-?\d+(\.\d+)?)""", RegexOption.IGNORE_CASE)
    private val about = Regex("(count|length|size|enabled|visible|timeout|duration|limit|max|min)$", RegexOption.IGNORE_CASE)
    private val webhook = Regex("""https://(?:\w+\.)?discord(?:app)?\.com/api/webhooks/\d+/[\w-]+""")

    /** Names of the settings in a text that look like they hold a password or a token, never the values. */
    fun secrets(text: String): List<String> = (setting.findAll(text).filter { m ->
        val value = (2..4).firstNotNullOfOrNull { m.groups[it]?.value }.orEmpty().trim()
        secret.containsMatchIn(m.groupValues[1]) && value.length >= 4 && !harmless.matches(value) && !about.containsMatchIn(m.groupValues[1])
    }.map { it.groupValues[1] } + if (webhook.containsMatchIn(text)) listOf("webhook URL") else emptyList()).distinct().take(6).toList()

    /** Files that should not go to someone else unasked (SETTINGS for the options for Java): with what looks like a secret in them, or (an empty list) too big to search. */
    fun risky(p: Profile, options: Boolean): Map<String, List<String>> = (config + if (options) listOf("options.txt") else emptyList())
        .flatMap { File(p.dir, it).walkTopDown().filter { f -> f.isFile && texts.containsMatchIn(f.name) } }
        .associate { f -> f.relativeTo(p.dir).invariantSeparatorsPath to if (f.length() > 1 shl 20) emptyList() else secrets(f.readText()).ifEmpty { null } }
        .mapNotNull { (name, keys) -> keys?.let { name to it } }.toMap() + secrets(p.java).let { if (it.isEmpty()) emptyMap() else mapOf(SETTINGS to it) }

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
    class Pack(val file: File, val name: String, val version: String, val icon: String, val links: List<JSONObject>, val mods: Int, val worlds: Int, val size: Long, /** Mods their authors let one download only by hand. */ val byHand: List<String>, /** Profile.kind */ val kind: String = "", val noHud: Boolean = false, val java: String = "")

    fun open(file: File, versions: List<String>): Pack = try {
        ZipFile(file).use { zip ->
            fun json(name: String) = zip.getEntry(name)?.let { e -> JSONObject(zip.getInputStream(e).use { String(it.readBytes()) }) }
            val index = json(INDEX) ?: throw notOne()
            // a damaged settings file: the profile itself is still fine
            val own = try { json(SETTINGS) } catch (e: JSONException) { null }
            val needs = index.getJSONObject("dependencies")
            val version = needs.getString("minecraft")
            Install.unsupported(version, versions)?.let { throw Problem(it) }
            val loader = Loader.of(needs)
            if (loader != null && !loader.may(version)) throw Modpacks.tooOld(loader, version)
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
                if (loader != null && loader != Loader.FABRIC) loader.kind else if (own == null) "" else if (own.optString("loader") == "vanilla") Profile.PLAIN else if (!own.optBoolean("hud", true)) Profile.NO_HUD else "",
                loader != null && own?.optBoolean("hud", true) == false, travelling(own?.optString("jvmArgs").orEmpty().take(2000)),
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
        return Profiles.build(files, Profile(files, pack.version, Profiles.freeName(pack.name, taken), false, pack.icon, kind = pack.kind, java = pack.java, noHud = pack.noHud)) { dir ->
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
