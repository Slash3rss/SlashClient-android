package pl.slashclient.launcher

import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONException
import org.json.JSONObject

/** A login another account has: what that account is, and whether it goes away with its only login. */
class LoginMove(j: JSONObject) {
    val ticket: String = j.getString("ticket")
    val handle: String = j.text("handle")
    val friends = j.optInt("friends")
    val minecraft = j.optJSONArray("minecraft").words()
    val removes = j.optBoolean("removes")
    /** Why it cannot be moved, empty when it can. */
    val blocked: String = j.text("blocked")
}

/**
 * A sign-in the player finishes in the browser, or a login being added to the account (`link`). `code` is typed on the
 * provider's page, `confirm` only compared with it. At the end there is a new account's nick to pick (`signup`, its ticket),
 * a login to `move`, or `said`: how it went.
 */
data class Login(
    val provider: String, val link: Boolean, val url: String = "", val code: String = "", val confirm: String = "",
    val signup: String? = null, val nick: String = "", val move: LoginMove? = null, val said: String? = null, val done: Boolean = false,
) {
    val name get() = Logins.NAMES[provider] ?: provider
}

/**
 * Signing in with Discord, Microsoft, Google and GitHub (social:loginOAuth on a PC). The server says how it went when asked;
 * its page "Is it you?" with the same code guards against a link someone else started, so the browser need not come back here.
 * It runs apart from the screen: the player is in the browser meanwhile.
 */
class Logins(private val social: Social, private val pause: Long = 2000) {
    val state = MutableStateFlow<Login?>(null)
    private var attempt = 0

    /** False once this attempt was cancelled or another one began. */
    private fun show(n: Int, l: Login?) = synchronized(this) { (n == attempt).also { if (it) state.value = l } }

    fun start(provider: String, link: Boolean) {
        val n = synchronized(this) { state.value = Login(provider, link); ++attempt }
        Thread({
            val l = Login(provider, link)
            try {
                follow(n, l)
            } catch (e: Problem) {
                show(n, l.copy(said = e.message))
            } catch (e: JSONException) {
                show(n, l.copy(said = SocialError("provider_failed", 0).message))
            }
        }, "login").apply { isDaemon = true }.start()
    }

    /** Also when the player has read how it went. */
    fun close() = synchronized(this) { attempt++; state.value = null }

    private fun follow(n: Int, l: Login) {
        val s = social.call("POST", "/v1/auth/${l.provider}/start", JSONObject().put(if (l.link) "askMove" else "askHandle", true), l.link)
        // the server says where to go, and only a web page is opened
        val url = s.getString("url").takeIf { it.startsWith("https://") } ?: throw SocialError("provider_failed", 0)
        val poll = "/v1/auth/poll?state=${WebText.enc(s.getString("state"))}"
        val until = System.currentTimeMillis() + 10 * 60_000
        if (!show(n, l.copy(url = url, code = s.text("code"), confirm = s.text("confirm")))) return
        while (System.currentTimeMillis() < until) {
            Thread.sleep(pause)
            if (synchronized(this) { n != attempt }) return
            val res = try {
                social.call("GET", poll, auth = false)
            } catch (e: SocialError) {
                // the connection blinks while the browser is in front
                if (e.status == 0 || e.status >= 500) continue else throw e
            }
            val signup = res.optJSONObject("signup")
            val move = res.optJSONObject("move")?.let(::LoginMove)
            if (res.optBoolean("linked")) {
                social.me(res.getJSONObject("user"))
                show(n, l.copy(said = t("Połączono konto ${l.name}.", "Linked ${l.name}."), done = true))
            } else if (signup != null) show(n, l.copy(signup = signup.getString("ticket"), nick = signup.text("suggestion")))
            else if (move != null) show(n, if (move.blocked.isEmpty()) l.copy(move = move) else l.copy(said = SocialError(move.blocked, 0).message))
            else if (res.has("token")) {
                // cancelled at the last moment: nobody is signed in behind the player's back
                if (synchronized(this) { n == attempt }) enter(n, l, res)
            } else continue
            return
        }
        throw SocialError("login_expired", 0)
    }

    private fun enter(n: Int, l: Login, res: JSONObject) {
        social.signedIn(res)
        show(n, l.copy(signup = null, said = t("Zalogowano jako ${social.state.value.me?.name}.", "Signed in as ${social.state.value.me?.name}."), done = true))
    }

    /** The new account, with the nick the player picked. A nick that is taken throws, and another can be tried. */
    fun signUp(l: Login, nick: String) {
        val n = synchronized(this) { attempt }
        enter(n, l, social.call("POST", "/v1/auth/signup", JSONObject().put("ticket", l.signup).put("handle", nick.trim().removePrefix("@")), false))
    }

    /** The login comes to this account; the other one is gone when it was its only login. */
    fun move(m: LoginMove) = social.me(social.call("POST", "/v1/me/move-login", JSONObject().put("ticket", m.ticket)))
    fun unlink(provider: String) = social.me(social.call("DELETE", "/v1/me/providers/$provider"))

    companion object {
        val NAMES = mapOf("discord" to "Discord", "google" to "Google", "github" to "GitHub", "microsoft" to "Microsoft")
        /** The ones the server has and this launcher knows; none on a server that does not say. */
        fun offered(health: JSONObject?) = health?.optJSONArray("providers").words().filter { it in NAMES }
    }
}
