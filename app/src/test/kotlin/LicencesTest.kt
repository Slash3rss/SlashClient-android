package pl.slashclient.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class LicencesTest {
    @Test
    fun theFileIsReadAsAList() {
        val all = licences("JNA (Apache-2.0) · https://jna.test\nFont (OFL-1.1, CC BY 4.0) · https://font.test\n\n=== SDL (zlib) ===\n\nText one\n\n\n=== Mesa (MIT) · https://mesa.test ===\n\n--- end ---\n")
        assertEquals(listOf("SDL|zlib||Text one", "Mesa|MIT|https://mesa.test|--- end ---", "JNA|Apache-2.0|https://jna.test|", "Font|OFL-1.1, CC BY 4.0|https://font.test|"), all.map { "${it.name}|${it.kind}|${it.site}|${it.text}" })
    }

    @Test
    fun paragraphsAreWholeAgain() {
        val long = "This line is long enough to have been broken by"
        assertEquals(
            listOf("Terms" to true, "$long the width. End" to false, "Short" to false, "lines stay" to false, "1. $long" to false, "2. Next" to false),
            paragraphs("Terms\n=====\n  $long\n  the   width.  End\n\nShort\nlines stay\n\n1. $long\n2. Next\n"),
        )
    }
}
