package pl.slashclient.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdatesTest {
    private val good = "version: 0.4\nversionCode: 4\npath: SlashClient-0.4-arm64.apk\nsize: 102867090\nsha256: ${"ab".repeat(32)}\n"

    @Test
    fun readsTheFeed() {
        val n = Updates.parse(good)!!
        assertEquals("0.4 4 SlashClient-0.4-arm64.apk 102867090", "${n.name} ${n.code} ${n.file} ${n.size}")
        assertEquals("0.4", Updates.parse(good.replace("\n", "\r\n"))!!.name)
    }

    @Test
    fun refusesWhatIsNotRight() {
        for ((a, b) in listOf("SlashClient-0.4-arm64.apk" to "../x.apk", "SlashClient-0.4-arm64.apk" to "https://x.pl/x.apk", "102867090" to "-1", "abab" to "zz", "versionCode: 4" to "versionCode: x", "version: 0.4\n" to "")) {
            assertNull(b, Updates.parse(good.replace(a, b)))
        }
        assertNull(Updates.parse("<html>"))
    }
}
