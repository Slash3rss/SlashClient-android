package pl.slashclient.launcher

import android.os.Build
import org.json.JSONObject

class Bug(j: JSONObject) {
    val id = j.getInt("id")
    val title: String = j.optString("title")
    val body: String = j.text("body")
    val author: String = j.optString("author")
    val by: String = j.text("authorHandle")
    val status: String = j.optString("status")
    val at = j.optLong("createdAt")
    val answers = j.optInt("comments")
}

/** An answer under a report; `staff`: from the people behind SlashClient. */
class BugAnswer(j: JSONObject) {
    val by: String = j.text("authorHandle")
    val staff = j.optBoolean("staff")
    val at = j.optLong("createdAt")
    val body: String = j.optString("body")
}

/** The website's list of bug reports, which anyone can read. */
object Bugs {
    /** The latest reports of everyone, or only this player's. */
    // shortcut: one's own are picked from the 300 most lately changed, for the server cannot ask by author; give /v1/bugs an author when there are more
    fun list(s: Social, mine: Boolean): List<Bug> {
        val all = mutableListOf<Bug>()
        for (page in 0 until if (mine) 10 else 1) {
            val res = s.call("GET", "/v1/bugs?page=$page", auth = false)
            all += res.optJSONArray("bugs").rows().map(::Bug)
            if (all.size >= res.optInt("total")) break
        }
        return if (mine) all.filter { it.author == s.me() } else all
    }

    fun one(s: Social, id: Int): Pair<Bug, List<BugAnswer>> = s.call("GET", "/v1/bugs/$id", auth = false).let { Bug(it.getJSONObject("bug")) to it.optJSONArray("comments").rows().map(::BugAnswer) }

    /** `log` only when the player agreed, and cleaned by Game.clean; its number, for the report's address. */
    fun send(s: Social, title: String, body: String, log: String?): Int {
        // checked here too, so that no log goes out with a report the server would turn down
        if (title.trim().length < 4) throw SocialError("title_too_short", 0)
        if (body.trim().length < 10) throw SocialError("body_too_short", 0)
        val id = if (log.isNullOrBlank()) "" else sendLog(s, log)
        return s.call("POST", "/v1/bugs", JSONObject().put("title", title.trim()).put("body", body.trim()).put("logId", id).put("version", "Android ${BuildConfig.VERSION_NAME}").put("os", "Android ${Build.VERSION.RELEASE} · ${Build.MODEL}")).getJSONObject("bug").getInt("id")
    }

    /** The end of the log, where the trouble is. */
    fun sendLog(s: Social, log: String): String = s.json(s.http("POST", "/v1/logs", Game.clean(log).takeLast(900_000).toByteArray(), "text/plain; charset=utf-8", s.state.value.signedIn)).getString("id")

    fun answer(s: Social, id: Int, text: String) { s.call("POST", "/v1/bugs/$id/comments", JSONObject().put("body", text.trim())) }
}

/** What the server list knows of this player's votes (serverPages.ts on a PC). */
class Votes(val enabled: Boolean, val at: Long) {
    /** The list takes one vote in 24 hours. */
    fun next(now: Long = System.currentTimeMillis()) = (at + 86_400_000 - now).coerceAtLeast(0)

    companion object {
        /** Null: voting only on the website (no account here, an older server, or switched off). */
        fun of(s: Social, server: String, nick: String?): Votes? = try {
            val res = s.call("POST", "/v1/servers/voted", JSONObject().put("ids", org.json.JSONArray(listOf(server))).put("nick", nick), s.state.value.signedIn)
            if (res.optBoolean("enabled") && s.state.value.signedIn) Votes(true, res.optJSONObject("voted")?.optLong(server) ?: 0) else null
        } catch (e: SocialError) {
            null
        }

        /** Votes as the chosen Minecraft account; one not linked yet is linked on the way. The nick it counted for and the votes now. */
        fun vote(s: Social, server: String, account: () -> Account?): Pair<String, Int?> {
            val a = account()
            fun go() = s.call("POST", "/v1/servers/${WebText.enc(server)}/vote", JSONObject().put("nick", a?.name)).let { it.optString("nick") to if (it.isNull("votes")) null else it.optInt("votes") }
            return try {
                go()
            } catch (e: SocialError) {
                if (a == null || a.offline || e.code != "mc_not_linked" && e.code != "mc_account_not_linked") throw e
                s.signInMinecraft(a)
                go()
            }
        }

        fun trouble(e: SocialError) = when (e.code) {
            "mc_not_linked", "mc_account_not_linked" -> t("Twoje konto Minecraft nie jest połączone z kontem SlashClient. Wybierz konto Microsoft albo zagłosuj na stronie listy.", "Your Minecraft account is not linked with your SlashClient account. Pick a Microsoft account or vote on the list's website.")
            "already_voted" -> t("Dziś już głosowałeś na ten serwer. Kolejny głos jutro.", "You have voted for this server today. The next vote is tomorrow.")
            "already_voted_ip" -> t("Z Twojego adresu IP ktoś już dziś głosował na ten serwer. Lista pozwala na jeden głos dziennie z jednego adresu.", "Someone has voted for this server from your IP address today. The list allows one vote a day from one address.")
            "votes_unavailable", "list_failed" -> t("Głosowanie z launchera jest chwilowo wyłączone. Zagłosuj na stronie listy.", "Voting from the launcher is off for now. Vote on the list's website.")
            "server_not_found" -> t("Tego serwera nie ma już na liście.", "This server is not on the list any more.")
            else -> t("Nie udało się zagłosować: ", "The vote did not work: ") + e.message
        }
    }
}
