package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import org.json.JSONException
import org.json.JSONObject

/** One `key_…` line of options.txt; Forge adds a modifier to it ("SHIFT"), and "" is none. */
class Bind(val action: String, val key: String, val modifier: String)

/** Actions on the same key: those of the game and of our mod stay, or else the first one; the others can move. */
class Clash(val key: String, val modifier: String, val actions: List<String>)

/** Two actions of the game or of mods on one key, found and fixed as in keybinds.ts of the PC launcher. */
object Keybinds {
    private val line = Regex("(?m)^key_([^:\\r\\n]+):([^:\\s]+)(:\\w*)?[ \\t]*$")

    /** Before 1.13 the game wrote its keys as numbers. */
    fun readable(version: String) = Install.versionOrder.compare(version, "1.13") >= 0

    private val names = mapOf(
        "attack" to ("Atak / niszczenie" to "Attack/Destroy"), "use" to ("Użycie przedmiotu / stawianie bloku" to "Use Item/Place Block"), "forward" to ("Do przodu" to "Walk Forwards"), "left" to ("W lewo" to "Strafe Left"),
        "back" to ("Do tyłu" to "Walk Backwards"), "right" to ("W prawo" to "Strafe Right"), "jump" to ("Skok" to "Jump"), "sneak" to ("Skradanie" to "Sneak"), "sprint" to ("Sprint" to "Sprint"),
        "drop" to ("Upuszczenie przedmiotu" to "Drop Selected Item"), "inventory" to ("Ekwipunek" to "Open/Close Inventory"), "chat" to ("Czat" to "Open Chat"), "playerlist" to ("Lista graczy" to "List Players"),
        "pickItem" to ("Wybór bloku" to "Pick Block"), "command" to ("Polecenie" to "Open Command"), "socialInteractions" to ("Interakcje społeczne" to "Social Interactions Screen"), "screenshot" to ("Zrzut ekranu" to "Take Screenshot"),
        "togglePerspective" to ("Zmiana perspektywy" to "Toggle Perspective"), "smoothCamera" to ("Kamera filmowa" to "Toggle Cinematic Camera"), "fullscreen" to ("Pełny ekran" to "Toggle Fullscreen"),
        "spectatorOutlines" to ("Podświetlanie graczy (obserwator)" to "Highlight Players (Spectators)"), "spectatorHotbar" to ("Pasek obserwatora" to "Spectator Hotbar"), "swapOffhand" to ("Zamiana przedmiotu z drugą ręką" to "Swap Item With Offhand"),
        "saveToolbarActivator" to ("Zapis paska narzędzi" to "Save Hotbar Activator"), "loadToolbarActivator" to ("Wczytanie paska narzędzi" to "Load Hotbar Activator"), "advancements" to ("Postępy" to "Advancements"),
        "quickActions" to ("Szybkie akcje" to "Quick Actions"), "toggleGui" to ("Ukrycie interfejsu" to "Toggle GUI"), "toggleSpectatorShaderEffects" to ("Efekty obserwatora" to "Spectator Shader Effects"),
        "friends" to ("Znajomi" to "Friends"), "debug.overlay" to ("Ekran debugowania (F3)" to "Debug Screen (F3)"), "debug.modifier" to ("Klawisz kombinacji debugowania" to "Debug Modifier"),
    ).mapKeys { "key." + it.key } + (1..9).associate { "key.hotbar.$it" to ("Pasek szybkiego dostępu $it" to "Hotbar Slot $it") }

    private fun games(action: String) = action in names || action.startsWith("key.debug.")

    /** The buttons on the screen press the usual keys of the game and of our mod, so those never move. */
    private fun stays(action: String) = games(action) || action.startsWith("key.slashclient-hud.")

    /** Only matter while watching, and Mojang itself put them on the keys of others. */
    private val watching = setOf("key.spectatorHotbar", "key.spectatorOutlines", "key.toggleSpectatorShaderEffects")

    /** Pressed together with F3, so they are in nobody's way; F3 itself is. */
    private fun withF3(action: String) = action.startsWith("key.debug.") && action != "key.debug.overlay"

    fun read(text: String) = line.findAll(text).map { m -> Bind(m.groupValues[1], m.groupValues[2], m.groupValues[3].drop(1).let { if (it == "NONE") "" else it }) }.toList()

    fun clashes(all: List<Bind>): List<Clash> = all.filter { it.key != "key.keyboard.unknown" && !withF3(it.action) }.groupBy { it.key to it.modifier }.mapNotNull { (where, list) ->
        val actions = list.map { it.action }.let { l -> if (l.all(::games)) l - watching else l }
        // the game and our mod share a few keys on purpose, like C
        if (actions.size < 2 || actions.all(::stays)) null else Clash(where.first, where.second, actions.sortedBy { if (games(it)) 0 else if (stays(it)) 1 else 2 })
    }

    /** Keys to move to, the handiest first. */
    private val candidates = ("kjhuiyzvbnmrgoxcplf".map { "$it" } + listOf(6, 7, 8, 9, 10, 12).map { "f$it" } + (0..9).map { "keypad.$it" } +
        listOf("left.bracket", "right.bracket", "semicolon", "apostrophe", "comma", "period", "minus", "equal", "grave.accent", "insert", "home", "page.up", "page.down", "end")).map { "key.keyboard.$it" }

    /** A free key of its own for every action that can move. */
    fun fixes(all: List<Bind>, clashes: List<Clash> = clashes(all)): Map<String, String> {
        val used = all.filter { !withF3(it.action) }.map { it.key }.toSet()
        return clashes.flatMap { it.actions.drop(1).filterNot(::stays) }.zip(candidates.filter { it !in used }).toMap()
    }

    /** options.txt with these actions on new keys; every other line stays to the letter. */
    fun move(text: String, to: Map<String, String>) = line.replace(text) { m ->
        to[m.groupValues[1]]?.let { "key_${m.groupValues[1]}:$it" + if (m.groupValues[3].isEmpty()) "" else ":NONE" } ?: m.value
    }

    fun move(p: Profile, to: Map<String, String>) {
        val file = File(p.dir, "options.txt")
        val part = File("$file.part")
        part.writeText(move(file.readText(), to))
        part.replace(file)
    }

    // ---- names for the player

    private val keys = mapOf(
        "left.shift" to ("Lewy Shift" to "Left Shift"), "right.shift" to ("Prawy Shift" to "Right Shift"), "left.control" to ("Lewy Ctrl" to "Left Ctrl"), "right.control" to ("Prawy Ctrl" to "Right Ctrl"),
        "left.alt" to ("Lewy Alt" to "Left Alt"), "right.alt" to ("Prawy Alt" to "Right Alt"), "space" to ("Spacja" to "Space"), "up" to ("Strzałka w górę" to "Up Arrow"), "down" to ("Strzałka w dół" to "Down Arrow"),
        "left" to ("Strzałka w lewo" to "Left Arrow"), "right" to ("Strzałka w prawo" to "Right Arrow"),
    ) + mapOf(
        "slash" to "/", "backslash" to "\\", "comma" to ",", "period" to ".", "semicolon" to ";", "apostrophe" to "'", "minus" to "-", "equal" to "=", "left.bracket" to "[", "right.bracket" to "]", "grave.accent" to "`",
        "tab" to "Tab", "enter" to "Enter", "escape" to "Esc", "backspace" to "Backspace", "caps.lock" to "Caps Lock", "insert" to "Insert", "delete" to "Delete", "home" to "Home", "end" to "End", "page.up" to "Page Up", "page.down" to "Page Down",
    ).mapValues { it.value to it.value }

    /** "Lewy Shift" for key.keyboard.left.shift. */
    fun keyName(key: String, modifier: String = ""): String {
        val k = key.removePrefix("key.keyboard.")
        val name = when {
            key.startsWith("key.mouse.") -> when (val n = key.removePrefix("key.mouse.")) {
                "left" -> t("Lewy przycisk myszy", "Left mouse button")
                "right" -> t("Prawy przycisk myszy", "Right mouse button")
                "middle" -> t("Środkowy przycisk myszy", "Middle mouse button")
                else -> t("Przycisk myszy $n", "Mouse button $n")
            }
            k in keys -> keys.getValue(k).let { (pl, en) -> t(pl, en) }
            k.startsWith("keypad.") -> "Num " + k.removePrefix("keypad.").uppercase()
            else -> if (k.length <= 3) k.uppercase() else k.replace('.', ' ')
        }
        return (if (modifier.isEmpty()) "" else (mapOf("SHIFT" to "Shift", "CONTROL" to "Ctrl", "ALT" to "Alt")[modifier] ?: modifier) + " + ") + name
    }

    /** The name the game has for it, the one from a mod's file, or its id made readable. */
    fun actionName(action: String, mods: Map<String, String>) = names[action]?.let { (pl, en) -> t(pl, en) } ?: mods[action]
        ?: action.removePrefix("key.").split('.').let { if (it.size < 2) it[0] else it[0] + ": " + it.drop(1).joinToString(" ").replace(Regex("[_-]"), " ") }

    /** What the profile's mods call these actions. Reads the mods only for actions that are not the game's. */
    fun modNames(p: Profile, actions: List<String>): Map<String, String> {
        val wanted = actions.filterNot(::games).toMutableSet()
        val found = mutableMapOf<String, String>()
        for (jar in File(p.dir, "mods").listFiles { f -> f.name.endsWith(".jar") }.orEmpty()) {
            if (wanted.isEmpty()) break
            try {
                ZipFile(jar).use { zip ->
                    for (lang in listOf(t("pl_pl", "en_us"), "en_us").distinct()) for (e in zip.entries().asSequence().filter { it.name.startsWith("assets/") && it.name.endsWith("/lang/$lang.json") }) try {
                        val names = JSONObject(zip.getInputStream(e).use { String(it.readBytes()) }.removePrefix("\uFEFF"))
                        for (a in wanted.filter(names::has)) { found[a] = names.getString(a); wanted -= a }
                    } catch (e: JSONException) {
                        // a broken file of names: the id says enough
                    }
                }
            } catch (e: IOException) {
                continue
            }
        }
        return found
    }
}
