package pl.slashclient.launcher

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

class MainActivity : ComponentActivity() {
    private enum class Screen { HOME, SETTINGS, WORLDS, LICENCES }

    private var screen by mutableStateOf(Screen.HOME)
    private var account by mutableStateOf<Account?>(null)
    private var code by mutableStateOf<DeviceCode?>(null)
    private var message by mutableStateOf<String?>(null)
    private var crashed by mutableStateOf(false)
    private var ready by mutableStateOf(false)
    /** What is saved on the phone was read; before that, "sign in" could show to a player who is signed in. */
    private var loaded by mutableStateOf(false)
    private var starting by mutableStateOf(false)
    private var ask by mutableStateOf<Pair<String, () -> Unit>?>(null)
    private var version by mutableStateOf("")
    private var look by mutableStateOf(Look.USUAL)
    private var worlds by mutableStateOf<List<File>>(emptyList())
    private var signIn: Job? = null
    /** The player tapped Play and waits: the game starts by itself after the download. */
    private var playNext = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // the screen is always dark, also on a phone in light mode
        SystemBarStyle.dark(0).let { enableEdgeToEdge(it, it) }
        version = Settings(this).version
        lifecycleScope.launch(Dispatchers.IO) {
            val a = Accounts.load(this@MainActivity)
            val r = Install.ready(this@MainActivity, version)
            withContext(Dispatchers.Main) { account = a; ready = r; loaded = true }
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
                darkColorScheme(primary = look.light, secondaryContainer = look.accent, background = Back, surface = Panel, onSurface = Ink, onBackground = Ink, surfaceContainerHigh = Panel),
                typography = Typography().run { copy(bodyLarge = bodyLarge.copy(fontFamily = Outfit), bodyMedium = bodyMedium.copy(fontFamily = Outfit), labelLarge = labelLarge.copy(fontFamily = Outfit), headlineSmall = headlineSmall.copy(fontFamily = Outfit)) },
            ) { CompositionLocalProvider(LocalContentColor provides Ink) { App() } }
        }
    }

    /** Android starts the game only from an app in front, so a download that ended elsewhere waits for the player to come back. */
    private fun playIfWaiting() {
        if (!playNext || !ready || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        playNext = false
        play()
    }

    private fun dress() {
        look = if (Settings(this).seasonal) Look.of(LocalDate.now()) else Look.USUAL
    }

    private fun choose(v: String) {
        if (Install.state.value is Install.State.Working || Game.running(this)) {
            message = if (Game.running(this)) t("Najpierw wyjdź z gry.", "Leave the game first.") else t("Poczekaj na koniec pobierania.", "Wait for the download to end.")
            return
        }
        Settings(this).version = v
        Install.state.value = Install.State.Idle
        version = v
        loaded = false
        lifecycleScope.launch {
            ready = withContext(Dispatchers.IO) { Install.ready(this@MainActivity, v) }
            loaded = true
        }
    }

    override fun onResume() {
        super.onResume()
        dress()
        playIfWaiting()
        // Android writes down how the game ended a moment after this screen is back
        lifecycleScope.launch {
            repeat(4) {
                when (Game.lastEnd(this@MainActivity)) {
                    Game.End.CRASH -> crashed = true
                    Game.End.SYSTEM -> message = t("Android zamknął grę w tle, żeby odzyskać pamięć.", "Android closed the game in the background to get memory back.")
                    null -> {}
                }
                delay(1000)
            }
        }
    }

    // ---- actions

    private fun signIn() {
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
            } catch (e: Problem) {
                message = e.message
            } catch (e: IOException) {
                message = t("Brak połączenia z internetem.", "No internet connection.")
            } finally {
                code = null
            }
        }
    }

    private fun openCode(c: DeviceCode) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", c.user))
        open(c.page)
    }

    private fun open(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: android.content.ActivityNotFoundException) {
        message = t("Nie ma przeglądarki. Otwórz na innym urządzeniu: $url", "There is no browser. Open this on another device: $url")
    }

    private fun play() {
        if (Game.running(this)) return startActivity(Intent(this, GameActivity::class.java))
        if (starting || !loaded) return
        if (account == null) return signIn()
        if (!ready) return askDownload()
        starting = true
        lifecycleScope.launch {
            try {
                account = withContext(Dispatchers.IO) { Accounts.fresh(this@MainActivity) }
                startActivity(Intent(this@MainActivity, GameActivity::class.java))
            } catch (e: Problem) {
                message = e.message
            } finally {
                starting = false
            }
        }
    }

    private fun askDownload() {
        lifecycleScope.launch {
            val (left, lacks) = withContext(Dispatchers.IO) {
                Install.missing(this@MainActivity, version).sumOf { it.size } to Game.lacks()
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
                if (left > 0 && metered) t("Nie masz teraz Wi-Fi, to zużyje pakiet danych.", "You are not on Wi-Fi, this will use mobile data.") else null,
                if (lacks.isNotEmpty()) t("Ten telefon prawdopodobnie nie uruchomi Minecrafta $version (brakuje: $lacks).", "This phone probably cannot run Minecraft $version (missing: $lacks).") else null,
            )
            if (notes.isEmpty()) start() else ask = notes.joinToString("\n\n") to start
        }
    }

    private fun shareLog() {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { Game.log(this@MainActivity).let { if (it.exists()) Game.clean(it.readText()).takeLast(120_000) else "" } }
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
        }
    }

    private fun worldWork(done: String, work: () -> Unit) {
        if (Game.running(this)) {
            message = t("Najpierw wyjdź z gry.", "Leave the game first.")
            return
        }
        lifecycleScope.launch {
            message = try {
                withContext(Dispatchers.IO) { work() }
                done
            } catch (e: Problem) {
                e.message
            } catch (e: Exception) {
                android.util.Log.w("SlashClient", "world", e)
                t("Nie udało się: ${e.message}", "It did not work: ${e.message}")
            }
            worlds = withContext(Dispatchers.IO) { Worlds.list(this@MainActivity) }
        }
    }

    // ---- screens

    @Composable
    private fun App() = BoxWithConstraints(Modifier.fillMaxSize()) {
        // held sideways or on a tablet: the side bar, as on a PC
        val wide = maxWidth > 700.dp
        Sky(look)
        Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.TopCenter) {
            if (wide) {
                Row(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.width(220.dp).fillMaxHeight().glass().verticalScroll(rememberScrollState()).padding(14.dp), Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.Center, Alignment.CenterVertically) { Brand(40.dp, 20.sp) }
                        Nav(Icon.PLAY, t("Graj", "Play"), screen == Screen.HOME) { screen = Screen.HOME }
                        Tabs()
                    }
                    Box(Modifier.weight(1f).fillMaxHeight(), Alignment.TopCenter) { Current(true) }
                }
            } else {
                Current(false)
            }
            if (look == Look.CHRISTMAS) Lights(Modifier.fillMaxWidth().height(28.dp))
        }
        BackHandler(screen != Screen.HOME) { back() }
        Dialogs()
    }

    private fun back() {
        screen = if (screen == Screen.LICENCES) Screen.SETTINGS else Screen.HOME
    }

    @Composable
    private fun Current(wide: Boolean) = when (screen) {
        Screen.HOME -> Home(wide)
        Screen.SETTINGS -> SettingsPage()
        Screen.WORLDS -> WorldsPage()
        Screen.LICENCES -> Licences()
    }

    @Composable
    private fun Brand(logo: Dp, text: TextUnit) {
        Image(painterResource(look.logo), null, Modifier.size(logo))
        Spacer(Modifier.size(10.dp))
        Text(
            buildAnnotatedString { append("Slash"); withStyle(SpanStyle(brush = Brush.linearGradient(look.brand))) { append("Client") } },
            fontSize = text, fontWeight = FontWeight.Bold,
        )
    }

    @Composable
    private fun Tabs() {
        Nav(Icon.WORLDS, t("Światy", "Worlds"), screen == Screen.WORLDS) { screen = Screen.WORLDS }
        Nav(Icon.CONTROLS, t("Sterowanie", "Controls"), false) { startActivity(Intent(this@MainActivity, EditorActivity::class.java)) }
        Nav(Icon.FRIENDS, t("Znajomi", "Friends"), false) { open("https://slashclient.pl/app/") }
        Nav(Icon.SETTINGS, t("Ustawienia", "Settings"), screen == Screen.SETTINGS || screen == Screen.LICENCES) { screen = Screen.SETTINGS }
    }

    @Composable
    private fun Nav(icon: String, title: String, on: Boolean, onClick: () -> Unit) {
        val shape = RoundedCornerShape(10.dp)
        val fill = if (on) Brush.linearGradient(listOf(look.accent.copy(alpha = .18f), look.dark.copy(alpha = .06f))) else SolidColor(Color.White.copy(alpha = .02f))
        Row(
            Modifier.fillMaxWidth().clip(shape).background(fill).border(1.dp, if (on) look.accent.copy(alpha = .35f) else GlassEdge, shape)
                .clickable(role = Role.Tab, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.width(22.dp), Alignment.Center) { Icon(icon, if (on) look.light else Faint) }
            Text(title, fontWeight = FontWeight.Bold, color = if (on) Ink else Muted)
        }
    }

    @Composable
    private fun Title(text: String, size: TextUnit = 30.sp) =
        Text(text, style = TextStyle(brush = Brush.linearGradient(.3f to Color.White, 1f to Muted), fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = size))

    /** The main button of a panel. */
    @Composable
    private fun Primary(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(look.button)).clickable(role = Role.Button, onClick = onClick).heightIn(min = 54.dp).padding(horizontal = 24.dp),
        Alignment.Center,
    ) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White, letterSpacing = 1.sp, textAlign = TextAlign.Center) }

    @Composable
    private fun Dialogs() {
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
        if (crashed) {
            Dialog(
                t("Gra się zamknęła", "The game closed"), t("Coś poszło nie tak. Log pomoże nam to naprawić, nie ma w nim danych logowania.", "Something went wrong. The log helps us fix it and holds no sign-in data."),
                t("Udostępnij log", "Share the log"), { crashed = false; shareLog() }, t("Zamknij", "Close"), { crashed = false },
            )
        }
        message?.let { Dialog("SlashClient", it, "OK", { message = null }) }
    }

    @Composable
    private fun Dialog(title: String, text: String, yes: String, onYes: () -> Unit, no: String? = null, onNo: () -> Unit = onYes, big: String? = null) {
        AlertDialog(
            onDismissRequest = { if (big == null) onNo() }, modifier = Modifier.border(1.dp, GlassEdge, RoundedCornerShape(16.dp)), shape = RoundedCornerShape(16.dp), containerColor = Panel,
            title = { Text(title, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (big != null) Text(big, fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Gold)
                    Text(text, color = Muted)
                }
            },
            confirmButton = { TextButton(onYes) { Text(yes) } },
            dismissButton = no?.let { { TextButton(onNo) { Text(it, color = Muted) } } },
        )
    }

    @Composable
    private fun PageTitle(title: String) = Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = t("Wróć", "Back")) { back() }.padding(vertical = 8.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Icon(Icon.BACK, Muted, 18.sp)
        Title(title, 28.sp)
    }

    @Composable
    private fun Page(title: String, content: @Composable ColumnScope.() -> Unit) =
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 22.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            PageTitle(title)
            content()
        }

    @Composable
    private fun Home(wide: Boolean) {
        val state by Install.state.collectAsState()
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(if (wide) 0.dp else 16.dp), Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                if (!wide) Column(Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 14.dp), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) { Brand(84.dp, 26.sp) }
                Row(Modifier.padding(top = if (wide) 24.dp else 6.dp, bottom = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.grass), null, Modifier.size(52.dp))
                    Column {
                        Title("Minecraft $version", 28.sp)
                        val s = state
                        val status = when {
                            s is Install.State.Working -> if (s.total == 0L) t("Przygotowanie…", "Preparing…") else t("Pobieranie: ${s.done shr 20} z ${s.total shr 20} MB", "Downloading: ${s.done shr 20} of ${s.total shr 20} MB")
                            s is Install.State.Failed -> s.message
                            starting -> t("Uruchamianie…", "Starting…")
                            !loaded -> ""
                            account == null -> t("Zaloguj się kontem Microsoft, na którym masz Minecrafta.", "Sign in with the Microsoft account that owns Minecraft.")
                            ready -> t("Gotowe do gry", "Ready to play")
                            else -> t("Dotknij GRAJ, a pobierzemy to, czego brakuje.", "Tap PLAY and we will download what is missing.")
                        }
                        Text(status, color = if (s is Install.State.Failed) Bad else Muted)
                    }
                }
                if (!wide) Tabs()
            }
            PlayBar(state, wide)
        }
    }

    /** The bar at the bottom: which game, whose account, and Play. */
    @Composable
    private fun PlayBar(state: Install.State, wide: Boolean) {
        val versions = remember { Install.versions(this@MainActivity) }
        val fields = @Composable { m: Modifier ->
            Pick(t("Wersja", "Version"), "Minecraft $version", m, versions.map { v -> "Minecraft $v" to { choose(v) } })
            Pick(
                t("Konto", "Account"), account?.name ?: t("Brak konta", "No account"), m,
                listOf(if (account == null) t("Zaloguj się", "Sign in") to { signIn() } else t("Wyloguj się", "Sign out") to { signOut() }),
            )
        }
        val play = @Composable { m: Modifier ->
            if (state is Install.State.Working) {
                Box(m.height(54.dp), Alignment.Center) {
                    LinearProgressIndicator({ if (state.total == 0L) 0f else state.done.toFloat() / state.total }, Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = look.accent, trackColor = Well, drawStopIndicator = {})
                }
            } else {
                Primary(if (loaded && account == null) t("Zaloguj przez Microsoft", "Sign in with Microsoft") else t("GRAJ", "PLAY"), m) { play() }
            }
        }
        if (wide) Row(Modifier.fillMaxWidth().glass().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) { fields(Modifier.weight(1f)); play(Modifier.weight(1.1f)) }
        else Column(Modifier.fillMaxWidth().glass().padding(16.dp), Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { fields(Modifier.weight(1f)) }
            play(Modifier.fillMaxWidth())
        }
    }

    /** A field that opens a short list, like the ones for the profile and the account on a PC. */
    @Composable
    private fun Pick(label: String, value: String, modifier: Modifier, options: List<Pair<String, () -> Unit>>) {
        var open by remember { mutableStateOf(false) }
        Column(modifier, Arrangement.spacedBy(6.dp)) {
            Text(label, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Box {
                Row(
                    Modifier.fillMaxWidth().glass(10.dp, Well).clickable(role = Role.DropdownList) { open = true }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    Text(value, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icon.DOWN, Faint, 11.sp)
                }
                DropdownMenu(open, { open = false }, containerColor = Panel, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, GlassEdge)) {
                    for ((name, pick) in options) DropdownMenuItem({ Text(name, color = if (name == value) look.light else Ink) }, { open = false; pick() })
                }
            }
        }
    }

    private fun signOut() {
        Accounts.signOut(this)
        account = null
        screen = Screen.HOME
    }

    @Composable
    private fun Card(content: @Composable ColumnScope.() -> Unit) =
        Column(Modifier.fillMaxWidth().glass().padding(18.dp), Arrangement.spacedBy(12.dp), content = content)

    @Composable
    private fun Heading(icon: String, title: String) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, look.light, 17.sp)
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }

    @Composable
    private fun Item(icon: String, title: String, note: String, onClick: () -> Unit) = Row(
        Modifier.fillMaxWidth().glass().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.width(22.dp), Alignment.Center) { Icon(icon, look.light, 18.sp) }
        Column {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(note, color = Muted, fontSize = 13.sp)
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun <T> Choice(icon: String, title: String, note: String?, options: List<Pair<T, String>>, chosen: T, pick: (T) -> Unit) = Card {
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
    private fun SettingsPage() = Page(t("Ustawienia", "Settings")) {
        val s = remember { Settings(this@MainActivity) }
        var memory by remember { mutableIntStateOf(s.memory) }
        var resolution by remember { mutableIntStateOf(s.resolution) }
        var fps by remember { mutableIntStateOf(s.fps) }
        var turn by remember { mutableIntStateOf(s.look) }
        var seasonal by remember { mutableStateOf(s.seasonal) }
        var vibration by remember { mutableStateOf(s.vibration) }
        Text(t("Zmiany działają od następnego uruchomienia gry.", "Changes work from the next start of the game."), color = Muted, fontSize = 13.sp)
        Choice(Icon.FPS, t("Limit FPS", "FPS limit"), t("Niższy limit to chłodniejszy telefon i dłuższa bateria.", "A lower limit keeps the phone cooler and the battery longer."), listOf(30, 60, 90, 120).map { it to "$it" } + (260 to t("Bez limitu", "No limit")), fps) {
            // the running game writes this file itself when it ends
            if (Game.running(this@MainActivity)) message = t("Najpierw wyjdź z gry.", "Leave the game first.") else { fps = it; s.fps = it }
        }
        Choice(Icon.SCREEN, t("Rozdzielczość gry", "Game resolution"), t("Mniejsza daje więcej FPS na słabszym telefonie.", "A lower one gives more FPS on a slower phone."), listOf(100, 85, 75, 60, 50).map { it to "$it%" }, resolution) { resolution = it; s.resolution = it }
        Choice(Icon.MEMORY, t("Pamięć dla gry", "Memory for the game"), t("Zbyt duża sprawi, że Android zamknie grę w tle.", "Too much makes Android close the game in the background."), listOf(1536 to "1,5 GB", 2048 to "2 GB", 3072 to "3 GB", 4096 to "4 GB"), memory) { memory = it; s.memory = it }
        Card {
            Heading(Icon.LOOK, t("Czułość rozglądania: $turn%", "Look sensitivity: $turn%"))
            Slider(turn.toFloat(), { turn = (it / 5).toInt() * 5 }, valueRange = 30f..250f, onValueChangeFinished = { s.look = turn }, colors = SliderDefaults.colors(look.light, look.accent, inactiveTrackColor = Color.White.copy(alpha = .1f)))
            Toggle(t("Wibracja przycisków", "Button vibration"), vibration) { vibration = it; s.vibration = it }
        }
        Card {
            Heading(Icon.PALETTE, t("Wygląd", "Look"))
            Toggle(t("Wygląd sezonowy, np. na święta", "Seasonal look, like at Christmas"), seasonal) { seasonal = it; s.seasonal = it; dress() }
        }
        Item(Icon.SHARE, t("Udostępnij log gry", "Share the game's log"), t("Gdy coś nie działa. Bez danych logowania.", "When something does not work. Without sign-in data.")) { shareLog() }
        Item(Icon.LICENCES, t("Licencje", "Licences"), t("Otwarte oprogramowanie, z którego korzystamy", "Open source software we use")) { screen = Screen.LICENCES }
        if (account != null) Item(Icon.SIGN_OUT, t("Wyloguj się", "Sign out"), t("Światy i ustawienia zostają na telefonie", "Worlds and settings stay on the phone")) { signOut() }
    }

    @Composable
    private fun Toggle(title: String, on: Boolean, set: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(on, set, colors = SwitchDefaults.colors(Color.White, look.accent, uncheckedThumbColor = Color.White, uncheckedTrackColor = Color.White.copy(alpha = .1f), uncheckedBorderColor = Color.Transparent))
    }

    @Composable
    private fun WorldsPage() = Page(t("Światy", "Worlds")) {
        var chosen by remember { mutableStateOf<File?>(null) }
        LaunchedEffect(Unit) { worlds = withContext(Dispatchers.IO) { Worlds.list(this@MainActivity) } }
        val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            val w = chosen
            if (uri != null && w != null) worldWork(t("Świat zapisany.", "World saved.")) { contentResolver.openOutputStream(uri, "wt")!!.use { Worlds.export(w, it) } }
        }
        val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) worldWork(t("Świat dodany.", "World added.")) { Worlds.import(Worlds.dir(this@MainActivity)) { contentResolver.openInputStream(uri)!! } }
        }
        Text(t("Światy z Minecrafta $version. Każda wersja gry ma osobne.", "Worlds of Minecraft $version. Every game version has its own."), color = Muted, fontSize = 13.sp)
        Item(Icon.IMPORT, t("Wczytaj świat z pliku ZIP", "Add a world from a ZIP file"), t("Nie nadpisze światów, które już masz", "Never writes over the worlds you have")) { load.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }
        for (w in worlds) Item(Icon.WORLDS, w.name, t("Dotknij, żeby zapisać do pliku", "Tap to save to a file")) { chosen = w; save.launch("${w.name}.zip") }
        if (worlds.isEmpty()) Text(t("Nie masz jeszcze żadnego świata.", "You have no worlds yet."), color = Muted)
    }

    @Composable
    private fun Licences() {
        val lines = remember { assets.open("licenses.txt").bufferedReader().readLines() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 22.dp)) {
            item { PageTitle(t("Licencje", "Licences")) }
            items(lines) { Text(it, color = Muted, style = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace)) }
        }
    }
}
