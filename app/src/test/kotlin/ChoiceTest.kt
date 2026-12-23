package pl.slashclient.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class ChoiceTest {
    @After
    fun phoneLanguage() { language = "" }

    @Test
    fun theChosenLanguageWins() {
        for (l in listOf("pl", "en")) { language = l; assertEquals(l, t("pl", "en")) }
    }

    @Test
    fun aVersionOfTheGameIsFoundInAPack() {
        fun v(number: String, vararg games: String) = JSONObject().put("version_number", number).put("game_versions", JSONArray(games.toList()))
        val all = listOf(v("12.0-beta", "1.21.11"), v("7.0", "1.21.1", "1.21"), v("6.0", "1.20.1"))
        fun found(s: String) = Mods.search(all, s).map { it.getString("version_number") }
        assertEquals(3, found("").size)
        assertEquals(listOf("7.0"), found(" 1.21.1 ")) // and not 1.21.11
        assertEquals(listOf("12.0-beta", "7.0"), found("1.21."))
        assertEquals(listOf("12.0-beta"), found("BETA"))
        assertEquals(emptyList<String>(), found("1.7"))
    }
}
