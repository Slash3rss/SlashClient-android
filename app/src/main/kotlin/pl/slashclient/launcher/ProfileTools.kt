package pl.slashclient.launcher

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater
import org.json.JSONException
import org.json.JSONObject

/** The player's own options for the game's Java. */
object JavaArgs {
    private val size = Regex("-X(mx|ms|mn|ss)(\\d+)([kKmMgG]?)")

    /** Those our Java takes when it is started from an app and not from a command line. */
    private val known = Regex("-D[^=\\s]+(=.*)?|-XX:.+|-X(int|comp|mixed)|-X(log|share)(:.*)?|-(ea|da|esa|dsa)(:.*)?|-verbose(:.*)?|--(add-opens|add-exports|add-reads|add-modules|enable-native-access)=.+|--enable-preview")

    /** What the launcher itself says to Java, and the game would not start with another value. */
    private val ours = listOf("-Djava.class.path", "-Djava.ext.dirs", "-Djava.home", "-Dslash.", "-XX:Flags=", "-XX:VMOptionsFile=")

    private fun megabytes(word: String) = size.matchEntire(word)?.let { m -> (m.groupValues[2].toLongOrNull() ?: Long.MAX_VALUE).toDouble() * when (m.groupValues[3].lowercase()) { "k" -> 1.0 / 1024; "m" -> 1.0; "g" -> 1024.0; else -> 1.0 / (1 shl 20) } } ?: 0.0

    /** One word each; `--add-opens a=b` is two on a command line and one here. */
    fun split(text: String): List<String> {
        val words = Regex("(?:[^\\s\"]+|\"[^\"]*\")+").findAll(text).map { it.value.replace("\"", "") }.toList()
        val out = mutableListOf<String>()
        for (w in words) if (out.isNotEmpty() && !w.startsWith("-") && out.last().let { it.startsWith("--") && '=' !in it && it != "--enable-preview" }) out[out.lastIndex] += "=$w" else out += w
        return out
    }

    /** Those with which the game would not start. `memory`: what the profile gives the game, in MB. As on a PC, the player's own -Xmx wins over it. */
    fun wrong(words: List<String>, memory: Int, oldJava: Boolean): List<String> {
        val most = words.lastOrNull { it.startsWith("-Xmx") }?.let(::megabytes) ?: memory.toDouble()
        // Java takes one of its garbage collectors, never two
        val collectors = words.filter { Regex("-XX:\\+Use\\w+GC").matches(it) }.distinct()
        return words.filter { w ->
            val m = size.matchEntire(w)
            if (m == null) !known.matches(w) || ours.any(w::startsWith) || oldJava && (w.startsWith("--") || w.startsWith("-Xlog")) || w in collectors.drop(1)
            else when (m.groupValues[1]) { "mx" -> megabytes(w) < 512; "ms", "mn" -> megabytes(w) > most || megabytes(w) < 1; else -> megabytes(w) !in .5..64.0 }
        }
    }

    /** For a start: without what became wrong since it was written, as after a change of the version or the memory. A flag this Java does not know is skipped, not a reason to stop. */
    fun of(text: String, memory: Int, oldJava: Boolean): List<String> = split(text).let { it - wrong(it, memory, oldJava).toSet() }.let { if (it.isEmpty()) it else listOf("-XX:+IgnoreUnrecognizedVMOptions") + it }
}

/** The settings of our HUD as a code, the same as in the game and in the PC launcher (its hudShare.ts). */
object HudCode {
    private const val PREFIX = "SCHUD1:"
    private const val FILE = "slashclient-hud.json"
    /** A real one is a few KB. */
    private const val MOST = 256 shl 10

    /** The helpers servers may ban for, and whether the player read the warning about them. */
    private val own = listOf("assistWarned", "autoClicker", "autoTool", "autoRefill")

    fun encode(json: String): String {
        val deflater = Deflater(9, true)
        deflater.setInput(json.toByteArray())
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(out.toByteArray())
    }

    fun decode(code: String): JSONObject {
        val s = code.trim()
        if (!s.startsWith(PREFIX)) throw Problem(t("W schowku nie ma kodu ustawień SlashClient. Skopiuj go najpierw.", "There is no code of SlashClient settings on the clipboard. Copy one first."))
        val inflater = Inflater(true)
        try {
            inflater.setInput(Base64.getUrlDecoder().decode(s.removePrefix(PREFIX).trimEnd('=')))
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && !inflater.finished() || out.size() + n > MOST) throw DataFormatException()
                out.write(buffer, 0, n)
            }
            return JSONObject(String(out.toByteArray())).also { it.getJSONObject("modules") }
        } catch (e: IllegalArgumentException) {
            throw damaged()
        } catch (e: DataFormatException) {
            throw damaged()
        } catch (e: JSONException) {
            throw damaged()
        } finally {
            inflater.end()
        }
    }

    private fun damaged() = Problem(t("Kod ustawień SlashClient jest uszkodzony.", "The code of SlashClient settings is damaged."))
    private fun now(p: Profile) = try { JSONObject(File(p.dir, "config/$FILE").readText()) } catch (e: IOException) { null } catch (e: JSONException) { null }

    fun copy(p: Profile) = encode((now(p) ?: throw Problem(t("Ten profil nie ma jeszcze ustawień HUD. Uruchom w nim grę z modem SlashClient albo wklej kod.", "This profile has no HUD settings yet. Start the game in it with the SlashClient mod, or paste a code."))).toString())

    /** The settings from before stay as the previous version of the file, which the editor of settings files brings back. */
    fun paste(p: Profile, code: String) {
        val new = decode(code)
        val mine = now(p)
        // somebody else's code must not switch them on without the warning
        for (key in own) if (mine?.has(key) == true) new.put(key, mine.get(key)) else new.remove(key)
        ConfigFiles.put(p, FILE, new.toString(2).toByteArray())
    }
}

/** Every picture a profile ever had for its icon, kept once, so any profile can take it again (iconLibrary.ts on a PC). */
object IconLibrary {
    private fun dir(files: File) = File(files, "icons")
    private fun id(f: File) = Install.hex(java.security.MessageDigest.getInstance("SHA-1").digest(f.readBytes())).take(16) + "." + f.extension

    /** Those of the profiles go in first, so a picture is here before another one takes its place. The newest first; true for one in use. */
    @Synchronized
    fun list(files: File, profiles: List<Profile>): List<Pair<File, Boolean>> {
        val used = profiles.map { it.picture }.filter { it.exists() }.map { f -> File(dir(files), id(f)).also { if (!it.exists()) put(f, it) } }.toSet()
        return dir(files).listFiles().orEmpty().filter { it.extension in setOf("png", "webp", "gif") }.sortedByDescending { it.lastModified() }.map { it to (it in used) }
    }

    private fun put(from: File, to: File) {
        to.parentFile!!.mkdirs()
        val part = File("$to.part")
        from.copyTo(part, true)
        part.replace(to)
    }

    fun use(p: Profile, icon: File) {
        val to = File(p.dir, ".slashclient/icon.${icon.extension}")
        put(icon, to)
        listOf("png", "webp", "gif").map { File(p.dir, ".slashclient/icon.$it") }.filter { it != to }.forEach { it.delete() }
        icon.setLastModified(System.currentTimeMillis())
    }
}

/** A part of a clip as a new clip. Its frames are whole pictures, so they are only copied and nothing is lost (clipTrim.ts on a PC). */
object ClipTrim {
    /** Frames `from` to `to`, both included; the clip itself stays as it is. */
    fun save(file: File, from: Int, to: Int): File = Clip(file).use { clip ->
        val frames = clip.frames.drop(from).take(to - from + 1)
        // JPEG begins like this; what the mod did not write could be anything
        if (frames.size < 2 || clip.width == 0 || clip.frame(from).let { it.size < 2 || it[0] != 0xFF.toByte() || it[1] != 0xD8.toByte() }) throw Problem(t("Tego klipu nie da się przyciąć.", "This clip cannot be trimmed."))
        val need = frames.sumOf { it.second.toLong() } + (50L shl 20)
        if (file.parentFile!!.usableSpace < need) throw Storage.full(need, file.parentFile!!)
        val base = file.nameWithoutExtension.replace(Regex("-trim\\d*$"), "") + "-trim"
        val new = generateSequence(1) { it + 1 }.map { File(file.parentFile, base + (if (it == 1) "" else "$it") + ".avi") }.first { !it.exists() }
        val part = File("$new.part")
        try {
            part.outputStream().buffered(1 shl 16).use { out -> write(out, frames.map { it.second }, clip.width, clip.height, clip.frameUs) { clip.frame(from + it) } }
            part.replace(new)
        } finally {
            part.delete()
        }
        new
    }

    /** Laid out as the mod does it (its AviWriter.java). */
    private fun write(out: OutputStream, sizes: List<Int>, width: Int, height: Int, frameUs: Int, frame: (Int) -> ByteArray) {
        fun part(size: Int, fill: ByteBuffer.() -> Unit) = out.write(ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array())
        fun ByteBuffer.tag(s: String) = put(s.toByteArray(Charsets.US_ASCII))
        fun ByteBuffer.ints(vararg all: Int) = all.forEach(::putInt)
        val n = sizes.size
        val biggest = sizes.max()
        val fps = 1e6 / frameUs
        val strl = 4 + (8 + 56) + (8 + 40)
        val hdrl = 4 + (8 + 56) + (8 + strl)
        val movi = 4 + sizes.sumOf { 8L + it + (it and 1) }
        val riff = 4 + (8 + hdrl) + (8 + movi) + (8 + 16L * n)
        if (riff > 0xFFFFFFFFL) throw IOException("clip too large")
        part(8 + 4 + 8 + hdrl + 12) {
            tag("RIFF"); putInt(riff.toInt()); tag("AVI ")
            tag("LIST"); putInt(hdrl); tag("hdrl")
            tag("avih"); ints(56, frameUs, minOf(Int.MAX_VALUE.toLong(), biggest * Math.round(fps)).toInt(), 0, 0x10, n, 0, 1, biggest, width, height, 0, 0, 0, 0)
            tag("LIST"); putInt(strl); tag("strl")
            tag("strh"); putInt(56); tag("vids"); tag("MJPG"); ints(0, 0, 0, 1000, Math.round(fps * 1000).toInt(), 0, n, biggest, -1, 0, 0)
            putShort(width.toShort()); putShort(height.toShort())
            tag("strf"); ints(40, 40, width, height); putShort(1); putShort(24); tag("MJPG"); ints(width * height * 3, 0, 0, 0, 0)
            tag("LIST"); putInt(movi.toInt()); tag("movi")
        }
        for (i in 0 until n) {
            part(8) { tag("00dc"); putInt(sizes[i]) }
            out.write(frame(i))
            if (sizes[i] and 1 == 1) out.write(0)
        }
        part(8 + 16 * n) {
            tag("idx1"); putInt(16 * n)
            var at = 4L // from the name "movi"
            for (s in sizes) { tag("00dc"); ints(0x10, at.toInt(), s); at += 8 + s + (s and 1) }
        }
    }
}
