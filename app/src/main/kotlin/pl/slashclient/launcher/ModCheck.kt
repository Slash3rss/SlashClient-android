package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Whether the mods of a profile fit each other, before the game is started: the PC launcher's modcheck.ts. */
object ModCheck {
    /** Another mod a mod asks for (or does not work with), in versions `ranges`: any of them, written as the loader writes them. */
    class Need(val id: String, val loader: Loader, val ranges: List<String>)

    /** One jar; `versions` has its own id and those of the mods packed inside it. */
    class Meta(val file: String, val id: String, val name: String, val version: String, val loaders: Set<Loader>, val versions: Map<String, String>, val needs: List<Need>, val breaks: List<Need>)

    /** `missing`: the id of a mod to add. Without `stops` the game may still start. */
    class Trouble(val text: String, val stops: Boolean, val missing: String = "")

    /** The game, the loader and what the launcher adds by itself; Fabric API is a few dozen mods called fabric-something. */
    private val builtIn = setOf(
        "minecraft", "java", "fabricloader", "fabric-loader", "quilt_loader", "forge", "neoforge", "javafml", "lowcodefml", "mixinextras", "quilt_base", "fabric", "fabric-api", "slashclient-hud", "slashclient_hud", "",
    )
    private fun builtIn(n: Need) = n.id in builtIn || n.loader in setOf(Loader.FABRIC, Loader.QUILT) && Regex("fabric-[\\w-]+-v\\d+|fabric-api-base|quilted_fabric_api|qsl").matches(n.id)

    /** Runs Fabric's mods on Forge and NeoForge, with rules of its own. */
    private const val CONNECTOR = "connectormod"

    fun of(p: Profile): List<Trouble> = check(File(p.dir, "mods").listFiles().orEmpty().filter { it.name.endsWith(".jar") && !Mods.ours(it.name) }.sortedBy { it.name }.mapNotNull(::read), p.loader, p.version, Mods.list(p).filter { !it.on }.map { it.id }.toSet())

    // ---- reading

    private class Reader(val file: String) {
        var id = ""
        var name = ""
        var version = ""
        val loaders = mutableSetOf<Loader>()
        val versions = mutableMapOf<String, String>()
        val needs = mutableListOf<Need>()
        val breaks = mutableListOf<Need>()

        fun mod(id: String, name: String, version: String, top: Boolean) {
            if (id.isEmpty()) return
            if (top && this.id.isEmpty()) {
                this.id = id
                this.name = name.ifEmpty { id }
                this.version = version
            }
            versions.putIfAbsent(id, version)
        }

        private fun ranges(v: Any?): List<String> = when (v) {
            is JSONArray -> (0 until v.length()).map { v.get(it).toString() }
            is String -> listOf(v)
            // Quilt also has ways to say "any of" and "all of"; those are left to the game
            else -> listOf("*")
        }

        fun fabric(j: JSONObject, top: Boolean) {
            loaders += Loader.FABRIC
            mod(j.getString("id"), j.optString("name"), j.optString("version"), top)
            j.optJSONArray("provides")?.let { a -> (0 until a.length()).forEach { versions.putIfAbsent(a.optString(it), j.optString("version")) } }
            if (!top) return
            for ((name, to) in listOf("depends" to needs, "breaks" to breaks)) j.optJSONObject(name)?.let { d -> d.keys().forEach { to += Need(it, Loader.FABRIC, ranges(d.get(it))) } }
        }

        fun quilt(j: JSONObject, top: Boolean) {
            loaders += Loader.QUILT
            mod(j.getString("id"), j.optJSONObject("metadata")?.optString("name").orEmpty(), j.optString("version"), top)
            fun each(name: String) = j.optJSONArray(name)?.let { a -> (0 until a.length()).map(a::get) }.orEmpty()
            for (one in each("provides")) versions.putIfAbsent((one as? JSONObject)?.optString("id") ?: one.toString(), j.optString("version"))
            if (!top) return
            for ((name, to) in listOf("depends" to needs, "breaks" to breaks)) for (one in each(name)) {
                if (one is String) to += Need(one.substringAfter(':'), Loader.QUILT, listOf("*"))
                else if (one is JSONObject && !one.optBoolean("optional")) to += Need(one.optString("id").substringAfter(':'), Loader.QUILT, ranges(one.opt("versions")))
            }
        }

        fun toml(text: String, loader: Loader, top: Boolean) {
            loaders += loader
            for (part in Mods.parts(text)) {
                if (part.startsWith("[[mods]]")) mod(Mods.value(part, "modId"), Mods.value(part, "displayName"), Mods.value(part, "version").takeIf { !it.startsWith("$") }.orEmpty(), top)
                if (!top || !part.startsWith("[[dependencies")) continue
                val type = Mods.value(part, "type").lowercase()
                val need = Need(Mods.value(part, "modId"), loader, listOf(Mods.value(part, "versionRange")))
                if (type == "incompatible") breaks += need
                else if (if (type.isEmpty()) Mods.value(part, "mandatory") != "false" else type == "required") needs += need
            }
        }
    }

    /** null for a jar that does not say what it is. */
    fun read(f: File): Meta? = try {
        val r = Reader(f.name)
        ZipFile(f).use { zip -> look(r, zip.entries().asSequence().map { it.name }, true, 0) { name -> zip.getInputStream(zip.getEntry(name)) } }
        if (r.loaders.isEmpty() || r.versions.isEmpty()) null
        else r.id.ifEmpty { r.versions.keys.first() }.let { Meta(f.name, it, r.name.ifEmpty { it }, r.version, r.loaders, r.versions, r.needs, r.breaks) }
    } catch (e: IOException) {
        null
    }

    private fun wanted(name: String) = name in setOf("fabric.mod.json", "quilt.mod.json", "META-INF/neoforge.mods.toml", "META-INF/mods.toml") || Regex("META-INF/(jars|jarjar)/[^/]+\\.jar").matches(name)

    private fun look(r: Reader, names: Sequence<String>, top: Boolean, depth: Int, open: (String) -> InputStream) {
        for (name in names.filter(::wanted).toList()) try {
            if (name.endsWith(".jar")) {
                if (depth >= 2) continue
                val inside = mutableMapOf<String, ByteArray>()
                ZipInputStream(open(name)).use { zip -> generateSequence { zip.nextEntry }.filter { wanted(it.name) }.forEach { inside[it.name] = zip.readBytes() } }
                look(r, inside.keys.asSequence(), false, depth + 1) { inside.getValue(it).inputStream() }
            } else {
                val text = open(name).use { String(it.readBytes()) }
                when (name) {
                    "fabric.mod.json" -> r.fabric(JSONObject(text), top)
                    "quilt.mod.json" -> r.quilt(JSONObject(text).getJSONObject("quilt_loader"), top)
                    else -> r.toml(text, if ("neoforge" in name) Loader.NEOFORGE else Loader.FORGE, top)
                }
            }
        } catch (e: JSONException) {
            // a mistake of the mod's author; what the rest says still counts
        }
    }

    // ---- the check

    fun check(mods: List<Meta>, loader: Loader, game: String, off: Set<String> = emptySet()): List<Trouble> {
        val out = mutableListOf<Trouble>()
        val connector = loader.installer && mods.any { CONNECTOR in it.versions }
        val reads = when (loader) { Loader.QUILT -> listOf(Loader.QUILT, Loader.FABRIC); Loader.NEOFORGE -> listOf(Loader.NEOFORGE, Loader.FORGE); else -> listOf(loader) }
        val (fit, strange) = mods.partition { m -> m.loaders.any { it in reads } || connector && Loader.FABRIC in m.loaders }
        for (m in strange) out += Trouble(t("${m.name} jest dla: ${m.loaders.joinToString { it.title }}, a profil ma ${loader.title}.", "${m.name} is for ${m.loaders.joinToString { it.title }}, and the profile has ${loader.title}."), true)
        for ((_, same) in fit.groupBy { it.id }) if (same.size > 1) out += Trouble(t("${same[0].name} jest dwa razy: ${same.joinToString { it.file }}.", "${same[0].name} is there twice: ${same.joinToString { it.file }}."), true)

        // a mod itself comes before copies of it packed in other mods
        val versions = fit.associate { it.id to it.version }.let { own -> fit.flatMap { it.versions.toList() }.reversed().toMap() + own }
        val names = fit.associate { it.id to it.name }
        for (m in fit) {
            // a jar for a few loaders has a list for each, and only the one the game reads counts
            val by = reads.firstOrNull { it in m.loaders } ?: continue
            for (n in m.needs.filter { it.loader == by }) {
                val wants = n.ranges.filter { it.isNotEmpty() && it != "*" }.joinToString(t(" lub ", " or "))
                if (n.id == "minecraft") {
                    if (Regex("\\d+(\\.\\d+)+").matches(game) && fits(game, n) == false) out += Trouble(t("${m.name} nie działa z Minecraftem $game (potrzebuje $wants).", "${m.name} does not work with Minecraft $game (it needs $wants)."), true)
                    continue
                }
                if (builtIn(n)) continue
                val have = versions[n.id] ?: versions[n.id.replace('-', '_')].takeIf { connector }
                if (have == null) out += Trouble(if (n.id in off) t("${m.name} potrzebuje moda „${n.id}”, który jest wyłączony.", "${m.name} needs the mod “${n.id}”, which is switched off.") else t("${m.name} potrzebuje moda „${n.id}”, którego brakuje.", "${m.name} needs the mod “${n.id}”, which is missing."), true, n.id)
                else if (have.isNotEmpty() && fits(have, n) == false) out += Trouble(t("${m.name} potrzebuje „${names[n.id] ?: n.id}” w wersji $wants, a jest $have.", "${m.name} needs “${names[n.id] ?: n.id}” in version $wants, and there is $have."), false)
            }
            for (n in m.breaks.filter { it.loader == by && it.id !in builtIn && it.id !in m.versions }) {
                val have = versions[n.id] ?: continue
                if (have.isEmpty() || fits(have, n) != false) out += Trouble(t("${m.name} nie działa razem z „${names[n.id] ?: n.id}”.", "${m.name} does not work together with “${names[n.id] ?: n.id}”."), true)
            }
        }
        // one line for a missing mod is enough, however many need it
        return out.distinctBy { if (it.missing.isEmpty()) it.text else "missing:" + it.missing }.sortedByDescending { it.stops }
    }

    // ---- versions

    /** `early` is what follows the dash; a version without it comes after all that have one. */
    private class Number(val parts: List<Int>, val early: String = "")

    /** "1.21.4", "0.9.2+mc1.21" and "26.1-rc1"; null for anything else. */
    private fun number(v: String) = Regex("(\\d+(?:\\.\\d+)*)(-.+)?").matchEntire(v.trim().removePrefix("v").substringBefore('+'))
        ?.let { m -> Number(m.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }, m.groupValues[2].removePrefix("-")) }

    private fun order(a: Number, b: Number) = (0 until maxOf(a.parts.size, b.parts.size)).map { a.parts.getOrElse(it) { 0 }.compareTo(b.parts.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } ?: early(a.early, b.early)

    /** "6.8.6" and "6.9.1" or "rc1" and "rc2": piece by piece, numbers before words. */
    private fun early(a: String, b: String): Int {
        if (a.isEmpty() || b.isEmpty()) return b.length.compareTo(a.length)
        val (x, y) = listOf(a, b).map { it.split('.') }
        return x.zip(y).map { (p, q) ->
            val (n, m) = p.toIntOrNull() to q.toIntOrNull()
            if (n != null && m != null) n.compareTo(m) else if (n != null) -1 else if (m != null) 1 else p.compareTo(q)
        }.firstOrNull { it != 0 } ?: x.size.compareTo(y.size)
    }

    /** Whether a version is one of those a mod asks for; null when that cannot be told, and then nobody is warned. */
    fun fits(version: String, need: Need): Boolean? {
        val all = need.ranges.map { if (need.loader.installer) maven(version, it) else fabric(version, it) }
        return if (true in all) true else if (all.isEmpty() || null in all) null else false
    }

    /** ">=1.21 <1.22", "~1.21.1", "1.21.x" or "*". */
    private fun fabric(version: String, range: String): Boolean? {
        val have = number(version)
        var unsure = false
        for (one in range.trim().split(Regex("\\s+")).filter { it.isNotEmpty() && it !in setOf("*", "x", "X") }) {
            val (_, op, rest) = Regex("(>=|<=|>|<|=|~|\\^)?(.*)").matchEntire(one)!!.groupValues
            // "1.21.2-" also takes what came before the finished 1.21.2
            val target = rest.removeSuffix("-")
            val open = Regex("(.*?)\\.[xX*](\\..*)?").matchEntire(target)
            val to = number(open?.groupValues?.get(1) ?: target)
            if (have == null || to == null) { unsure = true; continue }
            val c = order(have, to)
            fun below(next: List<Int>) = order(have, Number(next)) < 0
            val ok = if (open != null) to.parts.withIndex().all { (i, n) -> have.parts.getOrElse(i) { 0 } == n } else when (op) {
                ">=" -> c >= 0 || rest.endsWith("-") && have.parts == to.parts
                "<=" -> c <= 0
                ">" -> c > 0
                "<" -> c < 0 && !(rest.endsWith("-") && have.parts == to.parts)
                "~" -> c >= 0 && below(listOf(to.parts[0], to.parts.getOrElse(1) { 0 } + 1))
                "^" -> c >= 0 && below(listOf(to.parts[0] + 1))
                else -> c == 0
            }
            if (!ok) return false
        }
        return if (unsure) null else true
    }

    /** "[1.21,1.22)", "[47,)" or "(,2]"; a bare version means any. */
    private fun maven(version: String, range: String): Boolean? {
        if (range.none { it == '[' || it == '(' }) return true
        val have = number(version) ?: return null
        val all = Regex("([\\[(])\\s*([^,\\])]*?)\\s*(?:(,)\\s*([^\\])]*?)\\s*)?([\\])])").findAll(range).toList()
        if (all.isEmpty()) return null
        return all.any { m ->
            val (from, low, comma, high, to) = m.groupValues.drop(1)
            val top = if (comma.isEmpty()) low else high
            val a = if (low.isEmpty()) 1 else order(have, number(low) ?: return null)
            val b = if (top.isEmpty()) -1 else order(have, number(top) ?: return null)
            (a > 0 || a == 0 && from == "[") && (b < 0 || b == 0 && to == "]")
        }
    }

    // ---- adding what is missing

    private val aliases = mapOf(
        "cloth_config" to "cloth-config", "architectury" to "architectury-api", "yet_another_config_lib_v3" to "yacl", "puzzleslib" to "puzzles-lib", "forgeconfigapiport" to "forge-config-api-port", "owo" to "owo-lib",
        "cardinal-components-base" to "cardinal-components-api", "resourcefullib" to "resourceful-lib", "resourcefulconfig" to "resourceful-config", "bookshelf" to "bookshelf-lib",
    )

    /** Switches on what the player has, looks for the other mods by their ids and adds those it finds; returns the ids it did not find. */
    fun add(cache: File, p: Profile, ids: List<String>): List<String> = ids.filterNot { id ->
        Mods.list(p).firstOrNull { !it.on && it.id == id }?.let {
            Mods.turn(it, true)
            return@filterNot true
        }
        val names = listOfNotNull(aliases[id], id, id.replace('_', '-')).distinct().filter(Regex("[\\w-]+")::matches)
        val project = names.firstNotNullOfOrNull { name ->
            try { Mods.versions(name, Kind.MODS, listOf(p.version), Kind.MODS.loaders(p)).firstOrNull()?.getString("project_id") } catch (e: IOException) { null }
        } ?: names.firstNotNullOfOrNull { name ->
            try { Curse.search("", Kind.MODS, listOf(p.version), 0, Kind.MODS.loaders(p), name).firstOrNull()?.project } catch (e: IOException) { null }
        } ?: return@filterNot false
        try { Mods.install(cache, p, Kind.MODS, project).none { it.project == project } } catch (e: IOException) { false }
    }
}
