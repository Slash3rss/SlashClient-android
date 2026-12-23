package pl.slashclient.launcher

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.view.Display
import org.json.JSONArray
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
    /** Whether an answer can be added: a private report that is closed takes none (reports from before are public and always do). */
    val open = !j.optBoolean("private") || status == "open" || status == "confirmed"
}

/** An answer under a report; `staff`: from the people behind SlashClient. */
class BugAnswer(j: JSONObject) {
    val by: String = j.text("authorHandle")
    val staff = j.optBoolean("staff")
    val at = j.optLong("createdAt")
    val body: String = j.optString("body")
}

/** Bug reports: written on the website, seen by their author and the team (those from before by everyone). */
object Bugs {
    /** The latest reports of everyone, or only this player's. */
    // shortcut: one's own are picked from the 300 most lately changed, for the server cannot ask by author; give /v1/bugs an author when there are more
    fun list(s: Social, mine: Boolean): List<Bug> {
        val all = mutableListOf<Bug>()
        for (page in 0 until if (mine) 10 else 1) {
            val res = s.call("GET", "/v1/bugs?page=$page", auth = s.state.value.signedIn)
            all += res.optJSONArray("bugs").rows().map(::Bug)
            if (all.size >= res.optInt("total")) break
        }
        return if (mine) all.filter { it.author == s.me() } else all
    }

    fun one(s: Social, id: Int): Pair<Bug, List<BugAnswer>> = s.call("GET", "/v1/bugs/$id", auth = s.state.value.signedIn).let { Bug(it.getJSONObject("bug")) to it.optJSONArray("comments").rows().map(::BugAnswer) }

    const val VERSION = "Android ${BuildConfig.VERSION_NAME}"

    /** What a report says about the game and the phone; the server keeps these fields and no others. */
    fun details(context: Context, p: Profile): JSONObject {
        val (ram, screen) = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) } to context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).mode
        return JSONObject().put("launcher", VERSION).put("game", p.version).put("loader", if (p.plain) "Vanilla" else p.loader.title)
            .put("java", "25").put("memory", "${Weak.memory(p.weak, p.memory.takeIf { it > 0 } ?: Settings(context).memory)} MB")
            .put("os", "Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}")
            .put("cpu", if (Build.VERSION.SDK_INT >= 31) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else Build.HARDWARE)
            .put("gpu", listOf(gpu(), if (Driver.needed(context)) "Turnip" else "").filter { it.isNotEmpty() }.joinToString(", "))
            .put("ram", "${kotlin.math.ceil(ram.totalMem / 1073741824.0).toInt()} GB").put("screen", "${screen.physicalWidth}×${screen.physicalHeight}")
            .put("mods", JSONArray(if (p.plain) emptyList<String>() else Mods.list(p).filter { it.on }.map { "${it.name} ${it.version}".trim() }.take(400)))
    }

    /** The graphics chip's name, which Android only tells someone about to draw; empty when it would not. */
    private fun gpu(): String {
        val d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        // the launcher's own drawing holds this display too, so it is never terminated here
        if (!EGL14.eglInitialize(d, IntArray(2), 0, IntArray(2), 1)) return ""
        val found = arrayOfNulls<EGLConfig>(1)
        EGL14.eglChooseConfig(d, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, found, 0, 1, IntArray(1), 0)
        val config = found[0] ?: return ""
        val surface = EGL14.eglCreatePbufferSurface(d, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        val gl = EGL14.eglCreateContext(d, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        try {
            return if (EGL14.eglMakeCurrent(d, surface, surface, gl)) GLES20.glGetString(GLES20.GL_RENDERER).orEmpty() else ""
        } finally {
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(d, surface)
            EGL14.eglDestroyContext(d, gl)
        }
    }

    /** Leaves the log and the details on the server and gives the website's address, where the player writes the rest. */
    fun start(s: Social, log: String, details: JSONObject): String {
        val id = if (log.isBlank()) "" else sendLog(s, log)
        val draft = try {
            s.call("POST", "/v1/bugs/drafts", JSONObject().put("logId", id).put("details", details), auth = false).optString("id")
        } catch (e: SocialError) {
            "" // an older server, or one taking no reports: the page opens with the log alone
        }
        return "${s.server}/zgloszenia?nowe=1&wersja=${WebText.enc(VERSION)}" + (if (id.isEmpty()) "" else "&log=$id") + if (draft.isEmpty()) "" else "&szkic=$draft"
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
