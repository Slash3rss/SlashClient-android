package pl.slashclient.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow

/** New versions of the launcher itself, from the same place as on a PC. tools/wydanie.mjs makes the files. */
object Updates {
    class New(val code: Int, val name: String, val file: String, val size: Long, val sha256: String)

    /** `done`: bytes so far while it downloads; `apk`: here and checked; `trouble`: why the last try failed. */
    data class State(val new: New? = null, val done: Long? = null, val apk: File? = null, val trouble: String? = null)

    val state = MutableStateFlow(State())
    private const val FEED = "https://slashclient.pl/aktualizacje/"
    private const val EVERY = 3 * 3600_000L
    private var asked = 0L

    /** Lines of `name: value`; null when anything in it is not as it should be. */
    fun parse(text: String): New? {
        val v = text.lines().mapNotNull { l -> l.split(": ", limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        return New(
            v["versionCode"]?.toIntOrNull() ?: return null,
            v["version"]?.takeIf { Regex("[\\w.-]{1,32}").matches(it) } ?: return null,
            v["path"]?.takeIf { Regex("\\w[\\w.-]{0,120}\\.apk").matches(it) } ?: return null,
            v["size"]?.toLongOrNull()?.takeIf { it in 1..(1L shl 30) } ?: return null,
            v["sha256"]?.takeIf { Regex("[0-9a-f]{64}").matches(it) } ?: return null,
        )
    }

    /** A build for tests asks only the address in its test-update file. */
    private fun feed(context: Context): String? =
        if (!BuildConfig.DEBUG) FEED else File(context.filesDir, "test-update").takeIf { it.exists() }?.readText()?.trim()

    /** On its own every few hours, or because the player asked; true when there is something new. Not on the main thread. */
    @Synchronized
    fun check(context: Context, now: Boolean): Boolean {
        val s = state.value
        if (s.done != null || !now && System.currentTimeMillis() - asked < EVERY) return s.new != null
        val feed = feed(context) ?: return false
        val c = connect(feed + "latest-android.yml")
        val new = try {
            // no release has a version for Android yet
            if (c.responseCode == 404) null
            else if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            else parse(c.inputStream.use { String(it.readBytes()) }) ?: throw IOException("bad update feed")
        } finally {
            c.disconnect()
        }
        asked = System.currentTimeMillis()
        if (new == null || new.code <= BuildConfig.VERSION_CODE) {
            state.value = State()
            folder(context).deleteRecursively()
            return false
        }
        if (s.new?.sha256 != new.sha256) state.value = State(new)
        return true
    }

    fun metered(context: Context) = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    // shortcut: starts over when Android stops the launcher in the middle; ask the server for the rest when updates get much bigger
    fun download(context: Context) {
        val new = state.value.new ?: return
        if (state.value.done != null || state.value.apk != null) return
        state.value = State(new, 0)
        Thread {
            state.value = try {
                State(new, apk = fetch(context, new))
            } catch (e: IOException) {
                Log.w("SlashClient", "update", e)
                State(new, trouble = t("Nie udało się pobrać. Dotknij, żeby spróbować ponownie.", "The download failed. Tap to try again."))
            }
        }.start()
    }

    private fun fetch(context: Context, new: New): File {
        val apk = File(folder(context), new.sha256 + ".apk")
        if (apk.exists()) return apk
        // an older download that was never installed
        folder(context).deleteRecursively()
        folder(context).mkdirs()
        val part = File(apk.path + ".part")
        val sha = MessageDigest.getInstance("SHA-256")
        var done = 0L
        Slow(connect(feed(context)!! + new.file).inputStream).use { input ->
            part.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    done += n
                    if (done > new.size) throw IOException("too big: ${new.file}")
                    out.write(buffer, 0, n)
                    sha.update(buffer, 0, n)
                    state.value = State(new, done)
                }
            }
        }
        if (Install.hex(sha.digest()) != new.sha256) throw IOException("bad hash: ${new.file}")
        part.replace(apk)
        return apk
    }

    private fun folder(context: Context) = File(context.cacheDir, "update")

    private fun connect(url: String): HttpURLConnection {
        if (!url.startsWith("https://") && !BuildConfig.DEBUG) throw IOException("not https: $url")
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "SlashClient-Android/${BuildConfig.VERSION_NAME}")
        }
    }

    /** Hands the file to Android, which takes it only with our signing key, asks the player when it has to, and closes the launcher to swap it. */
    fun install(context: Context) {
        val apk = state.value.apk ?: return
        // Android empties the cache when the phone is short of space
        if (!apk.exists()) {
            state.value = State(state.value.new)
            return download(context)
        }
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            try {
                session.openWrite("launcher", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, Intent(context, UpdateReceiver::class.java), flags).intentSender)
            } catch (e: IOException) {
                session.abandon()
                throw e
            }
        }
    }
}

/** What Android says about the update, and the news that it is done: by then the launcher was closed. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) return updated(context)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            else -> {
                Log.w("SlashClient", "update: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                Updates.state.value = Updates.state.value.copy(
                    trouble = if (status == PackageInstaller.STATUS_FAILURE_STORAGE) t("Za mało miejsca w telefonie.", "Not enough space on the phone.")
                    else t("Android nie przyjął aktualizacji. Dotknij, żeby spróbować ponownie.", "Android did not take the update. Tap to try again."),
                )
            }
        }
    }

    private fun updated(context: Context) {
        val notes = context.getSystemService(NotificationManager::class.java)
        notes.createNotificationChannel(NotificationChannel("update", t("Aktualizacje launchera", "Launcher updates"), NotificationManager.IMPORTANCE_DEFAULT))
        notes.notify(
            "update", 1,
            Notification.Builder(context, "update").setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("SlashClient ${BuildConfig.VERSION_NAME}")
                .setContentText(t("Launcher jest zaktualizowany. Dotknij, żeby wrócić.", "The launcher is up to date. Tap to go back.")).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build(),
        )
    }
}

/** On the start page, only when there is a newer launcher. */
@Composable
internal fun MainActivity.UpdateItem() {
    val s by Updates.state.collectAsState()
    val new = s.new ?: return
    val done = s.done
    Item(
        Icon.UPDATE, t("Nowa wersja launchera: ${new.name}", "New launcher version: ${new.name}"),
        when {
            done != null -> t("Pobieranie: ${done shr 20} z ${new.size shr 20} MB", "Downloading: ${done shr 20} of ${new.size shr 20} MB")
            s.trouble != null -> s.trouble!!
            s.apk != null -> t("Dotknij, żeby zainstalować. Światy i ustawienia zostają.", "Tap to install. Worlds and settings stay.")
            else -> t("Dotknij, żeby pobrać (${new.size shr 20} MB).", "Tap to download (${new.size shr 20} MB).")
        },
    ) {
        if (s.apk != null) work(null) { Updates.install(this) } else Updates.download(this)
    }
}

/** In the settings. */
@Composable
internal fun MainActivity.UpdateSettings(s: Settings) {
    var auto by remember { mutableStateOf(s.updates) }
    Card {
        Heading(Icon.UPDATE, t("Aktualizacje launchera", "Launcher updates"))
        Note(t("Masz wersję ${BuildConfig.VERSION_NAME}. Bez Wi-Fi launcher tylko daje znać, że jest nowsza.", "You have version ${BuildConfig.VERSION_NAME}. Without Wi-Fi the launcher only says that there is a newer one."))
        Toggle(t("Pobieraj same", "Download on their own"), auto) { auto = it; s.updates = it }
    }
    Item(Icon.REFRESH, t("Sprawdź aktualizacje", "Check for updates"), t("Nowsza pojawi się na stronie głównej", "A newer one shows on the start page")) {
        var found: Boolean? = null // stays so when the check fails, which says so itself
        work(null, always = true, after = { if (found == true) screen = MainActivity.Screen.HOME else if (found == false) message = t("Masz najnowszą wersję.", "You have the newest version.") }) {
            found = Updates.check(this, true)
            if (found == true) Updates.download(this)
        }
    }
}
