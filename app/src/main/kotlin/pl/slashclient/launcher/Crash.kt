package pl.slashclient.launcher

/** Why the game stopped, in words for the player, read from its log. Nothing leaves the phone. */
object Crash {
    private val loaders = setOf("fabricloader", "fabric-loader")
    private val quilt = Regex("requires version [^\\n]+ of (?:fabricloader|quilt_loader), but only wrong versions? ")
    // Fabric Loader's own sentences about mods that do not fit; {name} is as "mod 'Sodium' (sodium)", or only an id for a mod that is not here
    private const val MOD = "mod '([^'\\n]+)' \\([\\w-]+\\) \\S+"
    private const val OTHER = "(?:mod )?(?:'([^'\\n]+)' \\(([\\w-]+)\\)|([\\w-]+))"
    private val needs = Regex("$MOD requires ([^\\n]+?) of $OTHER, (which is missing|but only the wrong versions? (?:is|are) present: ([^\\n]+?)!)", RegexOption.IGNORE_CASE)
    private val breaks = Regex("$MOD is incompatible with [^\\n]+? of $OTHER, yet", RegexOption.IGNORE_CASE)
    private val start = Regex("Could not execute entrypoint stage '[^']*' due to errors, provided by '([\\w-]+)'")
    private val mixin = Regex("Mixin (?:apply|transformation|prepare)[^\\n]*? for mod ([\\w-]+) failed|(?:InjectionError|InvalidInjectionException|MixinApplyError|MixinTransformerError)[^\\n]* from mod ([\\w-]+)")

    /** Null when the log does not say anything we know. */
    fun explain(log: String, pinned: Boolean = false): String? {
        if (pinned && (quilt.containsMatchIn(log) || needs.findAll(log).any { m -> m.groupValues[4].ifEmpty { m.groupValues[5] } in loaders })) return t(
            "Mody potrzebują nowszej wersji loadera niż ta, którą masz wybraną. Wejdź w Profile, dotknij ołówka przy tym profilu i ustaw wersję loadera na „Najnowsza”.",
            "The mods need a newer loader than the one you chose. Go to Profiles, tap the pencil at this profile and set the loader's version to “Newest”.",
        )
        val mods = (needs.findAll(log).map(::missing) + breaks.findAll(log).map { m ->
            val other = m.groupValues[2].ifEmpty { m.groupValues[4] }
            t("Mody „${m.groupValues[1]}” i „$other” nie działają razem. Wyłącz jeden z nich.", "The mods “${m.groupValues[1]}” and “$other” do not work together. Turn one of them off.")
        }).distinct().toList()
        if (mods.isNotEmpty()) return mods.take(4).joinToString("\n\n") + if (mods.size > 4) t("\n\nI jeszcze ${mods.size - 4}, są w logu.", "\n\nAnd ${mods.size - 4} more, see the log.") else ""
        if ("OutOfMemoryError" in log) return t(
            "Grze zabrakło pamięci. Zmniejsz zasięg renderowania, wyłącz część modów albo daj grze więcej pamięci w ustawieniach profilu.",
            "The game ran out of memory. Lower the render distance, turn some mods off, or give the game more memory in the profile's settings.",
        )
        (start.find(log)?.groupValues?.get(1) ?: mixin.find(log)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() })?.let {
            return t("Mod „$it” nie działa z tą wersją gry albo na telefonie. Zaktualizuj go lub wyłącz w zakładce Mody.", "The mod “$it” does not work with this version of the game or on a phone. Update it or turn it off under Mods.")
        }
        if (Regex("(?i)duplicate mods? found|found duplicate mod").containsMatchIn(log)) return t("Ten sam mod jest dodany dwa razy. Usuń starszą kopię w zakładce Mody.", "The same mod is there twice. Delete the older copy under Mods.")
        if (Regex("zip END header not found|ZipException|Invalid or corrupt jarfile").containsMatchIn(log)) return t("Plik jednego z modów jest uszkodzony. Usuń ostatnio dodany mod i dodaj go jeszcze raz.", "The file of one of the mods is damaged. Delete the mod you added last and add it again.")
        if (Regex("No space left on device|ENOSPC").containsMatchIn(log)) return t("W telefonie zabrakło miejsca.", "The phone ran out of space.")
        if (Regex("No supported graphics backend was found|Failed to initialize GLFW|GLFW error [^\\n]*\\s+Please make sure you have up-to-date drivers").containsMatchIn(log)) return t(
            "Ta wersja Minecrafta nie umie rysować na układzie graficznym tego telefonu. Spróbuj profilu z inną wersją gry.",
            "This version of Minecraft cannot draw with this phone's graphics chip. Try a profile with another version of the game.",
        )
        if (Regex("VK_ERROR_DEVICE_LOST|ErrorDeviceLost").containsMatchIn(log)) return t("Układ graficzny telefonu przestał odpowiadać. Zmniejsz rozdzielczość gry i zasięg renderowania.", "The phone's graphics chip stopped answering. Lower the game's resolution and the render distance.")
        return null
    }

    private fun missing(m: MatchResult): String {
        val (mod, version, name, id, bare) = m.destructured
        val other = name.ifEmpty { bare }
        return when {
            id.ifEmpty { bare } == "minecraft" -> t("Mod „$mod” jest do innej wersji Minecrafta. Poszukaj jego wersji dla tej, w którą grasz, albo go wyłącz.", "The mod “$mod” is for another version of Minecraft. Look for one made for the version you play, or turn it off.")
            id.ifEmpty { bare } in loaders + "java" -> t("Mod „$mod” potrzebuje nowszego Fabrica, niż ma ta wersja aplikacji. Wyłącz go albo użyj starszej wersji moda.", "The mod “$mod” needs a newer Fabric than this version of the app has. Turn it off or use an older version of the mod.")
            m.groupValues[6] == "which is missing" -> t("Mod „$mod” potrzebuje moda „$other”, którego nie masz. Dodaj go w zakładce Mody.", "The mod “$mod” needs the mod “$other”, which you do not have. Add it under Mods.")
            else -> t("Mod „$mod” potrzebuje innej wersji moda „$other” ($version; masz ${m.groupValues[7]}). Zaktualizuj oba.", "The mod “$mod” needs another version of the mod “$other” ($version; you have ${m.groupValues[7]}). Update both.")
        }
    }
}
