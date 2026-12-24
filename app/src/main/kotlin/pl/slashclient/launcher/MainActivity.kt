package pl.slashclient.launcher

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    internal enum class Screen { HOME, PROFILES, SETTINGS, WORLDS, MODS, SKIN, GALLERY, LICENCES, ACCOUNTS, STATS, CONSOLE, STORAGE, SERVERS, NEWS, WIKI, FRIENDS, CHAT, ACCOUNT, COSMETICS, REWARDS, CLOUD, COMMUNITIES, COMMUNITY, CLAN, BUGS, BENCHMARK, CONFIGS, KEYS }

    internal var screen by mutableStateOf(Screen.HOME)
    internal var account by mutableStateOf<Account?>(null)
    internal var accounts by mutableStateOf<List<Account>>(emptyList())
    internal var code by mutableStateOf<DeviceCode?>(null)
    internal var message by mutableStateOf<String?>(null)
    internal var crashed by mutableStateOf(false)
    /** What a bug report would send, and the log, while the player is asked about them. */
    internal var report by mutableStateOf<Pair<org.json.JSONObject, String>?>(null)
    /** Why the last game closed, when its log says something we know. */
    internal var cause by mutableStateOf<String?>(null)
    internal var ready by mutableStateOf(false)
    /** What is saved on the phone was read; before that, "sign in" could show to a player who is signed in. */
    internal var loaded by mutableStateOf(false)
    internal companion object {
        private var started by mutableStateOf(false)
        /** The step of the guide for a new player; null when it is closed. Here, as a change of the language makes the screen anew. */
        var wizard by mutableStateOf<Int?>(null)
    }
    internal var starting by mutableStateOf(false)
    internal var ask by mutableStateOf<Pair<String, () -> Unit>?>(null)
    internal var chosen by mutableStateOf<Profile?>(null)
    internal val profile get() = chosen!!
    internal val version get() = profile.version
    /** Who plays in the chosen profile. */
    internal val plays get() = accounts.firstOrNull { it.uuid == profile.account } ?: account
    internal var look by mutableStateOf(Look.USUAL)
    internal var worlds by mutableStateOf<List<File>>(emptyList())
    /** Something from work() is going on. */
    internal var working by mutableStateOf(false)
    internal var signIn: Job? = null
    /** Friends and chats; null for the moment it takes to read what is kept of them. */
    internal var social by mutableStateOf<Social?>(null)
    /** The conversation on screen: a friend's or a group's id, and whether it is a group. */
    internal var chat by mutableStateOf<Pair<String, Boolean>?>(null)
    /** Whose achievements and profile are on screen; null for the player's own. */
    internal var player by mutableStateOf<Person?>(null)
    /** The next page opens on its shop or invites, not on its first part. */
    internal var straightIn = false
    internal fun straight(to: Screen) { player = null; straightIn = true; screen = to }
    /** The community on screen and its channel. */
    internal var room by mutableStateOf<Pair<String, String>?>(null)
    /** The player tapped Play and waits: the game starts by itself after the download. */
    internal var playNext = false
    /** Whose files of settings or keys are on screen. */
    internal var edited by mutableStateOf<Profile?>(null)
    /** How the last game went, until the player closes it. */
    internal var summary by mutableStateOf<Session?>(null)
    /** Where the game is to go right after it starts (LastPlace.arguments); empty for its own menu. */
    private var quick = emptyList<String>()

    /** The whole activity is scaled, so dialogs and menus, which are windows of their own, are as well. */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        applyOverrideConfiguration(Configuration().apply { densityDpi = base.resources.configuration.densityDpi * Settings(base).scale / 100 })
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putBoolean("settings", screen == Screen.SETTINGS)
    }

    override fun onCreate(state: Bundle?) {
        Curse.server = Social.address(this)
        super.onCreate(state)
        // by the launcher's theme, whatever mode the phone is in
        if (state?.getBoolean("settings") == true) screen = Screen.SETTINGS // after a change of the scale or the language
        bars(paper.light)
        chosen = Profiles.current(this)
        Limit.set(Settings(this).downloads)
        startSocial()
        lifecycleScope.launch(Dispatchers.IO) { Mojang.refresh(filesDir) }
        lifecycleScope.launch(Dispatchers.IO) {
            val saved = Accounts.saved(this@MainActivity)
            val r = Install.ready(this@MainActivity, profile)
            withContext(Dispatchers.Main) { maybeWizard(saved.all.isEmpty()); account = saved.chosen; accounts = saved.all; ready = r; loaded = true }
        }
        lifecycleScope.launch {
            Install.state.collect {
                if (it is Install.State.Ready) {
                    ready = true
                    Install.state.value = Install.State.Idle
                    playIfWaiting()
                }
            }
        }
        setContent {
            MaterialTheme(
                (if (paper.light) lightColorScheme() else darkColorScheme()).copy(primary = look.light, surfaceTint = look.light, secondaryContainer = look.accent, background = Back, surface = Panel, onSurface = Ink, onBackground = Ink, surfaceContainerHigh = Panel),
                typography = Typography().run { copy(bodyLarge = bodyLarge.copy(fontFamily = Outfit), bodyMedium = bodyMedium.copy(fontFamily = Outfit), labelLarge = labelLarge.copy(fontFamily = Outfit), headlineSmall = headlineSmall.copy(fontFamily = Outfit)) },
            ) { CompositionLocalProvider(LocalContentColor provides Ink) { App() } }
        }
    }

    /** Android starts the game only from an app in front, so a download that ended elsewhere waits for the player to come back. */
    internal fun playIfWaiting() {
        if (!playNext || !ready || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        playNext = false
        play(quick)
    }

    internal fun dress() {
        look = Settings(this).run { Themes.worn(LocalDate.now(), theme, themeAccent, seasonal, season, social?.state?.value?.off.orEmpty()) }
        if (paper.light != look.paper.light) bars(look.paper.light)
        paper = look.paper
    }

    /** The clock and the battery have to be seen on the page's colour. */
    private fun bars(light: Boolean) = (if (light) SystemBarStyle.light(0, 0) else SystemBarStyle.dark(0)).let { enableEdgeToEdge(it, it) }

    /** Not while files of a profile are in use. */
    internal fun busy(): Boolean {
        if (Game.running(this)) message = t("Najpierw wyjdź z gry.", "Leave the game first.")
        else if (Install.state.value is Install.State.Working) message = t("Poczekaj na koniec pobierania.", "Wait for the download to end.")
        else return false
        return true
    }

    internal fun choose(p: Profile) {
        if (busy()) return
        Profiles.choose(this, p)
        Install.state.value = Install.State.Idle
        chosen = p
        loaded = false
        lifecycleScope.launch {
            ready = withContext(Dispatchers.IO) { Install.ready(this@MainActivity, p) }
            loaded = true
        }
    }

    override fun onResume() {
        super.onResume()
        dress()
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (!Game.running(this@MainActivity) && Updates.check(this@MainActivity, false) && Settings(this@MainActivity).updates && !Updates.metered(this@MainActivity)) Updates.download(this@MainActivity)
            } catch (e: java.io.IOException) {
                android.util.Log.i("SlashClient", "update check: $e") // asks again the next time
            }
        }
        val settings = Settings(this)
        if (settings.benchmark != 0L) {
            settings.benchmark = 0
            screen = Screen.BENCHMARK
        }
        playIfWaiting()
        keepCopies()
        // Android writes down how the game ended a moment after this screen is back
        lifecycleScope.launch {
            repeat(4) {
                // the options a benchmark borrowed, as soon as its game is gone
                if (!Game.running(this@MainActivity)) withContext(Dispatchers.IO) { Options.giveBack(settings.optionsFile()); Sessions.finish(filesDir) }?.let { if (settings.summary && !crashed) summary = it }
                when (Game.lastEnd(this@MainActivity)) {
                    Game.End.CRASH -> {
                        cause = withContext(Dispatchers.IO) { Crash.explain(Game.readLog(this@MainActivity), profile.loaderVersion.isNotEmpty()) }
                        crashed = true
                        summary = null
                    }
                    Game.End.SYSTEM -> message = t("Android zamknął grę w tle, żeby odzyskać pamięć.", "Android closed the game in the background to get memory back.")
                    null -> {}
                }
                delay(1000)
            }
        }
    }

    /** Copies on the account that the player lets the launcher keep up to date. */
    private fun keepCopies() {
        val s = social ?: return
        lifecycleScope.launch {
            delay(5000) // the game that has just ended writes its settings down
            if (!working && !Game.running(this@MainActivity)) withContext(Dispatchers.IO) { Cloud.auto(this@MainActivity, s) }?.let { message = it }
        }
    }

    // ---- actions

    internal fun signIn() {
        if (signIn?.isActive == true) return
        signIn = lifecycleScope.launch {
            try {
                val c = withContext(Dispatchers.IO) { Accounts.startCode() }
                code = c
                var got: Account? = null
                while (got == null && System.currentTimeMillis() < c.until) {
                    delay(c.interval * 1000L)
                    got = withContext(Dispatchers.IO) {
                        try {
                            Accounts.poll(this@MainActivity, c)
                        } catch (e: Problem) {
                            throw e
                        } catch (e: IOException) {
                            null // the connection blinked while the browser was in front
                        }
                    }
                }
                account = got ?: throw Problem(t("Kod wygasł. Spróbuj ponownie.", "The code expired. Try again."))
                readAccounts()
            } catch (e: Problem) {
                message = e.message
            } catch (e: IOException) {
                message = t("Brak połączenia z internetem.", "No internet connection.")
            } finally {
                code = null
            }
        }
    }

    internal fun openCode(c: DeviceCode) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", c.user))
        open(c.page)
    }

    internal fun open(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: android.content.ActivityNotFoundException) {
        message = t("Nie ma przeglądarki. Otwórz na innym urządzeniu: $url", "There is no browser. Open this on another device: $url")
    }

    internal fun play(to: List<String> = emptyList()) {
        quick = to
        if (Game.running(this)) {
            // the game that runs leaves where it is and joins by itself
            if (to.firstOrNull() == "--quickPlayMultiplayer") BridgeService.join(to[1])
            return startActivity(Intent(this, GameActivity::class.java))
        }
        if (starting || !loaded) return
        if (working) {
            // the game would write to files that are being copied right now
            message = t("Poczekaj chwilę, launcher jeszcze coś robi.", "Wait a moment, the launcher is still doing something.")
            return
        }
        if (plays == null) return signIn()
        if (!ready) return askDownload()
        starting = true
        cause = null
        lifecycleScope.launch {
            try {
                val uuid = plays?.uuid
                withContext(Dispatchers.IO) { Accounts.fresh(this@MainActivity, uuid) }?.let { if (it.uuid == account?.uuid) account = it }
                startActivity(Intent(this@MainActivity, GameActivity::class.java).putExtra("quick", to.toTypedArray()))
            } catch (e: Problem) {
                message = e.message
            } finally {
                starting = false
            }
        }
    }

    internal fun askDownload() {
        Install.unsupported(version, Install.versions(this))?.let { message = it; return }
        lifecycleScope.launch {
            val (left, lacks) = withContext(Dispatchers.IO) {
                try {
                    Install.fetchIndex(this@MainActivity, profile)
                } catch (e: IOException) {
                    android.util.Log.i("SlashClient", "index: $e") // the download itself will say what is wrong
                }
                // from 1.20 to 26.1 the game does not know Vulkan, and where we bring a driver the one of the phone does not matter
                Install.missing(this@MainActivity, profile).sumOf { it.size } to if (Install.versionOrder.compare(version, "26.2") < 0 || Driver.needed(this@MainActivity)) "" else Game.lacks()
            }
            val start = {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
                playNext = true
                startForegroundService(Intent(this@MainActivity, InstallService::class.java))
                Unit
            }
            val net = getSystemService(ConnectivityManager::class.java)
            val metered = net.getNetworkCapabilities(net.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true
            val notes = listOfNotNull(
                if (left > 0) t("Do pobrania: ${left shr 20} MB.", "To download: ${left shr 20} MB.") else null,
                if (!Loaders.built(filesDir, profile)) t("Potem instalator ${profile.loader.title} pobierze resztę i przygotuje grę. Zajmie to kilka minut.", "Then the installer of ${profile.loader.title} downloads the rest and prepares the game. It takes a few minutes.") else null,
                if (left > 0 && metered) t("Nie masz teraz Wi-Fi, to zużyje pakiet danych.", "You are not on Wi-Fi, this will use mobile data.") else null,
                if (lacks.isNotEmpty()) t("Ten telefon prawdopodobnie nie uruchomi Minecrafta $version (brakuje: $lacks).", "This phone probably cannot run Minecraft $version (missing: $lacks).") else null,
            )
            if (notes.isEmpty()) start() else ask = notes.joinToString("\n\n") to start
        }
    }

    internal fun askReport() {
        lifecycleScope.launch { report = withContext(Dispatchers.IO) { Bugs.details(this@MainActivity, profile) to Game.readLog(this@MainActivity) } }
    }

    internal fun shareLog() {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { Game.readLog(this@MainActivity).takeLast(120_000) }
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        }
    }

    /** Runs work on files or the network away from the screen, and tells the player how it went; without `done` only of trouble. */
    internal fun work(done: String?, always: Boolean = false, after: () -> Unit = {}, job: () -> Unit) {
        if (!always && busy() || working) return
        working = true
        lifecycleScope.launch {
            val text = try {
                withContext(Dispatchers.IO) { job() }
                done
            } catch (e: Problem) {
                e.message
            } catch (e: Exception) {
                android.util.Log.w("SlashClient", "work", e)
                if (e is java.net.UnknownHostException || e is java.net.ConnectException) t("Brak połączenia z internetem.", "No internet connection.") else t("Nie udało się: ${e.message}", "It did not work: ${e.message}")
            }
            working = false
            if (text != null) message = text
            after()
        }
    }

    internal fun readWorlds() {
        lifecycleScope.launch { worlds = withContext(Dispatchers.IO) { Worlds.list(this@MainActivity) } }
    }

    // ---- screens

    @Composable
    internal fun App() = BoxWithConstraints(Modifier.fillMaxSize()) {
        // held sideways or on a tablet: the side bar, as on a PC
        val wide = maxWidth > 700.dp || maxWidth > 560.dp && maxWidth > maxHeight
        Sky(look)
        Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.TopCenter) {
            if (wide) {
                Row(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.width(220.dp).fillMaxHeight().glass().verticalScroll(rememberScrollState()).padding(14.dp), Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.Center, Alignment.CenterVertically) { Brand(40.dp, 20.sp) }
                        Nav(Icon.PLAY, t("Graj", "Play"), screen == Screen.HOME) { screen = Screen.HOME }
                        Tabs(1)
                    }
                    Box(Modifier.weight(1f).fillMaxHeight(), Alignment.TopCenter) { Current(true) }
                }
            } else {
                Current(false)
            }
            if (look == Look.CHRISTMAS) Lights(Modifier.fillMaxWidth().height(28.dp))
        }
        BackHandler(screen != Screen.HOME) { back() }
        Wizard()
        Dialogs()
        Splash()
    }

    /** As on a PC: the logo and "Loading…" until the profiles and accounts are read. Android's own start screen can only show a picture. */
    @Composable
    private fun Splash() {
        // at least a moment, so it does not blink, and never for good, whatever goes wrong; not again when the screen is only made anew
        LaunchedEffect(Unit) { if (!started) { delay(700); withTimeoutOrNull(5000) { snapshotFlow { loaded }.first { it } }; started = true } }
        AnimatedVisibility(!started, enter = EnterTransition.None, exit = if (calm) ExitTransition.None else fadeOut(tween(350))) {
            // takes the touches, so nothing under it is pressed
            Box(Modifier.fillMaxSize().background(Back).pointerInput(Unit) { detectTapGestures { } }, Alignment.Center) {
                Sky(look)
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Brand(112.dp, 30.sp)
                    val bar = Modifier.width(180.dp).height(4.dp).clip(RoundedCornerShape(2.dp))
                    if (calm) LinearProgressIndicator({ .4f }, bar, look.accent, Well, drawStopIndicator = {}) else LinearProgressIndicator(bar, look.accent, Well)
                    Text(t("Ładowanie…", "Loading…"), color = Muted, fontSize = 13.sp)
                }
            }
        }
    }

    internal fun back() {
        screen = when (screen) {
            Screen.LICENCES, Screen.STORAGE, Screen.BUGS, Screen.BENCHMARK -> Screen.SETTINGS
            Screen.REWARDS -> if (player == null) Screen.HOME else Screen.FRIENDS
            Screen.CHAT, Screen.ACCOUNT, Screen.COMMUNITIES, Screen.CLAN -> Screen.FRIENDS
            Screen.COMMUNITY -> Screen.COMMUNITIES
            Screen.CLOUD, Screen.CONFIGS, Screen.KEYS -> Screen.PROFILES
            else -> Screen.HOME
        }
    }

    @Composable
    internal fun Current(wide: Boolean) = when (screen) {
        Screen.HOME -> Home(wide)
        Screen.SETTINGS -> SettingsPage()
        Screen.WORLDS -> WorldsPage()
        Screen.PROFILES -> ProfilesPage()
        Screen.MODS -> ModsPage()
        Screen.SKIN -> SkinPage()
        Screen.GALLERY -> GalleryPage()
        Screen.LICENCES -> LicencesPage()
        Screen.ACCOUNTS -> AccountsPage()
        Screen.STATS -> StatsPage()
        Screen.CONSOLE -> ConsolePage()
        Screen.STORAGE -> StoragePage()
        Screen.SERVERS -> ServersPage()
        Screen.NEWS -> ReadPage(false)
        Screen.WIKI -> ReadPage(true)
        Screen.FRIENDS -> FriendsPage()
        Screen.CHAT -> ChatPage()
        Screen.ACCOUNT -> AccountPage()
        Screen.COSMETICS -> CosmeticsPage()
        Screen.REWARDS -> RewardsPage()
        Screen.CLOUD -> CloudPage()
        Screen.COMMUNITIES -> CommunitiesPage()
        Screen.COMMUNITY -> CommunityPage()
        Screen.CLAN -> ClanPage()
        Screen.BUGS -> BugsPage()
        Screen.BENCHMARK -> BenchmarkPage()
        Screen.CONFIGS -> ConfigsPage()
        Screen.KEYS -> KeysPage()
    }

    @Composable
    internal fun Brand(logo: Dp, text: TextUnit) {
        Image(painterResource(look.logo), null, Modifier.size(logo))
        Spacer(Modifier.size(10.dp))
        Text(
            buildAnnotatedString { append("Slash"); withStyle(SpanStyle(brush = Brush.linearGradient(look.brand))) { append("Client") } },
            fontSize = text, fontWeight = FontWeight.Bold,
        )
    }

    /** As in the launcher for a PC, in the same order: its sign, its name, where it leads. */
    @Composable
    private fun tabs(): List<Triple<String, String, () -> Unit>> = listOf(
        Triple(Icon.PROFILES, t("Profile", "Profiles")) { screen = Screen.PROFILES },
        Triple(Icon.MODS, t("Mody", "Mods")) { screen = Screen.MODS },
        Triple(Icon.SERVERS, t("Serwery", "Servers")) { screen = Screen.SERVERS },
        Triple(Icon.FRIENDS, t("Znajomi", "Friends") + (social?.state?.collectAsState()?.value?.unread?.takeIf { it > 0 }?.let { " ($it)" } ?: "")) { screen = Screen.FRIENDS },
        Triple(Icon.USER, t("Konta", "Accounts")) { screen = Screen.ACCOUNTS },
        Triple(Icon.TROPHY, t("Osiągnięcia", "Achievements")) { player = null; screen = Screen.REWARDS },
        Triple(Icon.READ, "Wiki") { screen = Screen.WIKI },
        Triple(Icon.SETTINGS, t("Ustawienia", "Settings")) { screen = Screen.SETTINGS },
    )

    private fun lit(icon: String) = when (screen) {
        Screen.PROFILES, Screen.CLOUD, Screen.CONFIGS, Screen.KEYS, Screen.WORLDS, Screen.GALLERY, Screen.STATS -> icon == Icon.PROFILES
        Screen.MODS -> icon == Icon.MODS
        Screen.ACCOUNTS, Screen.SKIN, Screen.COSMETICS -> icon == Icon.USER
        Screen.SERVERS -> icon == Icon.SERVERS
        Screen.WIKI -> icon == Icon.READ
        Screen.REWARDS -> icon == if (player == null) Icon.TROPHY else Icon.FRIENDS
        Screen.SETTINGS, Screen.LICENCES, Screen.STORAGE, Screen.BUGS, Screen.BENCHMARK -> icon == Icon.SETTINGS
        Screen.FRIENDS, Screen.CHAT, Screen.ACCOUNT, Screen.COMMUNITIES, Screen.COMMUNITY, Screen.CLAN -> icon == Icon.FRIENDS
        Screen.HOME, Screen.NEWS, Screen.CONSOLE -> false
    }

    /** Under each other in the side bar, two in a row on a phone held upright. */
    @Composable
    internal fun Tabs(inRow: Int) {
        for (row in tabs().chunked(inRow)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((icon, title, go) in row) Box(Modifier.weight(1f)) { Nav(icon, title, lit(icon), go) }
            if (row.size < inRow) Spacer(Modifier.weight(1f))
        }
    }

    @Composable
    internal fun Nav(icon: String, title: String, on: Boolean, onClick: () -> Unit) {
        val shape = RoundedCornerShape(10.dp)
        val fill = if (on) Brush.linearGradient(listOf(look.accent.copy(alpha = .18f), look.dark.copy(alpha = .06f))) else SolidColor(Shine.copy(alpha = .02f))
        Row(
            Modifier.fillMaxWidth().clip(shape).background(fill).border(1.dp, if (on) look.accent.copy(alpha = .35f) else GlassEdge, shape)
                .clickable(role = Role.Tab, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.width(22.dp), Alignment.Center) { Icon(icon, if (on) look.light else Faint) }
            // at a large scale a long name gets smaller instead of being cut or broken in two
            Text(title, fontWeight = FontWeight.Bold, color = if (on) Ink else Muted, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(10.sp, 16.sp, .5.sp))
        }
    }

    @Composable
    internal fun Title(text: String, size: TextUnit = 30.sp) =
        Text(text, style = TextStyle(brush = Brush.linearGradient(.3f to if (paper.light) Ink else Color.White, 1f to Muted), fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = size))

    /** The main button of a panel. */
    @Composable
    internal fun Primary(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(look.button)).clickable(role = Role.Button, onClick = onClick).heightIn(min = 54.dp).padding(horizontal = 24.dp),
        Alignment.Center,
    ) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White, letterSpacing = 1.sp, textAlign = TextAlign.Center) }

    @Composable
    internal fun Dialogs() {
        code?.let { c ->
            Dialog(
                t("Zaloguj się", "Sign in"),
                t("Skopiujemy kod i otworzymy stronę Microsoftu. Wklej kod, zaloguj się i wróć tutaj.", "We will copy the code and open Microsoft's page. Paste the code, sign in and come back here."),
                t("Skopiuj i otwórz", "Copy and open"), { openCode(c) }, t("Anuluj", "Cancel"), { signIn?.cancel() }, big = c.user,
            )
        }
        ask?.let { (text, yes) ->
            Dialog("Minecraft $version", text, t("Pobierz", "Download"), { ask = null; yes() }, t("Anuluj", "Cancel"), { ask = null })
        }
        report?.let { (details, log) -> ReportDialog(details, log) }
        if (crashed) {
            // for a player who is not signed in nobody asked the server for this yet
            LaunchedEffect(Unit) { withContext(Dispatchers.IO) { social?.loadFeatures() } }
            val site = !social?.state?.collectAsState()?.value?.bugs.isNullOrEmpty()
            Dialog(
                t("Gra się zamknęła", "The game closed"), cause ?: t("Coś poszło nie tak. Log pomoże nam to naprawić, nie ma w nim danych logowania.", "Something went wrong. The log helps us fix it and holds no sign-in data.") +
                    if (Mods.list(profile).any { it.on }) t(" Jeśli stało się to po dodaniu moda, wyłącz go w zakładce Mody.", " If it began after adding a mod, turn it off under Mods.") else "",
                if (site) t("Zgłoś błąd", "Report a bug") else t("Udostępnij log", "Share the log"), { crashed = false; if (site) askReport() else shareLog() }, t("Zamknij", "Close"), { crashed = false },
            )
        }
        LoginDialogs()
        summary?.let { SessionDialog(it) { summary = null } }
        message?.let { Dialog("SlashClient", it, "OK", { message = null }) }
    }

    @Composable
    internal fun Dialog(title: String, text: String, yes: String, onYes: () -> Unit, no: String? = null, onNo: () -> Unit = onYes, big: String? = null) {
        AlertDialog(
            onDismissRequest = { if (big == null) onNo() }, modifier = Modifier.border(1.dp, GlassEdge, RoundedCornerShape(16.dp)), shape = RoundedCornerShape(16.dp), containerColor = Panel,
            title = { Text(title, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (big != null) Text(big, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Gold)
                    Text(text, color = Muted)
                }
            },
            confirmButton = { TextButton(onYes) { Text(yes) } },
            dismissButton = no?.let { { TextButton(onNo) { Text(it, color = Muted) } } },
        )
    }

    @Composable
    internal fun PageTitle(title: String) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        BackRow(title)
        // what a PC shows inside one tab stays together here too
        val together = listOf(
            listOf(Screen.PROFILES to t("Profile", "Profiles"), Screen.WORLDS to t("Światy", "Worlds"), Screen.GALLERY to t("Galeria", "Gallery"), Screen.STATS to t("Statystyki", "Statistics")),
            listOf(Screen.ACCOUNTS to t("Konta", "Accounts"), Screen.SKIN to "Skin", Screen.COSMETICS to t("Kosmetyki", "Cosmetics")),
            listOf(Screen.NEWS to t("Nowości", "News"), Screen.CONSOLE to t("Konsola", "Console")),
        ).firstOrNull { all -> all.any { it.first == screen } }
        if (together != null) Chips(together, screen) { screen = it }
    }

    @Composable
    private fun BackRow(title: String) = Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = t("Wróć", "Back")) { onBackPressedDispatcher.onBackPressed() }.padding(vertical = 8.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Icon(Icon.BACK, Muted, 18.sp)
        Title(title, 28.sp)
    }

    @Composable
    internal fun Page(title: String, content: @Composable ColumnScope.() -> Unit) =
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 22.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            PageTitle(title)
            content()
        }

    @Composable
    internal fun Home(wide: Boolean) {
        val state by Install.state.collectAsState()
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(if (wide) 0.dp else 16.dp), Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                if (!wide) Column(Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 14.dp), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) { Brand(84.dp, 26.sp) }
                Row(Modifier.padding(top = if (wide) 24.dp else 6.dp, bottom = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    ProfileIcon(profile, Modifier.size(52.dp))
                    Column {
                        Title(profile.name, 28.sp)
                        if (profile.name != profile.about) Text(profile.about, color = Muted, fontWeight = FontWeight.Bold)
                        val s = state
                        val unsupported = remember(version) { Install.unsupported(version, Install.versions(this@MainActivity)) }
                        val status = when {
                            s is Install.State.Working -> if (s.note.isNotEmpty()) s.note else if (s.total == 0L) t("Przygotowanie…", "Preparing…") else t("Pobieranie: ${s.done shr 20} z ${s.total shr 20} MB", "Downloading: ${s.done shr 20} of ${s.total shr 20} MB")
                            s is Install.State.Failed -> s.message
                            starting -> t("Uruchamianie…", "Starting…")
                            !loaded -> ""
                            unsupported != null -> unsupported
                            working -> t("Launcher jeszcze coś robi…", "The launcher is still doing something…")
                            plays == null -> t("Zaloguj się kontem Microsoft, na którym masz Minecrafta.", "Sign in with the Microsoft account that owns Minecraft.")
                            ready -> t("Gotowe do gry", "Ready to play")
                            else -> t("Dotknij GRAJ, a pobierzemy to, czego brakuje.", "Tap PLAY and we will download what is missing.")
                        }
                        Text(status, color = if (s is Install.State.Failed) Bad else Muted)
                    }
                }
                UpdateItem()
                ComeBack()
                if (!wide) Tabs(2)
                // on a PC these are under Play too
                Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { Nav(Icon.NEWS, t("Nowości", "News"), false) { screen = Screen.NEWS } }
                    Box(Modifier.weight(1f)) { Nav(Icon.CONSOLE, t("Konsola", "Console"), false) { screen = Screen.CONSOLE } }
                }
            }
            PlayBar(state, wide)
        }
    }

    /** The bar at the bottom: which game, whose account, and Play. */
    @Composable
    internal fun PlayBar(state: Install.State, wide: Boolean) {
        val profiles = remember(chosen) { Profiles.visible(this@MainActivity) }
        val fields = @Composable { m: Modifier ->
            Pick(
                t("Profil", "Profile"), profile.name, m, profiles.map { p -> p.name to { choose(p) } } + (t("Nowy profil…", "New profile…") to { screen = Screen.PROFILES }),
                { i -> (if (i == null) profile else profiles.getOrNull(i))?.let { ProfileIcon(it, Modifier.size(24.dp)) } },
            )
            Pick(
                t("Konto", "Account"), plays?.label ?: t("Brak konta", "No account"), m,
                // in a profile with an account of its own that one changes
                accounts.map { a -> a.label to { if (profile.account.isEmpty()) chooseAccount(a) else chosen = Profiles.save(profile.copy(account = a.uuid)) } } + (t("Dodaj konto…", "Add an account…") to { screen = Screen.ACCOUNTS }),
                { i -> if (i == null) PlayerHead(plays, Modifier.size(24.dp)) else accounts.getOrNull(i)?.let { PlayerHead(it, Modifier.size(24.dp)) } },
            )
        }
        val play = @Composable { m: Modifier ->
            if (state is Install.State.Working) {
                Box(m.height(54.dp), Alignment.Center) {
                    LinearProgressIndicator({ if (state.total == 0L) 0f else state.done.toFloat() / state.total }, Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = look.accent, trackColor = Well, drawStopIndicator = {})
                }
            } else {
                Primary(if (loaded && plays == null) t("Zaloguj przez Microsoft", "Sign in with Microsoft") else t("GRAJ", "PLAY"), m) { play() }
            }
        }
        if (wide) Row(Modifier.fillMaxWidth().glass().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) { fields(Modifier.weight(1f)); play(Modifier.weight(1.1f)) }
        else Column(Modifier.fillMaxWidth().glass().padding(16.dp), Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { fields(Modifier.weight(1f)) }
            play(Modifier.fillMaxWidth())
        }
    }

    /** A field that opens a short list, like the ones for the profile and the account on a PC. `sign` draws a picture before the value (null) and before each option (its number); names that `mod` says yes to have our logo after them. */
    @Composable
    internal fun Pick(label: String, value: String, modifier: Modifier, options: List<Pair<String, () -> Unit>>, sign: (@Composable (Int?) -> Unit)? = null, mod: (String) -> Boolean = { false }) {
        val name = @Composable { s: String, m: Modifier, text: @Composable (Modifier) -> Unit ->
            if (!mod(s)) text(m) else Row(m, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                text(Modifier)
                SlashMark(t("z modem SlashClient", "with the SlashClient mod"), Color.White)
            }
        }
        var open by remember { mutableStateOf(false) }
        Column(modifier, Arrangement.spacedBy(6.dp)) {
            Text(label, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Box {
                Row(
                    Modifier.fillMaxWidth().glass(10.dp, Well).clickable(role = Role.DropdownList) { open = true }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    sign?.invoke(null)
                    name(value, Modifier.weight(1f)) { Text(value, it, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Icon(Icon.DOWN, Faint, 11.sp)
                }
                DropdownMenu(open, { open = false }, containerColor = Panel, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, GlassEdge)) {
                    options.forEachIndexed { i, (option, pick) -> DropdownMenuItem({ name(option, Modifier) { Text(option, it, color = if (option == value) look.light else Ink) } }, { open = false; pick() }, leadingIcon = sign?.let { { it(i) } }) }
                }
            }
        }
    }

    internal fun readAccounts() {
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) { Accounts.saved(this@MainActivity) }
            accounts = saved.all
            account = saved.chosen
        }
    }

    /** Not while the game starts, which would then start on the other account. */
    internal fun chooseAccount(a: Account) {
        if (!starting) work(null, always = true, after = ::readAccounts) { Accounts.choose(this, a.uuid) }
    }

    internal fun removeAccount(a: Account) {
        if (!starting) work(null, always = true, after = ::readAccounts) {
            Accounts.remove(this, a.uuid)
            // the chats belong to whoever signed in, not to the phone
            social?.let { if (Accounts.saved(this).all.all(Account::offline) && it.state.value.signedIn) it.signOut() }
        }
    }

    @Composable
    internal fun Card(content: @Composable ColumnScope.() -> Unit) =
        Column(Modifier.fillMaxWidth().glass().padding(18.dp), Arrangement.spacedBy(12.dp), content = content)

    @Composable
    internal fun Heading(icon: String, title: String) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, look.light, 17.sp)
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }

    @Composable
    internal fun Item(icon: String, title: String, note: String, picture: ImageBitmap? = null, onClick: () -> Unit) = Row(
        Modifier.fillMaxWidth().glass().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        if (picture != null) Image(picture, null, Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)), filterQuality = FilterQuality.None)
        else Box(Modifier.width(22.dp), Alignment.Center) { Icon(icon, look.light, 18.sp) }
        Column {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(note, color = Muted, fontSize = 13.sp)
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    internal fun <T> Choice(icon: String, title: String, note: String?, options: List<Pair<T, String>>, chosen: T, pick: (T) -> Unit) = Card {
        Heading(icon, title)
        if (note != null) Text(note, color = Muted, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, label) in options) {
                val on = value == chosen
                Text(
                    label, color = if (on) Ink else Muted, fontWeight = FontWeight.Bold,
                    modifier = Modifier.glass(24.dp, if (on) look.accent.copy(alpha = .25f) else Glass, if (on) look.accent.copy(alpha = .6f) else GlassEdge)
                        .clickable(role = Role.RadioButton) { pick(value) }.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }

    @Composable
    internal fun SettingsPage() = Page(t("Ustawienia", "Settings")) {
        val s = remember { Settings(this@MainActivity) }
        var memory by remember { mutableIntStateOf(s.memory) }
        var resolution by remember { mutableIntStateOf(s.resolution) }
        var fps by remember { mutableIntStateOf(s.fps) }
        var turn by remember { mutableIntStateOf(s.look) }
        var vibration by remember { mutableStateOf(s.vibration) }
        Item(Icon.CONTROLS, t("Sterowanie", "Controls"), t("Położenie, wygląd i działanie przycisków w grze", "Where the buttons in the game are, how they look and what they do")) { startActivity(Intent(this@MainActivity, EditorActivity::class.java)) }
        Text(t("Zmiany działają od następnego uruchomienia gry.", "Changes work from the next start of the game."), color = Muted, fontSize = 13.sp)
        Choice(Icon.FPS, t("Limit FPS", "FPS limit"), t("Niższy limit to chłodniejszy telefon i dłuższa bateria.", "A lower limit keeps the phone cooler and the battery longer."), listOf(30, 60, 90, 120).map { it to "$it" } + (260 to t("Bez limitu", "No limit")), fps) {
            // the running game writes this file itself when it ends
            if (Game.running(this@MainActivity)) message = t("Najpierw wyjdź z gry.", "Leave the game first.") else { fps = it; s.fps = it }
        }
        Choice(Icon.SCREEN, t("Rozdzielczość gry", "Game resolution"), t("Mniejsza daje więcej FPS na słabszym telefonie.", "A lower one gives more FPS on a slower phone."), listOf(100, 85, 75, 60, 50).map { it to "$it%" }, resolution) { resolution = it; s.resolution = it }
        Card {
            var heat by remember { mutableStateOf(s.heat) }
            Heading(Icon.HEAT, t("Temperatura w grze", "Temperature in the game"))
            Toggle(t("Pokazuj na górze ekranu", "Show at the top of the screen"), heat) { heat = it; s.heat = it }
            val now by androidx.compose.runtime.produceState("") { while (true) { value = withContext(Dispatchers.IO) { Heat.read(this@MainActivity).text() }; kotlinx.coroutines.delay(5_000) } }
            Text(t("Teraz: ", "Now: ") + now, color = Muted, fontSize = 13.sp)
            if (checkSelfPermission(Heat.PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED) Text(t("Temperaturę procesora i grafiki Android pokaże dopiero po zezwoleniu nadanym z komputera.", "Android shows the temperature of the processor and the graphics only after a permission given from a computer."), color = Muted, fontSize = 13.sp)
        }
        Item(Icon.BENCHMARK, "Benchmark", t("Ile FPS wyciąga ten telefon", "How many FPS this phone reaches")) { screen = Screen.BENCHMARK }
        Choice(Icon.MEMORY, t("Pamięć dla gry", "Memory for the game"), t("Zbyt duża sprawi, że Android zamknie grę w tle.", "Too much makes Android close the game in the background."), listOf(1536 to "1,5 GB", 2048 to "2 GB", 3072 to "3 GB", 4096 to "4 GB"), memory) { memory = it; s.memory = it }
        Card {
            Heading(Icon.LOOK, t("Czułość rozglądania: $turn%", "Look sensitivity: $turn%"))
            Slider(turn.toFloat(), { turn = (it / 5).toInt() * 5 }, valueRange = 30f..250f, onValueChangeFinished = { s.look = turn }, colors = SliderDefaults.colors(look.light, look.accent, inactiveTrackColor = Track))
            Toggle(t("Wibracja przycisków", "Button vibration"), vibration) { vibration = it; s.vibration = it }
        }
        LookCard(s)
        Language(s)
        Size(s)
        BugsItem()
        UpdateSettings(s)
        var downloads by remember { mutableStateOf(s.downloads) }
        Choice(Icon.DOWNLOAD, t("Limit prędkości pobierania", "Download speed limit"), t("Żeby pobieranie gry i modów nie zajmowało całego internetu w domu. Działa od razu.", "So that downloading the game and mods does not take all the internet at home. Works at once."), Limit.options.map { it to if (it == 0f) t("Bez limitu", "No limit") else java.text.NumberFormat.getInstance().format(it) + " MB/s" }, downloads) { downloads = it; s.downloads = it; Limit.set(it) }
        Item(Icon.STORAGE, t("Miejsce w telefonie", "Space on the phone"), t("Ile zajmują gra, światy i mody", "What the game, worlds and mods take")) { screen = Screen.STORAGE }
        Card {
            var notes by remember { mutableStateOf(s.chatNotes) }
            Heading(Icon.FRIENDS, t("Znajomi", "Friends"))
            Toggle(t("Powiadomienia o wiadomościach i zaproszeniach", "Notifications about messages and invitations"), notes) { notes = it; s.chatNotes = it }
        }
        Item(Icon.GUIDE, t("Kreator", "Guide"), t("Język, konto, profil i wygoda krok po kroku", "Language, account, profile and comfort step by step")) { wizard = 0 }
        Item(Icon.LICENCES, t("Licencje", "Licences"), t("Otwarte oprogramowanie, z którego korzystamy", "Open source software we use")) { screen = Screen.LICENCES }
    }

    @Composable
    internal fun Language(s: Settings) =
        Choice(Icon.LANGUAGE, t("Język launchera", "Launcher language"), t("Język gry zmienisz w opcjach Minecrafta.", "The game's language is in Minecraft's own options."), listOf("" to t("Jak w telefonie", "Same as the phone"), "pl" to "Polski", "en" to "English"), s.language) {
            // made anew like for the size below, so no text stays in the old language
            if (working) message = t("Poczekaj, aż launcher skończy.", "Wait for the launcher to finish.") else if (it != s.language) { s.language = it; language = it; recreate() }
        }

    @Composable
    internal fun Size(s: Settings) =
        Choice(Icon.SEARCH, t("Wielkość interfejsu", "Interface size"), t("Napisy i przyciski w launcherze. Gry nie zmienia.", "Text and buttons in the launcher. The game stays as it is."), listOf(72 to t("Mała", "Small"), 80 to t("Zwykła", "Normal"), 88 to t("Duża", "Large"), 100 to t("Bardzo duża", "Very large")), s.scale) {
            // the screen is made anew, which would stop what is going on
            if (working) message = t("Poczekaj, aż launcher skończy.", "Wait for the launcher to finish.") else if (it != s.scale) { s.scale = it; recreate() }
        }

    @Composable
    internal fun Animations(s: Settings) = Toggle(t("Ogranicz animacje (dla słabszych telefonów)", "Fewer animations (for slower phones)"), calm) { calm = it; s.calm = it }

    @Composable
    internal fun Toggle(title: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(on, set, colors = SwitchDefaults.colors(Color.White, look.accent, uncheckedThumbColor = Color.White, uncheckedTrackColor = Track, uncheckedBorderColor = Color.Transparent))
    }
}
