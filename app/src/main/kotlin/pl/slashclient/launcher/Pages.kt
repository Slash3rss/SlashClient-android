package pl.slashclient.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MainActivity.Field(value: String, label: String, modifier: Modifier = Modifier, onDone: () -> Unit = {}, lines: Int = 1, secret: Boolean = false, change: (String) -> Unit) = OutlinedTextField(
    value, change, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = lines == 1, maxLines = lines, shape = RoundedCornerShape(10.dp),
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text, imeAction = if (lines == 1) ImeAction.Done else ImeAction.Default), keyboardActions = KeyboardActions { onDone(); defaultKeyboardAction(ImeAction.Done) },
    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = look.accent, unfocusedBorderColor = GlassEdge, focusedContainerColor = Well, unfocusedContainerColor = Well, focusedLabelColor = look.light, unfocusedLabelColor = Muted, cursorColor = look.light),
)

/** A small sign that does something; `name` is read out loud. */
@Composable
internal fun Tool(sign: String, name: String, color: Color = Muted, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = name, onClick = onClick).semantics { contentDescription = name }, Alignment.Center) { Icon(sign, color, 16.sp) }

/** A picture from the internet, small ones like a mod's icon. */
@Composable
internal fun Remote(url: String, modifier: Modifier) {
    val picture by produceState<ImageBitmap?>(null, url) {
        value = withContext(Dispatchers.IO) {
            try {
                if (url.startsWith("https://")) URL(url).openStream().use { BitmapFactory.decodeStream(it) }?.asImageBitmap() else null
            } catch (e: IOException) {
                null
            }
        }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).glass(10.dp, Well)) { picture?.let { Image(it, null, Modifier.matchParentSize()) } }
}

// ---- profiles

private val blocks = listOf(
    "grass" to R.drawable.grass, "dirt" to R.drawable.block_dirt, "stone" to R.drawable.block_stone, "sand" to R.drawable.block_sand, "planks" to R.drawable.block_planks, "log" to R.drawable.block_log,
    "diamond-ore" to R.drawable.block_diamond_ore, "obsidian" to R.drawable.block_obsidian, "netherrack" to R.drawable.block_netherrack,
)

/** The profile's block or its own picture. */
@Composable
internal fun ProfileIcon(p: Profile, modifier: Modifier) {
    val file = p.picture
    val own = remember(p.icon, file.path, file.lastModified()) { if (p.icon == "custom") BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null }
    if (own != null) Image(own, null, modifier.clip(RoundedCornerShape(10.dp)))
    else Image(painterResource(blocks.firstOrNull { "block:${it.first}" == p.icon }?.second ?: R.drawable.grass), null, modifier)
}

/** The player's head from their skin; a plain sign of a player until it is here. */
@Composable
internal fun MainActivity.PlayerHead(a: Account?, modifier: Modifier) {
    val changed by Skins.changed.collectAsState()
    val head by produceState<ImageBitmap?>(null, a?.uuid, changed) {
        value = null
        if (a != null) withContext(Dispatchers.IO) {
            try {
                value = Skins.savedHead(this@PlayerHead, a)?.asImageBitmap()
                Skins.head(this@PlayerHead, a)?.let { value = it.asImageBitmap() }
            } catch (e: Exception) {
                // no network, or Mojang asks to wait: the one seen last stays
                android.util.Log.i("SlashClient", "head: $e")
            }
        }
    }
    head?.let { Image(it, null, modifier.clip(RoundedCornerShape(4.dp)), filterQuality = FilterQuality.None) } ?: Box(modifier, Alignment.Center) { Icon(Icon.USER, Faint, 15.sp) }
}

/** Round labels in a row that can be moved sideways, one of them lit. */
@Composable
internal fun <T> MainActivity.Chips(options: List<Pair<T, String>>, chosen: T, pick: (T) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
    for ((value, label) in options) Text(
        label, color = if (value == chosen) Ink else Muted, fontWeight = FontWeight.Bold,
        modifier = Modifier.glass(24.dp, if (value == chosen) look.accent.copy(alpha = .25f) else Glass, if (value == chosen) look.accent.copy(alpha = .6f) else GlassEdge)
            .clickable(role = Role.RadioButton) { pick(value) }.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

/** The name of a file the player picked. */
internal fun MainActivity.nameOf(uri: Uri) = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

/** A picked picture as the profile's icon: its middle, small, like on a PC. */
private fun saveIcon(p: Profile, open: () -> InputStream) {
    fun <T> read(how: (InputStream) -> T) = open().use(how)
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    read { BitmapFactory.decodeStream(it, null, size) }
    val side = min(size.outWidth, size.outHeight)
    // a photo from the camera would not fit in memory whole
    val b = (if (side > 0) read { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = max(1, side / 256) }) } else null)
        ?: throw Problem(t("Nie udało się odczytać obrazka.", "The picture could not be read."))
    val s = min(b.width, b.height)
    val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s), 128, 128, true)
    val to = File(p.dir, ".slashclient/icon.png")
    to.parentFile!!.mkdirs()
    val part = File(to.path + ".part")
    part.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
    part.replace(to)
}

@Composable
internal fun MainActivity.ProfilesPage() = Page(t("Profile", "Profiles")) {
    var round by remember { mutableIntStateOf(0) }
    // the list from the last time at once, and what Mojang added since when it comes
    val versions by produceState(remember { Install.versions(this@ProfilesPage) }) { value = withContext(Dispatchers.IO) { Mojang.refresh(filesDir); Install.versions(this@ProfilesPage) } }
    val all = remember(round, chosen) { Profiles.all(filesDir, versions) }
    var opened by remember { mutableStateOf(edited?.dir) }
    var erase by remember { mutableStateOf<Profile?>(null) }
    var pack by remember { mutableStateOf<ProfilePack.Pack?>(null) }
    var progress by remember { mutableStateOf("") }
    fun change(p: Profile) {
        Profiles.save(p)
        // in another version it can need files that are not here yet
        if (p.dir == profile.dir) if (p.version != version || p.kind != profile.kind || p.loaderVersion != profile.loaderVersion) choose(p) else chosen = p
        round++
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work(null) {
            val file = File(cacheDir, "profile.mrpack")
            contentResolver.openInputStream(uri)!!.use { i -> file.outputStream().use { i.copyTo(it) } }
            pack = ProfilePack.open(file, versions)
        }
    }
    Text(t("Każdy profil ma osobne światy, mody i ustawienia.", "Every profile has its own worlds, mods and settings."), color = Muted, fontSize = 13.sp)
    NewProfile(versions)
    for (p in all.filter { !it.deleted }) Card {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(role = Role.RadioButton) { choose(p) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                ProfileIcon(p, Modifier.size(40.dp))
                Column {
                    Text(p.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (p == profile) look.light else Ink)
                    Text(if (p == profile) t("${p.about} · wybrany", "${p.about} · chosen") else p.about, color = Muted, fontSize = 13.sp)
                }
            }
            Tool(Icon.EDIT, t("Zmień: ${p.name}", "Change: ${p.name}")) { opened = if (opened == p.dir) null else p.dir }
            Tool(Icon.DELETE, t("Usuń: ${p.name}", "Delete: ${p.name}")) {
                if (!busy()) {
                    Profiles.delete(p)
                    if (p == profile) choose(Profiles.current(this@ProfilesPage))
                    round++
                    message = t("Profil „${p.name}” jest usunięty. Światy zostały w telefonie, przywrócisz go na dole tej strony.", "The profile “${p.name}” is removed. Its worlds are still on the phone; you can bring it back at the bottom of this page.")
                }
            }
        }
        if (opened == p.dir) ProfileEditor(p, versions, ::change) { round++ }
    }
    Item(Icon.CLOUD, t("Profile na koncie i kody", "Profiles on your account and codes"), t("Zapisz profil na koncie SlashClient albo podaj go znajomemu kodem", "Keep a profile on your SlashClient account, or give it to a friend by a code")) { screen = MainActivity.Screen.CLOUD }
    Item(Icon.IMPORT, t("Wczytaj profil z pliku", "Add a profile from a file"), if (working) progress.ifEmpty { t("Chwila…", "One moment…") } else t("Plik .mrpack z telefonu albo z launchera na komputerze", "An .mrpack file from a phone or from the launcher on a PC")) { progress = ""; load.launch(arrayOf("*/*")) }
    val gone = all.filter { it.deleted }
    if (gone.isNotEmpty()) Card {
        Heading(Icon.DELETE, t("Usunięte", "Removed"))
        for (p in gone) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${p.name} (${p.version})", Modifier.weight(1f), color = Muted)
            Tool(Icon.UNDO, t("Przywróć: ${p.name}", "Bring back: ${p.name}"), look.light) { Profiles.delete(p, false); round++ }
            Tool(Icon.DELETE, t("Usuń na zawsze: ${p.name}", "Erase for good: ${p.name}"), Bad) { erase = p }
        }
    }
    erase?.let { p ->
        Dialog(
            t("Usunąć na zawsze?", "Erase for good?"), t("Światy (także ich kopie), mody i ustawienia profilu „${p.name}” znikną z telefonu. Tego nie da się cofnąć.", "The worlds (their copies too), mods and settings of “${p.name}” will be gone from the phone. This cannot be undone."),
            t("Usuń na zawsze", "Erase"), { erase = null; work(null, after = { round++ }) { Profiles.erase(filesDir, p) } }, t("Anuluj", "Cancel"), { erase = null },
        )
    }
    pack?.let { k -> AddPack(k, { pack = null }, { progress = it }) { round++ } }
}

/** Which game a new profile is for: a list like on a PC, with the versions that have our mod on top. Snapshots stay behind a switch. */
@Composable
internal fun MainActivity.Versions(all: List<String>, chosen: String, pick: (String) -> Unit) {
    val (snapshots, releases) = remember(all) { all.partition(Mojang::snapshot) }
    val modded = remember(all) { Install.modded(this, releases) }
    var early by remember { mutableStateOf(false) }
    if (!early) Pick(t("Wersja gry", "Game version"), chosen, Modifier.fillMaxWidth(), (modded + (releases - modded.toSet())).map { it to { pick(it) } }, mod = modded::contains)
    // there are hundreds, so first the version they led to
    else {
        val lines = remember(snapshots) { snapshots.groupBy(Mojang::like) }
        val line = Mojang.like(chosen)
        Pick(t("Snapshoty przed wersją", "Snapshots before version"), line, Modifier.fillMaxWidth(), lines.map { (l, list) -> l to { pick(list.first()) } })
        Pick("Snapshot", chosen, Modifier.fillMaxWidth(), lines[line].orEmpty().map { it to { pick(it) } })
    }
    if (snapshots.isNotEmpty()) Toggle(t("Snapshoty (wersje testowe)", "Snapshots (test versions)"), early) {
        early = it
        pick(if (it) snapshots.first() else modded.first())
    }
    if (chosen !in modded) Text(
        (if (Mojang.snapshot(chosen)) t("Snapshot to wersja testowa: może się nie uruchomić, a świata z niego zwykle nie otworzysz w starszej wersji. ", "A snapshot is a test version: it may not start, and its worlds usually do not open in an older one. ")
        else t("Tej wersji nie sprawdzaliśmy na telefonach. ", "We have not tried this version on phones. ")) +
            if (Mojang.modless(chosen)) t("Działa bez modów, więc też bez moda SlashClient.", "It runs without mods, so without the SlashClient mod too.") else if (remember(chosen) { Install.hud(this, chosen) } == null) t("Nie ma w niej moda SlashClient: HUD-u, naszego menu i pełnego benchmarku.", "It has no SlashClient mod: no HUD, no menu of ours and no full benchmark.") else "",
        color = Muted, fontSize = 13.sp,
    )
}

/** Asks before a pack becomes a new profile. */
@Composable
internal fun MainActivity.AddPack(k: ProfilePack.Pack, close: () -> Unit, progress: (String) -> Unit, done: () -> Unit) {
    Dialog(
        t("Dodać profil „${k.name}”?", "Add the profile “${k.name}”?"),
        t("Minecraft ${k.version}, mody: ${k.mods}, światy: ${k.worlds}. Powstanie nowy profil, Twoje zostaną bez zmian. Mody to programy, więc dodawaj tylko pliki od osób, którym ufasz.", "Minecraft ${k.version}, mods: ${k.mods}, worlds: ${k.worlds}. This makes a new profile and leaves yours as they are. Mods are programs, so add only files from people you trust.") +
            if (k.byHand.isEmpty()) "" else t("\n\nTe mody trzeba pobrać samemu z CurseForge: ", "\n\nThese mods have to be downloaded by hand from CurseForge: ") + k.byHand.joinToString() + ".",
        t("Dodaj", "Add"),
        {
            close()
            work(t("Profil „${k.name}” dodany.", "The profile “${k.name}” was added."), after = done) {
                try {
                    ProfilePack.import(filesDir, k, Profiles.all(filesDir, Install.versions(this)).map { it.name }) { n, of -> progress(t("Pobieranie: ${n + 1} z $of", "Downloading: ${n + 1} of $of")) }
                } finally {
                    k.file.delete()
                }
            }
        },
        t("Anuluj", "Cancel"), { close(); k.file.delete() },
    )
}

/** What can be changed in a profile, and its copies. */
@Composable
private fun MainActivity.ProfileEditor(p: Profile, versions: List<String>, change: (Profile) -> Unit, refresh: () -> Unit) {
    var newName by remember { mutableStateOf(p.name) }
    var worlds by remember { mutableStateOf(false) }
    val weight by produceState(0L) { value = withContext(Dispatchers.IO) { Storage.size(File(p.dir, "saves")) } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        // the change comes after the file is in place, so the new picture shows at once
        if (uri != null) work(null, always = true) { saveIcon(p) { contentResolver.openInputStream(uri)!! }; runOnUiThread { change(p.copy(icon = "custom")) } }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) work(t("Profil zapisany do pliku.", "The profile was saved to a file.")) {
            ProfilePack.write(p, Loaders.version(this, p), worlds, contentResolver.openOutputStream(uri, "wt")!!, links = ProfilePack::modrinth)
        }
    }
    Field(newName, t("Nazwa", "Name")) { newName = it.take(40) }
    if (newName.trim() != p.name) Primary(t("Zapisz nazwę", "Save the name"), Modifier.fillMaxWidth()) { change(Profiles.rename(p, newName)) }
    Text(t("Ikona", "Icon"), color = Muted, fontSize = 13.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        for ((block, picture) in blocks) {
            val value = if (block == "grass") "" else "block:$block"
            Box(
                Modifier.glass(10.dp, if (value == p.icon) look.accent.copy(alpha = .25f) else Well).clickable(role = Role.RadioButton, onClickLabel = block) { change(p.copy(icon = value)) }.padding(8.dp).semantics { contentDescription = block },
            ) { Image(painterResource(picture), null, Modifier.size(32.dp)) }
        }
        Tool(Icon.IMAGE, t("Własny obrazek", "Your own picture"), if (p.icon == "custom") look.light else Muted) { pick.launch(arrayOf("image/*")) }
    }
    IconShelf(p, change)
    Memory(p.memory) { change(p.copy(memory = it)) }
    PackOf(p, versions, change)
    JavaOptions(p, change)
    MoreOptions(p, versions, change)
    Toggle(if (weight > 0) t("Kopia i plik razem ze światami (${weight shr 20} MB)", "Copy and file with the worlds (${weight shr 20} MB)") else t("Kopia i plik razem ze światami", "Copy and file with the worlds"), worlds) { worlds = it }
    Item(Icon.CLONE, t("Zrób kopię profilu", "Make a copy of the profile"), t("Nowy profil z tymi samymi modami i ustawieniami", "A new profile with the same mods and settings")) {
        work(t("Kopia profilu gotowa.", "The copy is ready."), after = refresh) { Profiles.duplicate(filesDir, versions, p, worlds) }
    }
    Item(Icon.EXPORT, t("Zapisz profil do pliku", "Save the profile to a file"), t("Dla znajomego, na drugi telefon albo do launchera na komputerze", "For a friend, another phone or the launcher on a PC")) {
        save.launch(p.name.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".mrpack")
    }
    if (working) Text(t("Chwila…", "One moment…"), color = look.light)
}

// ---- mods

/** Android slows the network down for an app behind a dark screen, and a modpack takes minutes. */
@Composable
internal fun MainActivity.Awake() = DisposableEffect(working) {
    if (working) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
}

/** Mods, resource packs and modpacks: what the profile has, and a search on Modrinth for more. */
@Composable
internal fun MainActivity.ModsPage() = Page(t("Mody", "Mods")) {
    var kind by remember { mutableStateOf(Kind.MODS) }
    var own by remember { mutableStateOf(false) }
    // a modpack becomes a profile, so there is nothing of it to list here
    val installed = own && kind != Kind.MODPACKS
    LaunchedEffect(chosen) { readWorlds() }
    val into = worlds.filter { it.name != Benchmark.WORLD }
    var picked by remember(chosen) { mutableStateOf<File?>(null) }
    val world = picked?.takeIf { it in into } ?: into.firstOrNull()
    // where files of this kind go; null for a datapack without a world to go to
    val place = if (kind == Kind.DATAPACKS) world?.let { Mods.within(profile, it) } else if (kind == Kind.PACKS) SharedPacks.of(filesDir, profile) else profile
    // read when a file is replaced: a pack can be on in all of these
    fun sharing() = if (kind == Kind.PACKS && profile.packs) Profiles.visible(this@ModsPage).filter { it.packs } else listOf(place!!)
    var round by remember { mutableIntStateOf(0) }
    val mods by produceState(emptyList<Mod>(), round, place, kind) { value = emptyList(); if (kind != Kind.MODPACKS && place != null) value = withContext(Dispatchers.IO) { Mods.list(place, kind) } }
    val added by produceState(emptySet<String>(), round, place) { value = if (place == null) emptySet() else withContext(Dispatchers.IO) { Mods.projects(place) } }
    // null until the player asks
    var updates by remember(place, kind) { mutableStateOf<List<Update>?>(null) }
    var query by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf("") }
    var pages by remember { mutableIntStateOf(1) }
    var found by remember { mutableStateOf<List<Found>?>(null) }
    var remove by remember { mutableStateOf<List<Mod>>(emptyList()) }
    var leaving by remember { mutableStateOf<Leaving?>(null) }
    // null while the player is not picking a few at once
    var marked by remember(place, kind) { mutableStateOf<Set<String>?>(null) }
    var curse by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf("") }
    val games = if (kind == Kind.MODPACKS) remember { Install.releases(this@ModsPage).filterNot(Mojang::modless) } else listOf(version)
    LaunchedEffect(asked, pages, version, kind, profile.kind, curse) {
        trouble = null
        if (pages == 1) found = null
        try {
            val more = withContext(Dispatchers.IO) { Mods.search(asked, kind, games, (pages - 1) * 20, kind.loaders(profile), curse) }
            found = (found.orEmpty() + more).distinctBy { it.project }
        } catch (e: IOException) {
            trouble = if (e is Problem) e.message else t("Nie udało się połączyć. Sprawdź internet i szukaj jeszcze raz.", "No connection. Check your internet and search again.")
        }
    }
    Awake()
    /** A modpack becomes a new profile, which is then the chosen one and has the pack's picture. */
    fun unpack(icon: String = "", from: () -> Modpacks.Origin? = { null }, get: (File) -> Unit) {
        var made: Profile? = null
        progress = ""
        work(null, after = {
            made?.let {
                choose(it)
                screen = MainActivity.Screen.HOME
                message = t("Paczka jest w nowym profilu „${it.name}”. Dotknij GRAJ.", "The modpack is in a new profile, “${it.name}”. Tap PLAY.") + if (Hands.of(it).isEmpty()) "" else waiting
            }
        }) {
            val pack = File(cacheDir, "pack.mrpack")
            try {
                get(pack)
                made = Modpacks.install(filesDir, pack, Install.versions(this@ModsPage), from() ?: Mods.known(pack)) { done, all -> progress = megabytes(done, all) }
                if (icon.isNotEmpty()) try {
                    val picture = WebText.bytes(icon, 4 shl 20)
                    saveIcon(made!!) { picture.inputStream() }
                    made = Profiles.save(made!!.copy(icon = "custom"))
                } catch (e: IOException) {
                    android.util.Log.i("SlashClient", "icon: $e") // the pack works without it
                }
            } finally {
                pack.delete()
            }
        }
    }
    fun away(these: List<Mod>, delete: Boolean, others: List<Mod> = emptyList()) = work(null, after = { round++; marked = null }) {
        others.forEach { Mods.turn(it, false) }
        these.forEach { if (delete) it.file.deleteRecursively() else Mods.turn(it, false) }
    }
    /** Switches off or deletes; first asks when others need these, and before a delete always. */
    fun leave(these: List<Mod>, delete: Boolean) {
        val broken = if (kind == Kind.MODS) Mods.dependent(mods, these.filter { it.on }) else emptyList()
        if (these.isEmpty()) return
        if (broken.isNotEmpty()) leaving = Leaving(these, delete, broken) else if (delete) remove = these else away(these, false)
    }
    fun update(list: List<Update>) = work(t("Zaktualizowano.", "Updated."), after = { round++ }) {
        for (u in list) {
            Mods.install(cacheDir, place!!, kind, u.project, u, sharing())
            updates = updates?.minus(u)
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && kind == Kind.MODPACKS) unpack { pack -> contentResolver.openInputStream(uri)!!.use { i -> pack.outputStream().use { i.copyTo(it) } } }
        else if (uri != null) work(t("Dodano.", "Added."), after = { round++ }) {
            val name = nameOf(uri) ?: kind.type
            Mods.add(cacheDir, place!!, kind, name) { contentResolver.openInputStream(uri)!! }
        }
    }
    @Composable
    fun Tab(on: Boolean, icon: String?, label: String, pick: () -> Unit) = Row(
        Modifier.glass(24.dp, if (on) look.accent.copy(alpha = .25f) else Glass, if (on) look.accent.copy(alpha = .6f) else GlassEdge)
            // not in the middle of a download, which goes on for the kind it began with
            .clickable(role = Role.Tab, enabled = !working, onClick = pick).semantics { selected = on }.padding(horizontal = 14.dp, vertical = 11.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, if (on) Ink else Muted, 14.sp)
        Text(label, color = if (on) Ink else Muted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((k, icon, label) in listOf(
            Triple(Kind.MODS, Icon.MODS, t("Mody", "Mods")), Triple(Kind.PACKS, Icon.PALETTE, t("Paczki zasobów", "Resource packs")), Triple(Kind.SHADERS, Icon.SHADER, t("Shadery", "Shaders")),
            Triple(Kind.MODPACKS, Icon.MODPACK, t("Modpacki", "Modpacks")), Triple(Kind.DATAPACKS, Icon.DATAPACK, t("Datapacki", "Datapacks")),
        )) Tab(k == kind, icon, label) { kind = k; pages = 1; asked = query }
    }
    if (kind != Kind.MODPACKS) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tab(!own, null, t("Przeglądaj", "Browse")) { own = false }
        Tab(own, null, t("Zainstalowane", "Installed") + if (mods.isEmpty()) "" else " (${mods.size})") { own = true }
    }
    Text(
        when (kind) {
            Kind.MODS -> if (Mojang.modless(version)) t("Minecraft $version działa na telefonie bez modów. Mody są od wersji 1.7.10 (Forge) i 1.14 (reszta).", "Minecraft $version runs without mods on a phone. Mods start with version 1.7.10 (Forge) and 1.14 (the rest).") else if (profile.plain) t("Ten profil to czysta gra, więc mody w nim nie działają. Zmienisz to w zakładce Profile.", "This profile is the plain game, so mods do not work in it. You can change that under Profiles.") else t("Mody z profilu „${profile.name}” (Minecraft $version, ${profile.loader.title}). Mody pisane tylko pod komputer mogą nie ruszyć na telefonie.", "Mods of the profile “${profile.name}” (Minecraft $version, ${profile.loader.title}). Mods written only for computers may not start on a phone.")
            Kind.PACKS -> t("Paczki zasobów z profilu „${profile.name}”. Włączysz je w grze: Opcje, Paczki zasobów.", "Resource packs of the profile “${profile.name}”. Turn them on in the game: Options, Resource Packs.")
            Kind.SHADERS -> t("Shadery wymagają moda Iris (w Forge: Oculus) z zakładki „Mody” i mocnego telefonu; nie każdy zadziała. Włączysz je w grze: Opcje, Ustawienia grafiki, Paczki shaderów.", "Shaders need the Iris mod (on Forge: Oculus) from the “Mods” tab and a strong phone; not every one will work. Turn them on in the game: Options, Video Settings, Shader Packs.")
            Kind.DATAPACKS -> if (world == null) t("Datapack instaluje się do wybranego świata, a w tym profilu nie ma jeszcze żadnego. Najpierw stwórz świat w grze.", "A datapack is installed into a chosen world, and this profile has none yet. Create a world in the game first.")
                else t("Datapack instaluje się do wybranego świata i zadziała, gdy znowu go otworzysz.", "A datapack is installed into a chosen world and works when you open it again.")
            Kind.MODPACKS -> t("Każda paczka modów to nowy profil; twoje światy i mody zostają, jakie są. Działają paczki dla Fabrica, Quilta, NeoForge i Forge. Duże paczki pisane pod komputer mogą nie ruszyć na telefonie.", "Every modpack is a new profile; your worlds and mods stay as they are. Packs for Fabric, Quilt, NeoForge and Forge work. Big packs written for computers may not start on a phone.")
        },
        color = Muted, fontSize = 13.sp,
    )
    if (kind == Kind.DATAPACKS && into.size > 1) Choice(Icon.WORLDS, t("Świat", "World"), null, into.map { it to it.name }, world) { if (!working) picked = it }
    if (place != null && kind != Kind.MODPACKS) HandsCard(place, round) { round++ }
    if (installed && mods.isEmpty() && place != null) Text(t("Nic tu jeszcze nie ma. Znajdziesz coś w „Przeglądaj” albo dodasz z pliku.", "Nothing here yet. Find something under “Browse” or add a file."), color = Muted)
    if (installed && mods.isNotEmpty()) Card {
        Heading(when (kind) { Kind.PACKS -> Icon.PALETTE; Kind.SHADERS -> Icon.SHADER; Kind.DATAPACKS -> Icon.DATAPACK; else -> Icon.MODS }, t("Zainstalowane", "Installed"))
        val due = updates.orEmpty().filter { u -> mods.any { it.key == u.file } }
        val some = marked
        if (mods.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
            if (some == null) TextButton({ marked = emptySet() }) { Text(t("Zaznacz kilka", "Pick a few")) }
            else {
                TextButton({ marked = if (some.size == mods.size) emptySet() else mods.map { it.key }.toSet() }) { Text(if (some.size == mods.size) t("Odznacz wszystkie", "Unpick all") else t("Zaznacz wszystkie", "Pick all")) }
                TextButton({ marked = null }) { Text(t("Gotowe", "Done"), color = Muted) }
            }
        }
        if (some != null) {
            val these = mods.filter { it.key in some }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(t("Zaznaczone: ${these.size}", "Picked: ${these.size}"), color = Muted)
                if (these.isNotEmpty()) {
                    if (kind == Kind.MODS) TextButton({ work(null, after = { round++; marked = null }) { these.filter { !it.on }.forEach { Mods.turn(it, true) } } }) { Text(t("Włącz", "Switch on")) }
                    if (kind == Kind.MODS) TextButton({ leave(these.filter { it.on }, false) }) { Text(t("Wyłącz", "Switch off")) }
                    TextButton({ leave(these, true) }) { Text(t("Usuń", "Delete"), color = Bad) }
                }
            }
        }
        for (m in mods) if (some != null) Row(
            Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { marked = if (m.key in some) some - m.key else some + m.key }.semantics { selected = m.key in some }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Checkbox(m.key in some, null, Modifier.padding(10.dp))
            Text(m.name, color = if (m.on) Ink else Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val u = due.firstOrNull { it.file == m.key }
            Column(Modifier.weight(1f)) {
                Text(m.name, fontWeight = FontWeight.Bold, color = if (m.on) Ink else Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (u != null) Text(t("Nowa wersja: ", "New version: ") + u.version.optString("version_number"), color = look.light, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                else if (m.version.isNotEmpty()) Text(m.version, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (u != null) Tool(Icon.UPDATE, t("Aktualizuj: ${m.name}", "Update: ${m.name}"), look.light) { update(listOf(u)) }
            Tool(Icon.DELETE, t("Usuń: ${m.name}", "Delete: ${m.name}")) { leave(listOf(m), true) }
            if (kind == Kind.MODS) Switch(
                m.on, { on -> if (on) work(null, after = { round++ }) { Mods.turn(m, true) } else leave(listOf(m), false) }, Modifier.semantics { contentDescription = m.name },
                colors = SwitchDefaults.colors(Color.White, look.accent, uncheckedThumbColor = Color.White, uncheckedTrackColor = Track, uncheckedBorderColor = Color.Transparent),
            )
        }
        if (due.isNotEmpty()) Primary(t("Aktualizuj wszystkie (${due.size})", "Update all (${due.size})"), Modifier.fillMaxWidth()) { update(due) }
        else if (updates != null) Text(t("Wszystko, co launcher zna, masz w najnowszej wersji.", "Everything the launcher knows is up to date."), color = Muted, fontSize = 13.sp)
        else Item(Icon.REFRESH, t("Sprawdź aktualizacje", "Check for updates"), t("Także plików dodanych ręcznie, jeśli są na Modrinth", "Also of files added by hand, if they are on Modrinth")) { work(null) { updates = Mods.updates(place!!, kind) } }
        if (working) Text(t("Chwila…", "One moment…"), color = look.light)
    }
    if (installed && kind == Kind.MODS && mods.isNotEmpty() && !profile.plain) CheckMods(profile, round) { round++ }
    val (from, note) = when (kind) {
        Kind.MODS -> t("Dodaj mod z pliku", "Add a mod from a file") to t("Plik .jar z telefonu", "A .jar file on the phone")
        Kind.PACKS -> t("Dodaj paczkę z pliku", "Add a pack from a file") to t("Plik .zip z telefonu", "A .zip file on the phone")
        Kind.SHADERS -> t("Dodaj shader z pliku", "Add a shader from a file") to t("Plik .zip z telefonu", "A .zip file on the phone")
        Kind.DATAPACKS -> t("Dodaj datapack z pliku", "Add a datapack from a file") to t("Plik .zip z telefonu", "A .zip file on the phone")
        Kind.MODPACKS -> t("Wczytaj paczkę z pliku", "Open a modpack file") to t("Plik .mrpack albo .zip z CurseForge", "An .mrpack file, or a .zip from CurseForge")
    }
    if (kind == Kind.MODPACKS || installed && place != null) Item(Icon.IMPORT, from, note) { pick.launch(arrayOf("*/*")) }
    fun unpackVersion(f: Found, version: org.json.JSONObject?) {
        var from: Modpacks.Origin? = null
        unpack(f.icon, { from }) { pack ->
            val v = version ?: Mods.versions(f.project, kind, games, kind.loaders(profile)).let { all ->
                // authors also update their packs for older games, so the newest file is not always for the newest game
                Mods.forNewest(all.filter { it.optString("version_type") == "release" }, games) ?: Mods.forNewest(all, games)
            } ?: throw Problem(t("Ta paczka nie ma wersji dla Minecrafta ${span(games)}.", "This pack has no version for Minecraft ${span(games)}."))
            if (Curse.byHand(v)) throw Problem(t("Autor pozwala pobrać tę paczkę tylko ze strony CurseForge. Pobierz ją tam i dodaj przez „Wczytaj paczkę z pliku”.", "The author lets you download this pack only from CurseForge's page. Get it there and add it with “Open a modpack file”."))
            from = Modpacks.Origin.of(v, f.title)
            Mods.download(v, pack, if (Curse.has(f.project)) ".zip" else kind.end)
        }
    }
    /** Without a version chosen by the player it is the newest one that fits. */
    fun add(f: Found, version: org.json.JSONObject? = null) {
        if (kind == Kind.MODPACKS) unpackVersion(f, version)
        else work(null, after = { round++ }) {
            val hands = Mods.install(cacheDir, place!!, kind, f.project, version?.let { Mods.chosen(place, f.project, it) }, sharing())
            message = if (hands.isEmpty()) t("Dodano: ${f.title}.", "Added: ${f.title}.") else t("Autor pozwala pobrać to tylko ze strony CurseForge: ", "The author lets you download this only from CurseForge's page: ") + hands.joinToString { it.title } + t(". Zrobisz to na górze tej strony.", ". You can do it at the top of this page.")
        }
    }
    var choosing by remember(place, kind) { mutableStateOf<Found?>(null) }
    choosing?.let { f -> Versions(f, kind, games, { choosing = null }) { choosing = null; add(f, it) } }
    var shown by remember(place, kind) { mutableStateOf<Found?>(null) }
    shown?.let { f -> Details(f, kind, f.project in added, if (place == null || working) null else { { add(f) } }, if (place == null || working) null else { { choosing = f } }) { shown = null } }
    /** One project, with what adds it to the profile; `who` of the friends uses it. A tap tells more about it. */
    @Composable
    fun Result(f: Found, who: String = "") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Remote(f.icon, Modifier.size(44.dp))
            Column(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = t("Opis i zdjęcia", "Description and pictures")) { shown = f }) {
                Text(f.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(f.text, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (who.isNotEmpty()) Text(t("Używają: ", "Used by: ") + who, color = look.light, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (place == null) return@Row
            if (!working) Tool(Icon.VERSIONS, t("Wybierz wersję: ${f.title}", "Choose a version: ${f.title}")) { choosing = f }
            if (f.project in added) Icon(Icon.DONE, look.light)
            else Tool(Icon.ADD, t("Dodaj: ${f.title}", "Add: ${f.title}"), look.light) { add(f) }
        }
    }
    // only while looking around: a search has its own answers
    val liked = popular(Popular::content).filter { it.type == kind.type }
    val named by produceState(emptyList<Found>(), liked.map { it.key }) { value = withContext(Dispatchers.IO) { try { Mods.named(liked.map { it.key }) } catch (e: IOException) { emptyList() } } }
    if (asked.isBlank() && !installed) PopularCard(named) { f -> liked.firstOrNull { it.key == f.project }?.let { Result(f, it.who) } }
    if (!installed) Card {
        Heading(Icon.SEARCH, t("Szukaj", "Search"))
        Chips(listOf(false to "Modrinth", true to "CurseForge"), curse) { pages = 1; curse = it }
        Field(query, t("Nazwa", "Name"), onDone = { pages = 1; asked = query }) { query = it }
        val list = found
        when {
            trouble != null -> Text(trouble!!, color = Bad)
            list == null -> Text(t("Szukam…", "Searching…"), color = Muted)
            list.isEmpty() -> Text(t("Nic nie znaleziono dla Minecrafta ${span(games)}.", "Nothing found for Minecraft ${span(games)}."), color = Muted)
        }
        if (working) Text(t("Pobieranie…", "Downloading…") + progress, color = look.light)
        for (f in list.orEmpty()) Result(f)
        if (list != null && list.size >= pages * 20 - 1) Item(Icon.DOWN, t("Pokaż więcej", "Show more"), "") { pages++ }
    }
    if (remove.isNotEmpty()) Dialog(
        t("Usunąć z profilu?", "Delete from the profile?"), remove.take(12).joinToString("\n") { it.name } + if (remove.size > 12) t("\n…i jeszcze ${remove.size - 12}", "\n…and ${remove.size - 12} more") else "",
        t("Usuń", "Delete"), { val these = remove; remove = emptyList(); away(these, true) }, t("Anuluj", "Cancel"), { remove = emptyList() },
    )
    leaving?.let { l -> LeavingDialog(l, { leaving = null }) { others -> away(l.mods, l.delete, if (others) l.broken else emptyList()) } }
}

/** Versions of the game in a sentence; `games` go from the newest. */
private fun span(games: List<String>) = if (games.size > 1) "${games.last()}–${games.first()}" else games.joinToString()

/** Every version of a project that works with these versions of the game. */
@Composable
internal fun MainActivity.Versions(f: Found, kind: Kind, games: List<String>, close: () -> Unit, pick: (org.json.JSONObject) -> Unit) {
    var trouble by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf("") }
    val list by produceState<List<org.json.JSONObject>?>(null) {
        try { value = withContext(Dispatchers.IO) { Mods.versions(f.project, kind, games, kind.loaders(profile)) } } catch (e: IOException) { trouble = true }
    }
    AlertDialog(
        close, containerColor = Panel, shape = RoundedCornerShape(16.dp),
        title = { Text(t("Wersje: ${f.title}", "Versions: ${f.title}"), fontWeight = FontWeight.Bold) },
        text = {
            val all = list
            if (trouble) Text(t("Nie udało się połączyć. Sprawdź internet.", "No connection. Check your internet."), color = Bad)
            else if (all == null) Text(t("Wczytuję…", "Loading…"), color = Muted)
            else if (all.isEmpty()) Text(t("Brak wersji dla Minecrafta ${span(games)}.", "No version for Minecraft ${span(games)}."), color = Muted)
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(asked, if (games.size > 1) t("Szukaj, np. 1.21.1", "Search, like 1.21.1") else t("Szukaj numeru wersji", "Search a version number")) { asked = it }
                val shown = remember(all, asked) { Mods.search(all, asked) }
                if (shown.isEmpty()) Text(t("Nic nie pasuje do „$asked”.", "Nothing matches “$asked”."), color = Muted)
                LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    items(shown) { v ->
                        val type = when (v.optString("version_type")) { "beta" -> " beta"; "alpha" -> " alpha"; else -> "" }
                        val on = v.getJSONArray("game_versions").let { a -> (0 until a.length()).map(a::getString) }.filter { it in games }
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { pick(v) }.padding(horizontal = 4.dp, vertical = 10.dp)) {
                            Text(v.optString("version_number") + type, fontWeight = FontWeight.Bold)
                            Text("Minecraft ${on.joinToString()} · ${v.optString("date_published").take(10)}", color = Muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(close) { Text(t("Anuluj", "Cancel"), color = Muted) } },
    )
}

// ---- skin

@Composable
internal fun MainActivity.SkinPage() = Page("Skin") {
    // another account has another skin and other capes
    key(account?.uuid) { SkinOf(account) }
}

@Composable
private fun MainActivity.SkinOf(who: Account?) {
    var round by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<Skin?>(null) }
    var pickedName by remember { mutableStateOf<String?>(null) }
    var worn by remember { mutableStateOf<Skin?>(null) }
    var note by remember { mutableStateOf(t("Wczytuję…", "Loading…")) }
    var capes by remember { mutableStateOf<List<Cape>>(emptyList()) }
    var tried by remember { mutableStateOf<Cape?>(null) }
    var renamed by remember { mutableStateOf<File?>(null) }
    var newName by remember { mutableStateOf("") }
    var forget by remember { mutableStateOf<Kept?>(null) }
    var drawing by remember { mutableStateOf(false) }
    // an offline account's skin is kept by the SlashClient account, so that one has to be signed in
    val friends = social?.state?.collectAsState()?.value
    val signed = friends?.signedIn == true && "offlineSkins" !in friends.off
    val ownOffline by produceState(false, worn, signed) { value = who?.offline == true && signed && withContext(Dispatchers.IO) { OfflineSkins.of(OfflineSkins.known(filesDir), who.name) != null } }
    val kept by produceState(emptyList<Kept>(), round) { value = withContext(Dispatchers.IO) { Skins.kept(this@SkinOf) } }
    LaunchedEffect(Unit) {
        note = try {
            if (who != null) worn = withContext(Dispatchers.IO) { Skins.current(this@SkinOf, who) }
            if (who == null) t("Zaloguj się, żeby zobaczyć swój skin.", "Sign in to see your skin.") else t("To konto ma domyślny skin.", "This account has the default skin.")
        } catch (e: IOException) {
            t("Nie udało się wczytać skina. Sprawdź internet.", "Your skin could not be loaded. Check your connection.")
        }
        // without them the page still works, so a failure here only leaves the capes out
        if (who != null && !who.offline) try {
            capes = withContext(Dispatchers.IO) { Accounts.fresh(this@SkinOf)?.takeIf { it.uuid == who.uuid }?.let(Skins::capes).orEmpty() }
        } catch (e: IOException) {
            android.util.Log.w("SlashClient", "capes", e)
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work(null, always = true) {
            val png = contentResolver.openInputStream(uri)!!.use { i -> ByteArray(Skin.MAX + 1).let { b -> var n = 0; while (n < b.size) { val k = i.read(b, n, b.size - n); if (k < 0) break; n += k }; b.copyOf(n) } }
            if (png.size > Skin.MAX) throw Problem(t("Plik skina jest za duży (najwyżej 24 KB).", "The skin file is too big (24 KB at most)."))
            picked = Skin(png, Skin.looksSlim(png))
            pickedName = nameOf(uri)?.substringBeforeLast('.')?.take(40)
        }
    }
    val shown = picked ?: worn
    Card {
        if (who != null) Text(who.name, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (shown != null) SkinView(shown, Modifier.fillMaxWidth().height(320.dp), cape = (tried ?: capes.firstOrNull { it.worn })?.picture, back = tried != null) else Text(note, color = Muted)
        if (shown != null) Text(if (picked != null || tried != null) t("Podgląd. Obróć palcem.", "Preview. Turn it with a finger.") else if (ownOffline) t("Skin tego konta offline. Na tym samym serwerze widzą go gracze z modem SlashClient.", "The skin of this offline account. On the same server players with the SlashClient mod see it.") else if (who?.offline == true) t("Konto offline: to skin gracza premium o tym samym nicku. Na serwerach offline inni zobaczą domyślny skin.", "An offline account: this is the skin of the premium player with the same nick. On offline servers others will see the default skin.") else t("Twój skin. Obróć palcem.", "Your skin. Turn it with a finger."), color = Muted, fontSize = 13.sp)
    }
    picked?.let { p ->
        Choice(Icon.SKIN, t("Ręce", "Arms"), t("Wybierz te, pod które skin był rysowany.", "Pick the ones the skin was drawn for."), listOf(false to t("Zwykłe", "Classic"), true to t("Cienkie", "Slim")), p.slim) { picked = Skin(p.png, it) }
        Primary(if (working) t("Zapisuję…", "Saving…") else t("Ustaw ten skin", "Wear this skin"), Modifier.fillMaxWidth()) {
            if (who == null) signIn()
            else if (who.offline) {
                if (!signed) message = t("Skin konta offline zapisuje się na koncie SlashClient. Najpierw zaloguj się w zakładce „Znajomi”.", "The skin of an offline account is kept on your SlashClient account. First sign in under “Friends”.")
                else work(t("Skin ustawiony. Zobaczysz go od następnego uruchomienia gry, a z Tobą gracze z modem SlashClient.", "Skin set. You will see it from the next start of the game, and so will players with the SlashClient mod."), always = true, after = { round++ }) {
                    OfflineSkins.set(this, who.name, p, pickedName)
                    worn = p
                    picked = null
                }
            } else work(t("Skin ustawiony. W grze zobaczysz go po ponownym wejściu.", "Skin set. You will see it in the game when you join again."), always = true, after = { round++ }) {
                Skins.upload(this, fresh(who), p, pickedName)
                worn = p
                picked = null
            }
        }
    }
    if (ownOffline && who != null) Item(Icon.DELETE, t("Usuń skin tego konta", "Remove this account's skin"), t("Wróci skin gracza premium o tym samym nicku", "The skin of the premium player with the same nick comes back")) {
        work(t("Skin usunięty z konta. Plik zostaje w „Twoje skiny”.", "The skin is removed from the account. The file stays in “Your skins”."), always = true, after = { round++ }) {
            worn?.let { Skins.keep(this, it) }
            OfflineSkins.remove(this, who.name)
            worn = Skins.current(this, who)
        }
    }
    Item(Icon.EDIT, t("Edytor skina", "Skin editor"), if (shown == null) t("Narysuj własny skin", "Draw a skin of your own") else t("Przerób ten skin po swojemu", "Change this skin your way")) { drawing = true }
    if (drawing) SkinEditor(shown, pickedName ?: who?.name.orEmpty(), { drawing = false }) { s, called ->
        drawing = false
        work(t("Skin jest w „Twoje skiny”. Dotknij „Ustaw ten skin”, żeby go nosić.", "The skin is in “Your skins”. Tap “Wear this skin” to put it on."), always = true, after = { round++ }) { Skins.keep(this, s, called); picked = s; pickedName = called }
    }
    Item(Icon.IMPORT, t("Wybierz plik ze skinem", "Pick a skin file"), t("PNG 64×64 albo 64×32", "PNG of 64×64 or 64×32")) { pick.launch(arrayOf("image/png")) }
    if (capes.isNotEmpty()) Card {
        Heading(Icon.CAPE, t("Peleryny", "Capes"))
        val none = Cape("", t("Bez peleryny", "No cape"), capes.none { it.worn }, null)
        val now = tried ?: capes.firstOrNull { it.worn } ?: none
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            for (c in listOf(none) + capes) Column(
                Modifier.width(96.dp).glass(10.dp, if (c.id == now.id) look.accent.copy(alpha = .25f) else Well, if (c.id == now.id) look.accent.copy(alpha = .6f) else GlassEdge)
                    .clickable(role = Role.RadioButton) { tried = c }.padding(10.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally,
            ) {
                val size = Modifier.width(40.dp).height(64.dp)
                // the outer side of the cape in its picture
                if (c.picture != null) Image(remember(c) { BitmapPainter(c.picture.asImageBitmap(), IntOffset(1, 1), IntSize(10, 16), FilterQuality.None) }, null, size) else Box(size)
                Text(c.name, fontSize = 13.sp, color = if (c.worn) look.light else Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val c = tried
        if (c != null && who != null && !c.worn) Primary(if (working) t("Zapisuję…", "Saving…") else if (c.id.isEmpty()) t("Zdejmij pelerynę", "Take the cape off") else t("Załóż tę pelerynę", "Wear this cape"), Modifier.fillMaxWidth()) {
            work(if (c.id.isEmpty()) t("Peleryna zdjęta.", "The cape is off.") else t("Peleryna założona. W grze zobaczysz ją po ponownym wejściu.", "The cape is on. You will see it in the game when you join again."), always = true) {
                Skins.wear(fresh(who), c.id.ifEmpty { null })
                capes = capes.map { Cape(it.id, it.name, it.id == c.id, it.picture) }
                tried = null
            }
        }
    }
    if (kept.isNotEmpty()) Card {
        Heading(Icon.SKIN, t("Twoje skiny", "Your skins"))
        for (k in kept) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = t("Pokaż", "Show")) { picked = k.skin; pickedName = null }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    SkinView(k.skin, Modifier.width(48.dp).height(80.dp), turning = false)
                    Text(k.name, fontWeight = FontWeight.Bold)
                }
                Tool(Icon.EDIT, t("Zmień nazwę: ${k.name}", "Rename: ${k.name}")) { newName = k.name; renamed = if (renamed == k.file) null else k.file }
                Tool(Icon.DELETE, t("Usuń: ${k.name}", "Delete: ${k.name}")) { forget = k }
            }
            if (renamed == k.file) {
                Field(newName, t("Nazwa", "Name")) { newName = it.take(40) }
                Primary(t("Zapisz", "Save"), Modifier.fillMaxWidth()) { Skins.rename(this@SkinOf, k.file, newName); renamed = null; round++ }
            }
        }
    }
    forget?.let { k ->
        Dialog(
            t("Usunąć skin „${k.name}”?", "Delete the skin “${k.name}”?"), t("Zniknie z telefonu. Konto, które go nosi, dalej go ma.", "It will be gone from the phone. An account that wears it still has it."),
            t("Usuń", "Delete"), { forget = null; Skins.forget(this, k); round++ }, t("Anuluj", "Cancel"), { forget = null },
        )
    }
}

/** The session of this very account: the player may have chosen another one in the meantime. */
private fun MainActivity.fresh(who: Account) = if (who.offline) throw Problem(t("Skin można zmienić tylko na koncie Microsoft.", "Only a Microsoft account can change its skin.")) else Accounts.fresh(this)?.takeIf { it.uuid == who.uuid }
    ?: throw Problem(t("Wybrane jest już inne konto. Spróbuj jeszcze raz.", "Another account is chosen now. Try again."))
