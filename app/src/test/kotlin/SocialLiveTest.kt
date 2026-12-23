package pl.slashclient.launcher

import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Two phones and the PC's own code on a server on this machine; run by `node tools/znajomi.mjs`, skipped otherwise. */
class SocialLiveTest {
    private val server = System.getenv("SLASH_SERVER").orEmpty()

    private inner class Phone(name: String, device: String = "Telefon $name") {
        @Volatile var kept: String? = null
        val news = CopyOnWriteArrayList<Ping>()
        val social = Social(server, device, "0.0.0", { null }) { kept = it }.apply { onNews = { news += it }; signInTest(name) }
        val s get() = social.state.value
        fun friend(name: String) = s.friends.first { it.name == name }
        fun chat(name: String) = social.openChat(friend(name).id, false)
        fun texts() = s.chat?.messages.orEmpty().map { it.text }
        init { until("$name connects") { s.connected && s.keys?.supported == true } }
    }

    private fun until(what: String, seconds: Int = 20, yes: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!yes()) {
            if (System.currentTimeMillis() > end) throw AssertionError("not in time: $what")
            Thread.sleep(50)
        }
    }

    @Test
    fun friendsAndChatWithAPc() {
        assumeTrue(server.isNotEmpty())
        val ala = Phone("Ala")
        val ewa = Phone("Ewa")

        // friends
        ewa.social.invite("ala")
        until("the invitation") { ala.s.incoming.any { it.name == "Ewa" } && ala.news.any { it.chat.isEmpty() } }
        ala.social.accept(ala.s.incoming.first { it.name == "Ewa" })
        until("friends") { ewa.s.friends.any { it.name == "Ala" && !it.offline } }
        ala.social.setStatus("busy")
        until("the status") { ewa.friend("Ala").presence.optString("status") == "busy" }
        assertEquals("not_found", assertThrows(SocialError::class.java) { ala.social.invite("nikt_taki") }.code)

        // two phones: a message, unread, a notification, read, typing
        ewa.chat("Ala")
        ewa.social.send(ala.s.me!!.let { ewa.friend("Ala").id }, false, "Zażółć 🎮")
        until("the message") { ala.friend("Ewa").unread == 1 && ala.news.any { it.text == "Zażółć 🎮" } }
        ala.social.front = true
        ala.chat("Ewa")
        assertEquals(listOf("Zażółć 🎮"), ala.texts())
        assertTrue(ala.s.chat!!.messages.all { it.sealed && !it.unreadable })
        until("read") { ewa.s.chat!!.messages.single().read && ala.friend("Ewa").unread == 0 }
        ewa.social.typing(ewa.friend("Ala").id)
        until("typing") { ala.friend("Ewa").id in ala.s.typing }

        // a picture
        val jpeg = ByteArray(5000) { it.toByte() }
        ala.social.sendPicture(ala.friend("Ewa").id, false, jpeg, 40, 30)
        until("the picture") { ewa.s.chat!!.messages.any { it.picture != null } }
        assertArrayEquals(jpeg, ewa.social.picture(ewa.s.chat!!.messages.last().picture!!))
        val media = ewa.social.media(ewa.friend("Ala").id, false, null)
        assertEquals(listOf(true to false), media.list.map { (it.picture != null) to media.more })

        // a group
        val group = ala.social.newGroup("Ekipa", listOf(ala.friend("Ewa").id))
        until("the group") { ewa.s.groups.any { it.id == group } }
        ala.social.openChat(group, true)
        ala.social.send(group, true, "w grupie")
        until("the group's message") { ewa.s.groups.single().unread == 1 && ewa.news.any { it.group && it.text == "Ala: w grupie" } }
        ewa.social.openChat(group, true)
        assertEquals("w grupie", ewa.texts().last())
        assertTrue(ewa.s.chat!!.messages.last().sealed)

        // the PC opens the phone's message, trusts its sender and answers; the phone does the same
        ala.chat("Ola")
        ala.social.send(ala.friend("Ola").id, false, "ping 1")
        until("the PC's answer") { "pong 1" in ala.texts() }
        // what was written before this phone waits for the chat password
        assertEquals(2, ala.s.chat!!.messages.count { it.unreadable })
        assertThrows(Problem::class.java) { ala.social.keys.unlock("Zle haslo 123") }
        ala.social.keys.unlock("Haslo do proby 1")
        until("the history from the backup") { ala.texts().take(2) == listOf("przed telefonem 1", "przed telefonem 2") }
        until("the history wrapped for the phone") { ala.s.keys!!.sharing.none { it.key == JSONObject(ala.kept!!).getJSONObject("key").getString("device") } }

        // the PC says yes to one more phone, and this phone to the next one
        val second = Phone("Ala", "share")
        second.chat("Ola")
        until("the history from the PC", 30) { second.texts().take(2) == listOf("przed telefonem 1", "przed telefonem 2") && "pong 1" in second.texts() }
        val third = Phone("Ala", "trzeci")
        third.chat("Ewa")
        assertTrue(third.s.chat!!.messages.all { it.unreadable })
        until("the question") { ala.s.keys!!.pending.any { it.name == "trzeci" } }
        val device = ala.s.keys!!.pending.first { it.name == "trzeci" }
        assertEquals(third.s.keys!!.code, device.code)
        ala.social.keys.decide(device, true)
        until("the history from the phone") { third.texts().firstOrNull() == "Zażółć 🎮" && third.s.chat!!.messages.any { it.picture != null } }

        // a friend whose launcher has no key: nothing goes out open by itself
        val old = ala.friend("Stary").id
        ala.chat("Stary")
        assertThrows(NoKeys::class.java) { ala.social.send(old, false, "tajne") }
        assertThrows(NoKeys::class.java) { ala.social.sendPicture(old, false, jpeg, 1, 1) }
        assertEquals(0, ala.s.chat!!.messages.size)
        ala.social.send(old, false, "jawne", open = true)
        assertTrue(ala.s.chat!!.messages.single().let { it.text == "jawne" && !it.sealed })

        // a removed phone learns it, and reads again with a new key
        ala.social.keys.revoke(ala.s.keys!!.devices.first { it.name == "trzeci" })
        third.social.moved()
        until("the removal") { third.s.keys?.revoked == true }
        third.social.newKey()
        third.chat("Ola")
        ala.social.send(ala.friend("Ola").id, false, "ping 2")
        until("a message for the new key") { "pong 2" in third.texts() }

        // blocked, and signed out
        ewa.social.block(ewa.friend("Ala"))
        until("no longer friends") { ala.s.friends.none { it.name == "Ewa" } }
        assertEquals(listOf("Ala"), ewa.s.blocked!!.map { it.name })
        ala.social.signOut()
        assertTrue(!ala.s.signedIn && !JSONObject(ala.kept!!).has("token") && JSONObject(ala.kept!!).has("key"))
    }
}
