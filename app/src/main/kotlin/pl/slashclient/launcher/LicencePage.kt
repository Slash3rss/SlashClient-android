package pl.slashclient.launcher

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Someone else's software inside the app; `text` is empty when only its site was given. */
internal class Licence(val name: String, val kind: String, val site: String, val text: String)

private val TITLE = Regex("""(.+?) \((.+)\)(?: · (https://\S+))?""")

/** licenses.txt, which tools/assets.mjs writes: single lines, then parts under "=== name (licence) · site ===". */
internal fun licences(file: String): List<Licence> {
    val parts = Regex("(?m)^=== (.+) ===$").findAll(file).toList()
    fun read(title: String, text: String) = TITLE.matchEntire(title)?.destructured?.let { (name, kind, site) -> Licence(name, kind, site, text.trim()) }
    return parts.mapIndexedNotNull { i, m -> read(m.groupValues[1], file.substring(m.range.last + 1, parts.getOrNull(i + 1)?.range?.first ?: file.length)) } +
        file.substring(0, parts.firstOrNull()?.range?.first ?: file.length).lines().mapNotNull { read(it.trim(), "") }
}

/** A licence is broken into lines for a wide screen: here its paragraphs are whole again, with true for a heading. No word is left out. */
internal fun paragraphs(text: String): List<Pair<String, Boolean>> = text.lines().map { it.trimEnd() }.let { lines ->
    val out = mutableListOf<Pair<String, Boolean>>()
    var last = ""
    for ((i, line) in lines.withIndex()) {
        val words = line.trim().replace(Regex("\\s+"), " ")
        if (words.isEmpty() || Regex("[=-]{4,}").matches(words)) { last = ""; continue }
        val heading = Regex("[=-]{4,}").matches(lines.getOrElse(i + 1) { "" }.trim())
        // a short line ended on purpose, a long one only ran out of room
        if (last.length >= 45 && !heading && !Regex("""(\(?(\d{1,2}|[a-z])[.)]|[*•-]) .*""").matches(words)) out[out.lastIndex] = "${out.last().first} $words" to false else out += words to heading
        last = line
    }
    out
}

private fun use(name: String) = when (name) {
    "SDL" -> t("Okno gry, dotyk i pady", "The game's window, touch and gamepads")
    "LWJGL" -> t("Łączy Minecrafta z telefonem", "Connects Minecraft with the phone")
    "OpenAL Soft" -> t("Dźwięk w grze", "Sound in the game")
    "FreeType" -> t("Rysuje litery w grze", "Draws letters in the game")
    "libffi", "JNA" -> t("Pozwala grze wołać funkcje telefonu", "Lets the game call the phone's functions")
    "SPIRV-Cross", "shaderc" -> t("Przygotowuje shadery dla grafiki", "Prepares shaders for the graphics chip")
    "Mesa" -> t("Grafika starszych wersji gry", "Graphics of older game versions")
    "libadrenotools" -> t("Lepszy sterownik grafiki Adreno", "A better driver for Adreno graphics")
    "OpenJDK 25" -> t("Java, w której działa Minecraft", "The Java that Minecraft runs in")
    "Fabric Loader, Fabric API" -> t("Uruchamia mody", "Runs mods")
    "Outfit" -> t("Krój pisma w launcherze", "The launcher's font")
    "Font Awesome Free" -> t("Ikony w launcherze", "The launcher's icons")
    else -> ""
}

@Composable
internal fun MainActivity.LicencesPage() = Page(t("Licencje", "Licences")) {
    val all = remember { licences(assets.open("licenses.txt").bufferedReader().use { it.readText() }) }
    var opened by remember { mutableStateOf("") }
    Text(t("SlashClient korzysta z tych darmowych programów innych autorów. Dotknij nazwy, żeby przeczytać licencję.", "SlashClient uses these free programs by other authors. Touch a name to read its licence."), color = Muted, fontSize = 13.sp)
    for (l in all) Card {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(role = Role.Button) { if (l.text.isEmpty()) open(l.site) else opened = if (opened == l.name) "" else l.name }, Arrangement.spacedBy(2.dp)) {
                Text(l.name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                use(l.name).let { if (it.isNotEmpty()) Text(it, fontSize = 13.sp) }
                Text(l.kind, color = Muted, fontSize = 13.sp)
            }
            if (l.site.isNotEmpty()) Tool(Icon.LINK, t("Strona: ${l.name}", "Website: ${l.name}")) { open(l.site) }
            if (l.text.isNotEmpty()) Tool(if (opened == l.name) Icon.UP else Icon.DOWN, t("Licencja: ${l.name}", "Licence: ${l.name}")) { opened = if (opened == l.name) "" else l.name }
        }
        if (opened == l.name) for ((words, heading) in remember(l) { paragraphs(l.text) })
            Text(words, color = if (heading) Ink else Muted, fontSize = if (heading) 15.sp else 13.sp, fontWeight = if (heading) FontWeight.Bold else null)
    }
}
