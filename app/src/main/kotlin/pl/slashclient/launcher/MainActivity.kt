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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Back = Color(0xFF0A0D14)
private val Panel = Color(0xFF111622)
private val Accent = Color(0xFF3B82F6)
private val Gold = Color(0xFFFACC15)
private val Ink = Color(0xFFF3F4F6)
private val Muted = Color(0xFF9CA3AF)
private val Outfit = FontFamily(Font(R.font.outfit_medium, FontWeight.Medium), Font(R.font.outfit_bold, FontWeight.Bold))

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
    private var worlds by mutableStateOf<List<File>>(emptyList())
    private var signIn: Job? = null
    /** The player tapped Play and waits: the game starts by itself after the download. */
    private var playNext = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // the screen is always dark, also on a phone in light mode
        SystemBarStyle.dark(0).let { enableEdgeToEdge(it, it) }
        lifecycleScope.launch(Dispatchers.IO) {
            val a = Accounts.load(this@MainActivity)
            val r = Install.ready(this@MainActivity)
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
                darkColorScheme(primary = Accent, background = Back, surface = Panel, onSurface = Ink, onBackground = Ink, surfaceContainerHigh = Panel),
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

    override fun onResume() {
        super.onResume()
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
                Install.missing(Install.gameDir(this@MainActivity), Install.files(this@MainActivity)).sumOf { it.size } to Game.lacks()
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
                if (lacks.isNotEmpty()) t("Ten telefon prawdopodobnie nie uruchomi Minecrafta 26.3 (brakuje: $lacks).", "This phone probably cannot run Minecraft 26.3 (missing: $lacks).") else null,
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
    private fun App() {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF101A33), Back)))) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.TopCenter) {
                when (screen) {
                    Screen.HOME -> Home()
                    Screen.SETTINGS -> SettingsPage()
                    Screen.WORLDS -> WorldsPage()
                    Screen.LICENCES -> Licences()
                }
            }
        }
        BackHandler(screen != Screen.HOME) { screen = if (screen == Screen.LICENCES) Screen.SETTINGS else Screen.HOME }
        code?.let { c ->
            Dialog(
                t("Zaloguj się", "Sign in"),
                t("Skopiujemy kod i otworzymy stronę Microsoftu. Wklej kod, zaloguj się i wróć tutaj.", "We will copy the code and open Microsoft's page. Paste the code, sign in and come back here."),
                t("Skopiuj i otwórz", "Copy and open"), { openCode(c) }, t("Anuluj", "Cancel"), { signIn?.cancel() }, big = c.user,
            )
        }
        ask?.let { (text, yes) ->
            Dialog("Minecraft 26.3", text, t("Pobierz", "Download"), { ask = null; yes() }, t("Anuluj", "Cancel"), { ask = null })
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
            onDismissRequest = { if (big == null) onNo() }, containerColor = Panel,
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
    private fun Page(title: String, content: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { screen = if (screen == Screen.LICENCES) Screen.SETTINGS else Screen.HOME }.padding(vertical = 8.dp)) {
                Text("‹  $title", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            content()
        }
    }

    @Composable
    private fun Home() {
        val state by Install.state.collectAsState()
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(buildAnnotatedString { append("Slash"); withStyle(SpanStyle(color = Gold)) { append("Client") } }, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                account?.let { Text(it.name, color = Muted) }
            }
            Spacer(Modifier.height(12.dp))
            Card {
                Text("Minecraft 26.3", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                val s = state
                val status = when {
                    s is Install.State.Working -> if (s.total == 0L) t("Przygotowanie…", "Preparing…") else t("Pobieranie: ${s.done shr 20} z ${s.total shr 20} MB", "Downloading: ${s.done shr 20} of ${s.total shr 20} MB")
                    s is Install.State.Failed -> s.message
                    starting -> t("Uruchamianie…", "Starting…")
                    !loaded -> ""
                    account == null -> t("Zaloguj się kontem Microsoft, na którym masz Minecrafta.", "Sign in with the Microsoft account that owns Minecraft.")
                    ready -> t("Gotowe do gry", "Ready to play")
                    else -> t("Pierwsze uruchomienie pobierze grę.", "The first start downloads the game.")
                }
                Text(status, color = if (s is Install.State.Failed) Color(0xFFFCA5A5) else Muted)
                if (s is Install.State.Working) {
                    LinearProgressIndicator({ if (s.total == 0L) 0f else s.done.toFloat() / s.total }, Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = Accent, trackColor = Back, drawStopIndicator = {})
                } else {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Brush.horizontalGradient(listOf(Color(0xFF1E6FF5), Color(0xFF1D4ED8))))
                            .clickable(role = Role.Button) { play() }.padding(18.dp),
                        Alignment.Center,
                    ) { Text(if (loaded && account == null) t("Zaloguj przez Microsoft", "Sign in with Microsoft") else t("GRAJ", "PLAY"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                }
            }
            Item(t("Znajomi i czat", "Friends and chat"), t("Otwiera slashclient.pl w przeglądarce", "Opens slashclient.pl in the browser")) { open("https://slashclient.pl/app/") }
            Item(t("Sterowanie", "Controls"), t("Przesuń i zmień przyciski na ekranie", "Move and change the on-screen buttons")) { startActivity(Intent(this@MainActivity, EditorActivity::class.java)) }
            Item(t("Światy", "Worlds"), t("Zapisz świat do pliku albo wczytaj z komputera", "Save a world to a file or bring one from a PC")) { screen = Screen.WORLDS }
            Item(t("Ustawienia", "Settings"), t("Pamięć, rozdzielczość, limit FPS", "Memory, resolution, FPS limit")) { screen = Screen.SETTINGS }
        }
    }

    @Composable
    private fun Card(content: @Composable ColumnScope.() -> Unit) =
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).padding(18.dp), Arrangement.spacedBy(12.dp), content = content)

    @Composable
    private fun Item(title: String, note: String, onClick: () -> Unit) =
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text(title, fontSize = 17.sp)
            Text(note, color = Muted, fontSize = 13.sp)
        }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun <T> Choice(title: String, note: String?, options: List<Pair<T, String>>, chosen: T, pick: (T) -> Unit) = Card {
        Text(title)
        if (note != null) Text(note, color = Muted, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, label) in options) {
                Text(
                    label, color = if (value == chosen) Color.White else Muted,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (value == chosen) Accent else Back).clickable(role = Role.RadioButton) { pick(value) }.padding(horizontal = 16.dp, vertical = 12.dp),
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
        var look by remember { mutableIntStateOf(s.look) }
        var vibration by remember { mutableStateOf(s.vibration) }
        Text(t("Zmiany działają od następnego uruchomienia gry.", "Changes work from the next start of the game."), color = Muted, fontSize = 13.sp)
        Choice(t("Limit FPS", "FPS limit"), t("Niższy limit to chłodniejszy telefon i dłuższa bateria.", "A lower limit keeps the phone cooler and the battery longer."), listOf(30, 60, 90, 120).map { it to "$it" } + (260 to t("Bez limitu", "No limit")), fps) {
            // the running game writes this file itself when it ends
            if (Game.running(this@MainActivity)) message = t("Najpierw wyjdź z gry.", "Leave the game first.") else { fps = it; s.fps = it }
        }
        Choice(t("Rozdzielczość gry", "Game resolution"), t("Mniejsza daje więcej FPS na słabszym telefonie.", "A lower one gives more FPS on a slower phone."), listOf(100, 85, 75, 60, 50).map { it to "$it%" }, resolution) { resolution = it; s.resolution = it }
        Choice(t("Pamięć dla gry", "Memory for the game"), t("Zbyt duża sprawi, że Android zamknie grę w tle.", "Too much makes Android close the game in the background."), listOf(1536 to "1,5 GB", 2048 to "2 GB", 3072 to "3 GB", 4096 to "4 GB"), memory) { memory = it; s.memory = it }
        Card {
            Text(t("Czułość rozglądania: $look%", "Look sensitivity: $look%"))
            Slider(look.toFloat(), { look = (it / 5).toInt() * 5 }, valueRange = 30f..250f, onValueChangeFinished = { s.look = look })
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(t("Wibracja przycisków", "Button vibration"))
                Switch(vibration, { vibration = it; s.vibration = it })
            }
        }
        Item(t("Udostępnij log gry", "Share the game's log"), t("Gdy coś nie działa. Bez danych logowania.", "When something does not work. Without sign-in data.")) { shareLog() }
        Item(t("Licencje", "Licences"), t("Otwarte oprogramowanie, z którego korzystamy", "Open source software we use")) { screen = Screen.LICENCES }
        if (account != null) Item(t("Wyloguj się", "Sign out"), t("Światy i ustawienia zostają na telefonie", "Worlds and settings stay on the phone")) { Accounts.signOut(this@MainActivity); account = null; screen = Screen.HOME }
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
        Item(t("Wczytaj świat z pliku ZIP", "Add a world from a ZIP file"), t("Nie nadpisze światów, które już masz", "Never writes over the worlds you have")) { load.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }
        for (w in worlds) Item(w.name, t("Dotknij, żeby zapisać do pliku", "Tap to save to a file")) { chosen = w; save.launch("${w.name}.zip") }
        if (worlds.isEmpty()) Text(t("Nie masz jeszcze żadnego świata.", "You have no worlds yet."), color = Muted)
    }

    @Composable
    private fun Licences() {
        val lines = remember { assets.open("licenses.txt").bufferedReader().readLines() }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            item { Text("‹  " + t("Licencje", "Licences"), Modifier.fillMaxWidth().clickable(role = Role.Button) { screen = Screen.SETTINGS }.padding(vertical = 20.dp), fontSize = 24.sp, fontWeight = FontWeight.Bold) }
            items(lines) { Text(it, color = Muted, style = TextStyle(fontSize = 11.sp, fontFamily = FontFamily.Monospace)) }
        }
    }
}
