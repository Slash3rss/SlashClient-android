package pl.slashclient.launcher

import android.content.Intent
import android.app.ActivityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---- what a profile can be, for the wizards and for its editor

private fun kinds() = listOf(
    Triple("", t("Fabric + mod SlashClient (polecane)", "Fabric + the SlashClient mod (recommended)"), t("Mody, HUD, kosmetyki i znajomi w grze", "Mods, HUD, cosmetics and friends in the game")),
    Triple(Profile.NO_HUD, t("Fabric bez moda SlashClient", "Fabric without the SlashClient mod"), t("Tylko mody, które dodasz", "Only the mods you add")),
    Triple(Loader.NEOFORGE.kind, "NeoForge", t("Mody dla NeoForge", "Mods for NeoForge")),
    Triple(Loader.FORGE.kind, "Forge", t("Mody dla Forge", "Mods for Forge")),
    Triple(Loader.QUILT.kind, "Quilt", t("Mody dla Quilta i Fabrica, razem z modem SlashClient", "Mods for Quilt and Fabric, with the SlashClient mod")),
    Triple(Profile.PLAIN, t("Czysta gra (vanilla)", "The plain game (vanilla)"), t("Minecraft bez żadnych dodatków", "Minecraft with nothing added")),
)

/** Those that can be there for a version. Our mod is on NeoForge and Forge only in some, so the note there says how it is in this one. */
private fun MainActivity.kinds(version: String) = kinds().filter { it.first == Profile.PLAIN || Loader.of(it.first).may(version) }.map {
    val loader = Loader.of(it.first)
    if (!loader.installer) return@map it
    val builds = Install.builds(this, loader)
    val ours = builds.keys
    it.copy(third = it.third + if (Install.buildFor(version, builds) != null) t(", razem z modem SlashClient", ", with the SlashClient mod")
    else t(", bez moda SlashClient", ", without the SlashClient mod") + if (ours.isEmpty()) "" else t(" (jest na: ${ours.joinToString()})", " (it is there for: ${ours.joinToString()})"))
}

/** The choice Fabric has as a kind of its own. */
@Composable
private fun MainActivity.OurMod(kind: String, version: String, on: Boolean, set: (Boolean) -> Unit) {
    val loader = Loader.of(kind)
    if (kind == Profile.PLAIN || loader == Loader.FABRIC || !remember(kind, version) { Install.hasHud(this, version, loader) }) return
    Toggle(t("Mod SlashClient w grze", "The SlashClient mod in the game"), on, set)
}

/** Tells when the chosen loader has nothing for this version yet. */
@Composable
private fun LoaderNote(kind: String, version: String) {
    val loader = Loader.of(kind)
    if (loader == Loader.FABRIC) return
    val note by produceState("", kind, version) {
        value = ""
        value = withContext(Dispatchers.IO) { try { if (Loaders.newest(loader, version) == null) Loaders.none(loader, version).message!! else "" } catch (e: java.io.IOException) { "" } }
    }
    if (note.isNotEmpty()) Text(note, color = Bad, fontSize = 13.sp)
    else if (loader.installer) Text(t("Pierwsze uruchomienie trwa kilka minut dłużej, bo ${loader.title} przygotowuje swoją grę.", "The first start takes a few minutes longer, because ${loader.title} prepares its own game."), color = Muted, fontSize = 13.sp)
}

private fun modes() = listOf(
    Triple("", t("Wyłączony", "Off"), t("Gra z Twoimi ustawieniami grafiki.", "The game with your own graphics settings.")),
    Triple("light", t("Lekki", "Light"), t("Zasięg widzenia 8, szybka grafika, mniej cząsteczek, bez cieni postaci.", "Render distance 8, fast graphics, fewer particles, no entity shadows.")),
    Triple("lighter", t("Bardzo lekki", "Very light"), t("Zasięg widzenia 6, bez chmur i cieni, mało cząsteczek, limit 60 FPS, najwyżej 2 GB pamięci.", "Render distance 6, no clouds or shadows, few particles, a limit of 60 FPS, 2 GB of memory at most.")),
)

/** One of a few, each with a sentence about it. */
@Composable
private fun MainActivity.Tiles(options: List<Triple<String, String, String>>, chosen: String, pick: (String) -> Unit) {
    for ((value, title, note) in options) {
        val on = value == chosen
        Column(
            Modifier.fillMaxWidth().glass(10.dp, if (on) look.accent.copy(alpha = .2f) else Well, if (on) look.accent.copy(alpha = .6f) else GlassEdge)
                .clickable(role = Role.RadioButton) { pick(value) }.semantics { selected = on }.padding(horizontal = 14.dp, vertical = 11.dp),
        ) {
            Text(title, fontWeight = FontWeight.Bold, color = if (on) Ink else Muted)
            Text(note, color = Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)

@Composable
internal fun MainActivity.Memory(chosen: Int, pick: (Int) -> Unit) {
    Label(t("Pamięć dla gry", "Memory for the game"))
    Chips(listOf(0 to t("Jak w ustawieniach", "As in settings"), 1536 to "1,5 GB", 2048 to "2 GB", 3072 to "3 GB", 4096 to "4 GB"), chosen, pick)
}

// ---- a new profile, step by step

/** A profile before it is made. */
internal class Draft(version: String, weak: String) {
    var version by mutableStateOf(version)
    var kind by mutableStateOf("")
    var hud by mutableStateOf(true)
    var weak by mutableStateOf(weak)
    var faster by mutableStateOf(true)
    var memory by mutableIntStateOf(0)
    var name by mutableStateOf<String?>(null)
    val plain get() = Mojang.plain(kind, version)
    val usual get() = "Minecraft $version"
}

internal fun MainActivity.draft() = Draft(
    Install.own(this).first(), Weak.fitting(ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem),
)

@Composable
private fun MainActivity.GameStep(d: Draft, versions: List<String>) {
    Versions(versions, d.version) { v -> d.version = v; if (kinds(v).none { it.first == d.kind }) d.kind = if (Loader.FABRIC.may(v)) "" else Profile.PLAIN }
    if (!Mojang.modless(d.version)) {
        Label(t("Rodzaj gry", "Kind of game"))
        Tiles(kinds(d.version), d.kind) { d.kind = it }
        LoaderNote(d.kind, d.version)
        OurMod(d.kind, d.version, d.hud) { d.hud = it }
    }
}

@Composable
private fun MainActivity.RunStep(d: Draft) {
    if (!d.plain) {
        Toggle(t("Mody poprawiające wydajność", "Mods that make the game faster"), d.faster) { d.faster = it }
        Text(t("Sodium, FerriteCore i podobne. Pobiorą się z Modrinth.", "Sodium, FerriteCore and the like, downloaded from Modrinth."), color = Muted, fontSize = 13.sp)
    }
    Label(t("Tryb dla słabszych telefonów", "Mode for slower phones"))
    Tiles(modes(), d.weak) { d.weak = it }
    Memory(d.memory) { d.memory = it }
}

/** Makes the profile (or fills `into`, one nobody played yet) and chooses it; its mods come after that. */
private fun MainActivity.make(d: Draft, into: Profile? = null) {
    val p = Profiles.save((into ?: Profiles.create(filesDir, "", d.version)).copy(version = d.version, name = d.name?.trim().orEmpty().ifEmpty { d.usual }, kind = d.kind, weak = d.weak, memory = d.memory, noHud = !d.hud))
    choose(p)
    if (d.faster && !d.plain) work(null) {
        try {
            Mods.installFaster(cacheDir, p)
        } catch (e: java.io.IOException) {
            android.util.Log.i("SlashClient", "faster mods: $e")
            throw Problem(t("Profil jest gotowy, ale mody wydajności się nie pobrały. Dodasz je w zakładce Profile, w edycji tego profilu.", "The profile is ready, but the mods that make it faster did not download. You can add them under Profiles, where you change this profile."))
        }
    }
}

@Composable
private fun MainActivity.Steps(names: List<String>, now: Int, to: (Int) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    names.forEachIndexed { i, name ->
        Box(Modifier.weight(1f).clip(RoundedCornerShape(3.dp)).clickable(enabled = i < now, role = Role.Button, onClickLabel = name) { to(i) }.padding(vertical = 8.dp)) {
            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(if (i <= now) look.accent else Well))
        }
    }
}

/** "New profile" as on a PC: the game, how it runs, its name. */
@Composable
internal fun MainActivity.NewProfile(versions: List<String>) = Card {
    var step by remember { mutableIntStateOf(-1) }
    val d = remember(step == -1) { draft() }
    if (step == -1) {
        Heading(Icon.ADD, t("Nowy profil", "New profile"))
        Primary(t("Utwórz profil", "Make a profile"), Modifier.fillMaxWidth()) { step = 0 }
        return@Card
    }
    val names = listOf(t("Gra", "Game"), t("Wydajność", "Performance"), t("Nazwa", "Name"))
    Heading(Icon.ADD, t("Nowy profil: ", "New profile: ") + names[step].lowercase())
    Steps(names, step) { step = it }
    when (step) {
        0 -> GameStep(d, versions)
        1 -> RunStep(d)
        else -> {
            Field(d.name ?: d.usual, t("Nazwa profilu", "Name of the profile")) { d.name = it.take(40) }
            val lines = listOfNotNull(
                "Minecraft ${d.version}", if (d.plain) kinds().last().second else kinds().first { it.first == d.kind }.second + if (d.hud || Loader.of(d.kind) == Loader.FABRIC) "" else t(", bez moda SlashClient", ", without the SlashClient mod"),
                if (d.plain) null else t("Mody wydajności: ", "Mods for speed: ") + if (d.faster) t("tak", "yes") else t("nie", "no"),
                t("Tryb dla słabszych telefonów: ", "Mode for slower phones: ") + modes().first { it.first == d.weak }.second.lowercase(),
            )
            Text(lines.joinToString("\n"), color = Muted, fontSize = 14.sp)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ step-- }) { Text(if (step == 0) t("Anuluj", "Cancel") else t("Wstecz", "Back"), color = Muted) }
        Primary(if (step == 2) t("Utwórz", "Create") else t("Dalej", "Next"), Modifier.weight(1f)) {
            if (step < 2) step++ else if (!busy() && !working) {
                make(d)
                screen = MainActivity.Screen.HOME
            }
        }
    }
}

// ---- the first minutes

/** For a new player only: nobody signed in and nothing played yet. Everyone else can open it from the settings. */
internal fun MainActivity.maybeWizard(none: Boolean) {
    val s = Settings(this)
    if (s.wizardDone) return
    if (none && Profiles.visible(this).none(::played)) MainActivity.wizard = 0 else s.wizardDone = true
}

private fun played(p: Profile) = File(p.dir, "options.txt").exists() || File(p.dir, "saves").exists()

/** A full screen guide as on a PC: language, account, the first profile, comfort, what else there is. Every step can be passed. */
@Composable
internal fun MainActivity.Wizard() {
    val step = MainActivity.wizard ?: return
    val s = remember { Settings(this) }
    fun close(to: MainActivity.Screen = MainActivity.Screen.HOME) { s.wizardDone = true; MainActivity.wizard = null; screen = to }
    fun go(to: Int) { MainActivity.wizard = to }
    val names = listOf(t("Witaj w SlashClient!", "Welcome to SlashClient!"), t("Konto Minecraft", "Minecraft account"), t("Pierwszy profil", "First profile"), t("Wygoda", "Comfort"), t("Gotowe!", "All set!"))
    val versions by produceState(remember { Install.versions(this) }) { value = withContext(Dispatchers.IO) { Mojang.refresh(filesDir); Install.versions(this@Wizard) } }
    val d = remember { draft() }
    BackHandler { if (step > 0) go(step - 1) }
    // over everything, and takes the touches, so nothing under it is pressed
    Box(Modifier.fillMaxSize().background(Back).pointerInput(Unit) { detectTapGestures { } }) {
        Sky(look)
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) { Steps(names, step, ::go) }
            // every step from its top
            key(step) {
                Column(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                    if (step == 0) Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.Center, Alignment.CenterVertically) { Brand(72.dp, 28.sp) }
                    Title(names[step], 28.sp)
                    when (step) {
                        0 -> {
                            Text(t("Przygotujmy wszystko do gry. To zajmie minutę, a każdy krok możesz pominąć i zmienić później w Ustawieniach.", "Let's get everything ready. It takes a minute; you can skip any step and change it later in the settings."), color = Muted)
                            Language(s)
                        }
                        1 -> {
                            Text(t("Zaloguj się kontem Microsoft, na którym masz Minecrafta, albo zagraj offline samym nickiem.", "Sign in with the Microsoft account that owns Minecraft, or play offline with just a nick."), color = Muted)
                            for (a in accounts) Row(Modifier.fillMaxWidth().glass().clickable(role = Role.RadioButton) { chooseAccount(a) }.padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                PlayerHead(a, Modifier.size(32.dp))
                                Text(a.label, Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                if (a.uuid == account?.uuid) Icon(Icon.DONE, look.light)
                            }
                            AddAccounts()
                        }
                        2 -> {
                            Text(t("Profil to wersja gry z własnymi modami, światami i ustawieniami. Wybraliśmy to, co polecamy – wystarczy dotknąć „Dalej”.", "A profile is a version of the game with its own mods, worlds and settings. We picked what we recommend – just tap “Next”."), color = Muted)
                            Card { GameStep(d, versions) }
                            Card { RunStep(d) }
                        }
                        3 -> {
                            Item(Icon.CONTROLS, t("Sterowanie", "Controls"), t("Położenie, wygląd i działanie przycisków w grze", "Where the buttons in the game are, how they look and what they do")) { startActivity(Intent(this@Wizard, EditorActivity::class.java)) }
                            Size(s)
                            Card { Animations(s) }
                        }
                        else -> {
                            Text(t("Dotknij „Do gry”, a potem GRAJ. Przy pierwszym uruchomieniu pobierze się Minecraft.", "Tap “To the game”, then PLAY. Minecraft downloads on the first start."), color = Muted)
                            Item(Icon.FRIENDS, t("Znajomi", "Friends"), t("Czaty, grupy i wspólna gra", "Chats, groups and playing together")) { close(MainActivity.Screen.FRIENDS) }
                            Item(Icon.IMPORT, t("Mam już profil", "I already have a profile"), t("Pobierz go z konta SlashClient albo kodem od znajomego", "Get it from your SlashClient account or with a friend's code")) { close(MainActivity.Screen.CLOUD) }
                        }
                    }
                }
            }
            Row(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (step > 0) TextButton({ go(step - 1) }) { Text(t("Wstecz", "Back"), color = Muted) }
                if (step == 0) TextButton({ close() }) { Text(t("Pomiń kreator", "Skip all"), color = Muted) }
                else if (step == 2) TextButton({ go(3) }) { Text(t("Pomiń", "Skip"), color = Muted) }
                Primary(if (step == 0) t("Zaczynamy", "Start") else if (step == names.lastIndex) t("Do gry", "To the game") else t("Dalej", "Next"), Modifier.weight(1f)) {
                    if (step == names.lastIndex) close()
                    else if (step != 2) go(step + 1)
                    // the empty profile every new player gets becomes this one
                    else if (!busy() && !working) { make(d, profile.takeIf { !played(it) }); go(3) }
                }
            }
        }
    }
}

// ---- the rest of a profile's settings

@Composable
internal fun MainActivity.MoreOptions(p: Profile, versions: List<String>, change: (Profile) -> Unit) {
    var round by remember { mutableIntStateOf(0) }
    val own = accounts.firstOrNull { it.uuid == p.account }
    val asChosen = t("Wybrane w launcherze", "The one chosen in the launcher")
    Pick(t("Konto w tym profilu", "Account in this profile"), own?.label ?: asChosen, Modifier.fillMaxWidth(), listOf(asChosen to { change(p.copy(account = "")) }) + accounts.map { a -> a.label to { change(p.copy(account = a.uuid)) } })
    if (!Mojang.modless(p.version)) kinds().let { all ->
        Pick(t("Rodzaj gry", "Kind of game"), all.first { it.first == if (p.plain) Profile.PLAIN else p.kind }.second, Modifier.fillMaxWidth(), kinds(p.version).map { (kind, title) -> title to {
            var now: Profile? = null
            work(null, after = { now?.let(change); round++ }) {
                val (to, off) = Profiles.toKind(p, kind)
                now = to
                if (off.isNotEmpty()) message = t("Te mody są dla innego loadera, więc je wyłączyłem: ", "These mods are for another loader, so they are switched off: ") + off.joinToString() + "."
            }
        } })
        LoaderNote(p.kind, p.version)
        if (!p.plain) OurMod(p.kind, p.version, p.hud) { on ->
            var now: Profile? = null
            work(null, after = { now?.let(change) }) { now = Profiles.toHud(p, on) }
        }
        LoaderVersion(p, change)
    }
    modes().let { all ->
        Pick(t("Tryb dla słabszych telefonów", "Mode for slower phones"), all.first { it.first == p.weak }.second, Modifier.fillMaxWidth(), all.map { (mode, title) -> title to { change(p.copy(weak = mode)) } })
        Text(all.first { it.first == p.weak }.third + if (p.weak.isEmpty()) "" else t(" Wyłączenie przywróci Twoje.", " Switching it off brings yours back."), color = Muted, fontSize = 13.sp)
    }
    Toggle(t("Wspólne ustawienia gry i serwery", "Common game settings and servers"), p.shared) { change(p.copy(shared = it)) }
    Toggle(t("Wspólny folder paczek zasobów", "Common folder of resource packs"), p.packs) { on ->
        if (on) work(null, after = { round++ }) { SharedPacks.join(filesDir, p); runOnUiThread { change(p.copy(packs = true)) } } else change(p.copy(packs = false))
    }
    Text(t("Wspólne dla wszystkich profili, w których to włączysz.", "Common to all profiles where you switch it on."), color = Muted, fontSize = 13.sp)
    if (!p.plain) {
        val left by produceState(0, round, p) { value = withContext(Dispatchers.IO) { Mods.missingFaster(p).size } }
        if (left > 0) Item(Icon.FAST, t("Dodaj mody wydajności", "Add mods that make it faster"), t("Sodium, FerriteCore i podobne, jeśli są dla tej wersji", "Sodium, FerriteCore and the like, if they are out for this version")) {
            work(t("Mody wydajności dodane.", "The mods were added."), after = { round++ }) { Mods.installFaster(cacheDir, p) }
        }
    }
    var moving by remember { mutableStateOf(false) }
    if (moving) MoveTo(p, versions, { moving = false }, change)
    else Item(Icon.MOVE, t("Zmień wersję gry", "Change the game's version"), t("Światy i mody zostają, a mody dostaną pasujące wersje", "Worlds and mods stay, and the mods get versions that fit")) { moving = true }
    CopiesOfMods(p, change)
    GameFiles(p)
}

@Composable
private fun MainActivity.MoveTo(p: Profile, versions: List<String>, close: () -> Unit, change: (Profile) -> Unit) = Card {
    var to by remember { mutableStateOf(versions.first { it != p.version }) }
    var move by remember(to) { mutableStateOf<Move?>(null) }
    val worlds by produceState(0) { value = withContext(Dispatchers.IO) { File(p.dir, "saves").listFiles { f -> File(f, "level.dat").exists() }.orEmpty().size } }
    var copy by remember { mutableStateOf(true) }
    Heading(Icon.MOVE, t("Zmień wersję gry", "Change the game's version"))
    Versions(versions, to) { to = it }
    if (worlds > 0) {
        Toggle(t("Najpierw zrób kopie światów ($worlds)", "First make copies of the worlds ($worlds)"), copy) { copy = it }
        if (Install.versionOrder.compare(to, p.version) < 0) Text(t("To starsza wersja niż teraz. Światów z nowszej gry może nie otworzyć albo je uszkodzić.", "This version is older than the one now. It may not open worlds of a newer game, or may damage them."), color = Bad, fontSize = 13.sp)
    }
    val m = move
    if (m != null) Text(
        listOfNotNull(
            t("Mody, które dostaną nową wersję: ${m.ready.size}", "Mods that get a new version: ${m.ready.size}"),
            t("Pasują już teraz: ${m.fine}", "Already fit: ${m.fine}").takeIf { m.fine > 0 },
            m.missing.takeIf { it.isNotEmpty() }?.let { l -> t("Nie mają jeszcze wersji i zostaną wyłączone: ", "Have no version yet and will be switched off: ") + l.joinToString { it.name } },
            m.unknown.takeIf { it.isNotEmpty() }?.let { l -> t("Nie ma ich na Modrinth, więc też zostaną wyłączone: ", "Not on Modrinth, so they will be switched off too: ") + l.joinToString { it.name } },
        ).joinToString("\n"), color = Muted, fontSize = 14.sp,
    )
    if (working) Text(t("Chwila…", "One moment…"), color = look.light)
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(close) { Text(t("Anuluj", "Cancel"), color = Muted) }
        if (to == p.version) Text(t("Ten profil już jest w tej wersji.", "This profile already is in this version."), color = Muted)
        else if (m == null) Primary(t("Sprawdź mody", "Check the mods"), Modifier.weight(1f)) { work(null) { move = Mods.move(p, to) } }
        else Primary(t("Przenieś na $to", "Move to $to"), Modifier.weight(1f)) {
            var now: Profile? = null
            work(null, after = { now?.let { change(it); close() } }) {
                val (moved, off) = Moves.run(cacheDir, p, m, copy)
                now = moved
                message = t("Profil „${moved.name}” działa teraz w Minecrafcie $to. Poprzedni zestaw modów jest w kopiach modów.", "The profile “${moved.name}” now runs Minecraft $to. The mods from before are under copies of mods.") +
                    if (off.isEmpty()) "" else t("\n\nWyłączone mody: ", "\n\nMods switched off: ") + off.joinToString() + t(". Gdy wyjdą ich nowe wersje, zaktualizujesz je i włączysz w zakładce Mody.", ". When new versions of them are out, update them and switch them on under Mods.")
            }
        }
    }
}

@Composable
private fun MainActivity.CopiesOfMods(p: Profile, change: (Profile) -> Unit) {
    var round by remember { mutableIntStateOf(0) }
    var back by remember { mutableStateOf<Snapshot?>(null) }
    val all by produceState(emptyList<Snapshot>(), round, p) { value = withContext(Dispatchers.IO) { Snapshots.list(p) } }
    Item(Icon.BACKUP, t("Zrób kopię modów", "Make a copy of the mods"), t("Mody i ich ustawienia, żeby wrócić do nich jednym dotknięciem. Zostaje 5 ostatnich.", "The mods and their settings, to go back to with one tap. The last 5 stay.")) {
        work(t("Kopia modów gotowa.", "The copy of the mods is ready."), after = { round++ }) { Snapshots.make(p, t("Ręcznie", "By hand")) }
    }
    for (s in all) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val day = remember(s.at) { DateTimeFormatter.ofPattern("d.MM.yyyy, HH:mm").format(Instant.ofEpochMilli(s.at).atZone(ZoneId.systemDefault())) }
        Column(Modifier.weight(1f)) {
            Text(s.label, fontWeight = FontWeight.Bold)
            Text("$day · Minecraft ${s.version} · ${s.size shr 20} MB", color = Muted, fontSize = 13.sp)
        }
        Tool(Icon.UNDO, t("Przywróć kopię: $day", "Bring back the copy: $day"), look.light) { back = s }
        Tool(Icon.DELETE, t("Usuń kopię: $day", "Delete the copy: $day")) { work(null, after = { round++ }) { s.dir.deleteRecursively() } }
    }
    back?.let { s ->
        Dialog(
            t("Przywrócić te mody?", "Bring these mods back?"),
            t("Mody i ich ustawienia będą takie jak w tej kopii, w Minecrafcie ${s.version}. Obecny zestaw zapisze się jako nowa kopia. Światy się nie zmienią.", "The mods and their settings will be as in this copy, in Minecraft ${s.version}. The present ones are kept as a new copy. Worlds do not change."),
            t("Przywróć", "Bring back"),
            {
                back = null
                var now: Profile? = null
                work(t("Mody przywrócone.", "The mods are back."), after = { round++; now?.let(change) }) { now = Snapshots.restore(p, s) }
            },
            t("Anuluj", "Cancel"), { back = null },
        )
    }
}
