package pl.slashclient.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAccountTest {
    @Test
    fun aNickIsTheSamePlayerAsOnAPc() {
        val a = Account.offline("Slash3rss")
        assertEquals("7d8fe2fe-374c-357e-a39a-c3f6638a458b", a.uuid) // what src/main/auth.ts of the PC launcher makes
        val kept = Saved.read(Saved(emptyList(), null).with(a).choose(a.uuid).json()).chosen!!
        assertTrue(kept.offline)
        assertEquals(a, kept)
        for (bad in listOf("", "ab", "żółw", "a b c", "x".repeat(17), "a\nbc")) assertThrows(Problem::class.java) { Account.offline(bad) }
    }
}
