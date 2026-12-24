package pl.slashclient.launcher

import android.content.Intent
import android.graphics.Point
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import java.io.File
import java.time.LocalDate
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.libsdl.app.SDLActivity
import org.libsdl.app.SDLSurface

/** Minecraft on screen. Runs in its own process (":game"): the game's Java can start only once in a process. */
class GameActivity : SDLActivity() {
    private lateinit var controls: TouchControls
    private lateinit var launch: Array<String>
    /** The benchmark plays by itself: nothing the player touches reaches the game. */
    private var run: BenchmarkRun? = null
    private val dns by lazy { File(cacheDir, "dns") }
    private val later = Handler(Looper.getMainLooper())
    // Android then freezes the game, and a server drops the player as after a lost connection
    private val stopWaiting = Runnable { stopService(Intent(this, GameService::class.java)) }

    // time on screen, written down as it passes: Android may end this process without a word
    private lateinit var profile: Profile
    private var countedTo = 0L
    private var counted = false
    private val count = object : Runnable {
        override fun run() {
            countTime()
            later.postDelayed(this, 30_000L)
        }
    }

    private fun countTime() {
        val now = SystemClock.elapsedRealtime()
        try {
            PlayTime.add(filesDir, LocalDate.now(), profile, now - countedTo, !counted)
            counted = true
            Sessions.tick(filesDir, now - countedTo)
        } catch (e: java.io.IOException) {
            android.util.Log.w("SlashClient", "play time", e)
        }
        countedTo = now
    }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) = writeDns(link)
    }

    override fun onCreate(state: Bundle?) {
        val settings = Settings(this)
        profile = Profiles.current(this)
        val screen = Point().also { @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealSize(it) }
        val scale = settings.resolution / 100f
        val w = (max(screen.x, screen.y) * scale).roundToInt()
        val h = (min(screen.x, screen.y) * scale).roundToInt()
        Sync.before(filesDir, Profiles.visible(this), profile)
        Options.beforeStart(settings.optionsFile(), t("pl", "en") == "pl", Profiles.current(this).version)
        Weak.apply(profile.dir, profile.weak)
        val quick = intent.getStringArrayExtra("quick").orEmpty().toList()
        val byMod = quick.lastOrNull() == Benchmark.BY_MOD
        val benchmark = byMod || quick.lastOrNull() == Benchmark.WORLD
        if (benchmark) Options.lend(settings.optionsFile(), if (byMod) Benchmark.BY_MOD_OPTIONS else Benchmark.OPTIONS)
        else Sessions.begin(filesDir, profile)
        Game.firstHud(Install.gameDir(this))
        Game.mendFabric(Install.gameDir(this))
        val net = getSystemService(ConnectivityManager::class.java)
        writeDns(net.getLinkProperties(net.activeNetwork))
        net.registerDefaultNetworkCallback(network)
        val account = Accounts.saved(this).playing(profile) ?: Account("Player", "00000000-0000-4000-8000-000000000000", "0", "0", "", 0)
        launch = Game.arguments(this, account, w, h, dns, quick - Benchmark.BY_MOD, GameLink.start(this, profile, account) + if (byMod) Benchmark.java(quick.size == 1) else emptyList())
        SDLSurface.scale = scale
        Driver.choose(this) // before SDL loads and looks for Vulkan
        super.onCreate(state)
        controls = TouchControls(this, scale)
        controls.keepScreenOn = true // loading takes longer than many phones wait before going dark
        addContentView(controls, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        controls.away = benchmark // the picture is all there is to it
        if (benchmark) run = BenchmarkRun(this, profile, "${w}×$h", byMod).also { addContentView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)) }
        else if (settings.heat) addContentView(HeatLine(this), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
    }

    /** native/boot's Java reads it for every server lookup. Link-local servers need a network name Java does not know. */
    private fun writeDns(link: LinkProperties?) {
        dns.writeText(link?.dnsServers.orEmpty().filter { !it.isLinkLocalAddress }.joinToString("\n") { it.hostAddress!! })
    }

    override fun onResume() {
        super.onResume()
        GameLink.screen = this
        later.removeCallbacks(stopWaiting)
        countedTo = SystemClock.elapsedRealtime()
        later.postDelayed(count, 30_000L)
        startForegroundService(Intent(this, GameService::class.java))
    }

    override fun onPause() {
        GameLink.screen = null
        controls.letGo()
        later.removeCallbacks(count)
        countTime()
        later.postDelayed(stopWaiting, 5 * 60_000L)
        super.onPause()
    }

    override fun onDestroy() {
        stopService(Intent(this, GameService::class.java))
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        super.onDestroy()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (run != null) return true
        if (e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) {
            controls.away = true
            return super.dispatchTouchEvent(e)
        }
        controls.touch(e)
        return true
    }

    /** Back works like Escape instead of throwing the player out of the game. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.device?.let { !it.isVirtual && it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC } == true) controls.away = true
        run?.let { if (e.keyCode == KeyEvent.KEYCODE_BACK) it.cancel(); return true }
        if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN) onNativeKeyDown(KeyEvent.KEYCODE_ESCAPE) else onNativeKeyUp(KeyEvent.KEYCODE_ESCAPE)
        return true
    }

    override fun getLibraries() = arrayOf("c++_shared", "SDL3", "slashgame")
    override fun getArguments() = launch

    /** The game's window counts as resizable, for which SDL would allow portrait: keep the manifest's landscape. */
    override fun setOrientationBis(w: Int, h: Int, resizable: Boolean, hint: String?) {}
}
