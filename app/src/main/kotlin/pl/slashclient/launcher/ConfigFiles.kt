package pl.slashclient.launcher

import java.io.File
import java.io.IOException

/** The files in a profile's config folder, for the editor (configFiles.ts of the PC launcher). A path that leads out of the folder is refused. */
object ConfigFiles {
    /** Bigger ones are a log or a cache, not settings. */
    const val MAX = 2 shl 20
    private const val MOST = 5000
    private const val DEEPEST = 12

    class Entry(val path: String, val size: Long)

    /** `text` has "\n" line ends and no mark at its start; `crlf` and `bom` put them back on save. */
    class Text(val path: String, val text: String, val crlf: Boolean, val bom: Boolean, val at: Long)

    /** The game or a mod wrote the file after it was opened. */
    class Changed : IOException("changed on disk")

    fun resolve(p: Profile, path: String): File {
        val root = File(p.dir, "config")
        val file = File(root, path)
        // the real place, so a link in the folder does not lead out of it either
        if (path.isEmpty() || '\u0000' in path || path.split('/', '\\').any { it == ".." } || !file.canonicalPath.startsWith(root.canonicalPath + File.separator)) throw Problem(t("Nieprawidłowa ścieżka pliku.", "This path is not allowed."))
        return file
    }

    fun list(p: Profile): List<Entry> {
        val root = File(p.dir, "config")
        return root.walkTopDown().maxDepth(DEEPEST).onEnter { it == root || !java.nio.file.Files.isSymbolicLink(it.toPath()) }.filter { it.isFile && it.extension != "part" }.take(MOST)
            .map { Entry(it.relativeTo(root).invariantSeparatorsPath, it.length()) }.sortedBy { it.path.lowercase() }.toList()
    }

    private fun tooBig(size: Long) = Problem(t("Plik jest za duży do edycji (${size shr 10} KB, najwyżej ${MAX shr 10} KB).", "The file is too big to edit (${size shr 10} KB, ${MAX shr 10} KB at most)."))

    fun read(p: Profile, path: String): Text {
        val file = resolve(p, path)
        if (!file.isFile) throw Problem(t("Nie ma już tego pliku.", "This file is gone."))
        if (file.length() > MAX) throw tooBig(file.length())
        val at = file.lastModified()
        val data = file.readBytes()
        val text = String(data)
        // a file in another encoding would lose letters when saved
        if (data.take(8192).contains(0.toByte()) || !text.toByteArray().contentEquals(data)) throw Problem(t("To nie jest plik tekstowy, więc nie da się go tu edytować.", "This is not a text file, so it cannot be edited here."))
        return Text(path, text.removePrefix("\uFEFF").replace("\r\n", "\n"), "\r\n" in text, text.startsWith("\uFEFF"), at)
    }

    /** The one version before the last save. */
    fun previous(p: Profile, path: String): File {
        resolve(p, path)
        return File(p.dir, ".slashclient/config-previous/$path")
    }

    private fun put(to: File, bytes: ByteArray) {
        to.parentFile!!.mkdirs()
        val part = File(to.path + ".part")
        part.writeBytes(bytes)
        part.replace(to)
    }

    /** Saves the edited text; what was in the file goes to previous(). */
    fun write(p: Profile, was: Text, text: String, force: Boolean = false): Text {
        val file = resolve(p, was.path)
        if (!force && file.exists() && file.lastModified() != was.at) throw Changed()
        val bytes = ((if (was.bom) "\uFEFF" else "") + if (was.crlf) text.replace("\n", "\r\n") else text).toByteArray()
        if (bytes.size > MAX) throw tooBig(bytes.size.toLong())
        put(p, was.path, bytes)
        return Text(was.path, text, was.crlf, was.bom, file.lastModified())
    }

    fun put(p: Profile, path: String, bytes: ByteArray) {
        val file = resolve(p, path)
        if (file.exists()) put(previous(p, path), file.readBytes())
        put(file, bytes)
    }

    /** The version before the last save is back, and the present one is now the previous: done twice, it changes nothing. */
    fun back(p: Profile, path: String) = put(p, path, previous(p, path).readBytes())

    /** The file steps aside, and its mod writes a new one with its defaults at the next start. Returns the name it has now. */
    fun defaults(p: Profile, path: String): String {
        val file = resolve(p, path)
        val aside = generateSequence(1) { it + 1 }.map { File("$file${if (it == 1) "" else ".$it"}.bak") }.first { !it.exists() }
        if (!file.renameTo(aside)) throw IOException("not moved: $path")
        return aside.name
    }

    // ---- syntax, the same checks as configFormats.ts on a PC

    /** Whether problem() knows how to check it. */
    fun checked(path: String) = path.substringAfterLast('.').lowercase() in setOf("json", "mcmeta", "json5", "jsonc", "toml")

    /** Where a file of this name does not parse, in words for the player; null when it does, or when nobody can tell. */
    fun problem(path: String, text: String): String? = try {
        when (path.substringAfterLast('.').lowercase()) {
            "json", "mcmeta" -> Json(text, false).check()
            "json5", "jsonc" -> Json(text, true).check()
            "toml" -> Toml(text).check()
        }
        null
    } catch (e: Wrong) {
        val before = text.substring(0, e.at.coerceAtMost(text.length))
        t("Błąd w linii ${before.count { it == '\n' } + 1}, kolumna ${before.length - before.lastIndexOf('\n')}: ", "Error in line ${before.count { it == '\n' } + 1}, column ${before.length - before.lastIndexOf('\n')}: ") + e.message
    }

    private class Wrong(message: String, val at: Int) : Exception(message)

    private abstract class Reader(val text: String) {
        var i = 0
        private var deep = 0
        val now get() = text.getOrNull(i)

        fun fail(message: String, at: Int = i): Nothing = throw Wrong(message, at)
        fun odd(): Nothing = fail(t("Nieoczekiwany znak „$now”", "Unexpected character “$now”"))
        fun unclosed(at: Int): Nothing = fail(t("Niezamknięty tekst", "Text without its closing quote"), at)
        fun escape(): Nothing = fail(t("Nieprawidłowy znak po \\", "Wrong character after \\"))
        fun wanted(what: String): Nothing = fail(t("Oczekiwano: $what", "Expected: $what"))
        fun ends(close: Char): Nothing = fail(t("Plik kończy się przed „$close”", "The file ends before “$close”"))

        fun take(r: Regex): String? = r.matchAt(text, i)?.value?.also { i += it.length }

        /** Nobody nests settings this deep, and without a limit a broken file could end the launcher. */
        fun inside(what: () -> Unit) {
            if (++deep > 300) fail(t("Za dużo zagnieżdżeń", "Nested too deeply"))
            what()
            deep--
        }
    }

    /** Comments are fine in plain .json too: many mods write them. */
    private class Json(text: String, val five: Boolean) : Reader(text) {
        fun check() {
            space()
            if (i >= text.length) return // an empty file: the mod writes its defaults
            value()
            space()
            if (i < text.length) odd()
        }

        private fun space() {
            while (true) {
                val c = now ?: return
                if (c in " \t\n\r" || five && c in "\u000B\u000C\u00A0\uFEFF") i++
                else if (text.startsWith("//", i)) while (i < text.length && now != '\n') i++
                else if (text.startsWith("/*", i)) i = text.indexOf("*/", i + 2).also { if (it < 0) fail(t("Niezamknięty komentarz", "A comment without its end")) } + 2
                else return
            }
        }

        private fun string() {
            val quote = now
            val start = i++
            while (now != quote) {
                val c = now
                if (c == null || c == '\n' || !five && c == '\r') unclosed(start)
                if (c == '\\') {
                    i++
                    if (now == null || !five && now!! !in "\"\\/bfnrtu") escape()
                    if (now == 'u' && !hex.matches(text.substring(i + 1, minOf(i + 5, text.length)))) escape()
                }
                i++
            }
            i++
        }

        private fun key() {
            if (now == '"' || five && now == '\'') string() else if (!five || take(name) == null) wanted(if (five) t("nazwa klucza", "a key") else t("nazwa klucza w cudzysłowie", "a key in quotes"))
        }

        private fun list(close: Char, item: () -> Unit) {
            i++
            space()
            if (now == close) { i++; return }
            while (true) {
                item()
                space()
                if (now == ',') {
                    i++
                    space()
                    if (now != close) continue
                    if (!five) fail(t("Zbędny przecinek przed „$close”", "A comma too many before “$close”"))
                }
                if (now == close) { i++; return }
                if (now == null) ends(close)
                wanted("„,”, „$close”")
            }
        }

        private fun value(): Unit = inside {
            space()
            val c = now ?: fail(t("Nieoczekiwany koniec pliku", "The file ends too early"))
            if (c == '{') list('}') {
                key()
                space()
                if (now != ':') wanted("„:”")
                i++
                value()
            }
            else if (c == '[') list(']', ::value)
            else if (c == '"' || five && c == '\'') string()
            else if (take(word) == null) {
                if (take(if (five) number5 else number) == null || now?.let { it.isLetterOrDigit() || it in "_." } == true) odd()
            }
        }

        private companion object {
            val hex = Regex("[\\da-fA-F]{4}")
            val name = Regex("[A-Za-z_$][\\w$]*")
            val word = Regex("(true|false|null)(?![\\w$])")
            val number = Regex("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)?")
            val number5 = Regex("[+-]?(Infinity|NaN|0[xX][\\da-fA-F]+|(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?)")
        }
    }

    /** Tables, `key = value` lines, texts, lists and inline tables, and what is defined twice. */
    private class Toml(text: String) : Reader(text) {
        fun check() {
            val tables = mutableSetOf<String>()
            val keys = mutableSetOf<String>()
            var table = ""
            while (i < text.length) {
                space()
                if (now == null) break
                if (now!! in "#\n\r") { endOfLine(); continue }
                val at = i
                if (now == '[') {
                    val (open, close) = if (text.startsWith("[[", i)) "[[" to "]]" else "[" to "]"
                    i += open.length
                    space()
                    val name = dotted()
                    space()
                    if (!text.startsWith(close, i)) wanted("„$close”")
                    i += close.length
                    if (close.length == 1 && (name in keys || !tables.add(name))) fail(t("Tabela „$name” jest już zdefiniowana", "The table “$name” is already defined"), at)
                    // the entries of a list of tables each start afresh
                    if (close.length == 2) { keys.removeAll { it.startsWith("$name.") }; tables.removeAll { it.startsWith("$name.") } }
                    table = name
                } else {
                    val name = (if (table.isEmpty()) "" else "$table.") + dotted()
                    if (name in tables || !keys.add(name)) twice(name, at)
                    pair()
                }
                endOfLine()
            }
        }

        private fun twice(name: String, at: Int): Nothing = fail(t("Klucz „$name” jest już zdefiniowany", "The key “$name” is already defined"), at)
        private fun space() { while (now == ' ' || now == '\t') i++ }
        private fun comment() { if (now == '#') while (i < text.length && now != '\n') i++ }

        private fun anySpace() {
            while (true) {
                space()
                comment()
                if (now == '\n' || now == '\r') i++ else return
            }
        }

        private fun endOfLine() {
            space()
            comment()
            if (now == '\r') i++
            if (now != null && now != '\n') wanted(t("koniec linii", "the end of the line"))
            i++
        }

        private fun string(): String {
            val start = i
            val quote = now!!
            val three = "$quote$quote$quote"
            if (text.startsWith(three, i)) {
                val end = text.indexOf(three, i + 3)
                if (end < 0) unclosed(start)
                i = end + 3
                while (now == quote) i++ // up to two quotes may end the text
                return text.substring(start + 3, end)
            }
            i++
            while (now != quote) {
                if (now == null || now == '\n') unclosed(start)
                if (quote == '"' && now == '\\') {
                    i++
                    if (now == null || now!! !in "btnfre\"\\uUx") escape()
                }
                i++
            }
            i++
            return text.substring(start + 1, i - 1)
        }

        private fun dotted(): String {
            val parts = mutableListOf<String>()
            while (true) {
                parts += (if (now == '"' || now == '\'') string() else take(bare)) ?: wanted(t("nazwa klucza", "a key"))
                space()
                if (now != '.') return parts.joinToString(".")
                i++
                space()
            }
        }

        private fun pair() {
            space()
            if (now != '=') wanted("„=”")
            i++
            space()
            value()
        }

        private fun value(): Unit = inside {
            when (now) {
                '"', '\'' -> string()
                '[' -> {
                    i++
                    anySpace()
                    while (now != ']') {
                        if (now == null) ends(']')
                        value()
                        anySpace()
                        if (now == ',') { i++; anySpace() } else if (now != ']') wanted("„,”, „]”")
                    }
                    i++
                }
                '{' -> {
                    i++
                    space()
                    val seen = mutableSetOf<String>()
                    while (now != '}') {
                        val at = i
                        dotted().let { if (!seen.add(it)) twice(it, at) }
                        pair()
                        space()
                        if (now == ',') { i++; space(); if (now == '}') wanted(t("nazwa klucza", "a key")) } else if (now != '}') wanted("„,”, „}”")
                    }
                    i++
                }
                else -> {
                    val at = i
                    val found = take(any) ?: wanted(t("wartość", "a value"))
                    if (!plain.matches(found)) fail(t("Nieprawidłowa wartość „$found” (tekst musi być w cudzysłowie)", "Wrong value “$found” (text has to be in quotes)"), at)
                }
            }
        }

        private companion object {
            val bare = Regex("[A-Za-z0-9_-]+")
            val any = Regex("[^\\s,\\]}#]+( \\d{2}:\\d{2}[^\\s,\\]}#]*)?")
            val plain = Regex(
                "true|false|[+-]?(inf|nan)|[+-]?(0x[\\da-fA-F](_?[\\da-fA-F])*|0o[0-7](_?[0-7])*|0b[01](_?[01])*|(0|[1-9](_?\\d)*)(\\.\\d(_?\\d)*)?([eE][+-]?\\d(_?\\d)*)?)" +
                    "|\\d{4}-\\d{2}-\\d{2}([Tt ]\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?([Zz]|[+-]\\d{2}:\\d{2})?)?|\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?",
            )
        }
    }
}
