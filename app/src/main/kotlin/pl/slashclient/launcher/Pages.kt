package pl.slashclient.launcher

import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.URL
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
            } catch (e: java.io.IOException) {
                null
            }
        }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).glass(10.dp, Well)) { picture?.let { Image(it, null, Modifier.matchParentSize()) } }
}

// ---- profiles

@Composable
internal fun MainActivity.ProfilesPage() = Page(t("Profile", "Profiles")) {
    var round by remember { mutableIntStateOf(0) }
    val versions = remember { Install.versions(this@ProfilesPage) }
    val all = remember(round, chosen) { Profiles.all(filesDir, versions) }
    var name by remember { mutableStateOf("") }
    var version by remember { mutableStateOf(versions.first()) }
    var renamed by remember { mutableStateOf<Profile?>(null) }
    var newName by remember { mutableStateOf("") }
    var erase by remember { mutableStateOf<Profile?>(null) }
    Text(t("Każdy profil ma osobne światy, mody i ustawienia.", "Every profile has its own worlds, mods and settings."), color = Muted, fontSize = 13.sp)
    for (p in all.filter { !it.deleted }) Card {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(role = Role.RadioButton) { choose(p) }) {
                Text(p.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (p == profile) look.light else Ink)
                Text(if (p == profile) t("Minecraft ${p.version} · wybrany", "Minecraft ${p.version} · chosen") else "Minecraft ${p.version}", color = Muted, fontSize = 13.sp)
            }
            Tool(Icon.EDIT, t("Zmień nazwę: ${p.name}", "Rename: ${p.name}")) { newName = p.name; renamed = p }
            Tool(Icon.DELETE, t("Usuń: ${p.name}", "Delete: ${p.name}")) {
                if (!busy()) {
                    Profiles.delete(p)
                    if (p == profile) choose(Profiles.current(this@ProfilesPage))
                    round++
                    message = t("Profil „${p.name}” jest usunięty. Światy zostały w telefonie, przywrócisz go na dole tej strony.", "The profile “${p.name}” is removed. Its worlds are still on the phone; you can bring it back at the bottom of this page.")
                }
            }
        }
        if (renamed == p) {
            Field(newName, t("Nazwa", "Name")) { newName = it.take(40) }
            Primary(t("Zapisz", "Save"), Modifier.fillMaxWidth()) {
                val now = Profiles.rename(p, newName)
                if (p == profile) chosen = now
                renamed = null
                round++
            }
        }
    }
    Card {
        Heading(Icon.ADD, t("Nowy profil", "New profile"))
        Field(name, t("Nazwa", "Name")) { name = it.take(40) }
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            for (v in versions) Text(
                v, color = if (v == version) Ink else Muted, fontWeight = FontWeight.Bold,
                modifier = Modifier.glass(24.dp, if (v == version) look.accent.copy(alpha = .25f) else Glass, if (v == version) look.accent.copy(alpha = .6f) else GlassEdge)
                    .clickable(role = Role.RadioButton) { version = v }.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        Primary(t("Utwórz", "Create"), Modifier.fillMaxWidth()) {
            if (!busy()) {
                choose(Profiles.create(filesDir, name, version))
                screen = MainActivity.Screen.HOME
            }
        }
    }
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
            t("Usunąć na zawsze?", "Erase for good?"), t("Światy, mody i ustawienia profilu „${p.name}” znikną z telefonu. Tego nie da się cofnąć.", "The worlds, mods and settings of “${p.name}” will be gone from the phone. This cannot be undone."),
            t("Usuń na zawsze", "Erase"), { erase = null; work(null, after = { round++ }) { Profiles.erase(filesDir, p) } }, t("Anuluj", "Cancel"), { erase = null },
        )
    }
}

// ---- mods

@Composable
internal fun MainActivity.ModsPage() = Page(t("Mody", "Mods")) {
    var round by remember { mutableIntStateOf(0) }
    val mods by produceState(emptyList<Mod>(), round, chosen) { value = withContext(Dispatchers.IO) { Mods.list(profile) } }
    val added by produceState(emptySet<String>(), round, chosen) { value = withContext(Dispatchers.IO) { Mods.projects(profile) } }
    var query by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf("") }
    var pages by remember { mutableIntStateOf(1) }
    var found by remember { mutableStateOf<List<Found>?>(null) }
    var trouble by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Mod?>(null) }
    LaunchedEffect(asked, pages, version) {
        trouble = false
        if (pages == 1) found = null
        try {
            val more = withContext(Dispatchers.IO) { Mods.search(asked, version, (pages - 1) * 20) }
            found = (found.orEmpty() + more).distinctBy { it.project }
        } catch (e: java.io.IOException) {
            trouble = true
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work(t("Mod dodany.", "Mod added."), after = { round++ }) {
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "mod.jar"
            Mods.add(this@ModsPage, profile, name) { contentResolver.openInputStream(uri)!! }
        }
    }
    Text(t("Mody z profilu „${profile.name}” (Minecraft $version, Fabric). Mody pisane tylko pod komputer mogą nie ruszyć na telefonie.", "Mods of the profile “${profile.name}” (Minecraft $version, Fabric). Mods written only for computers may not start on a phone."), color = Muted, fontSize = 13.sp)
    if (mods.isNotEmpty()) Card {
        Heading(Icon.MODS, t("Dodane", "Added"))
        for (m in mods) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.name, fontWeight = FontWeight.Bold, color = if (m.on) Ink else Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(m.version, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Tool(Icon.DELETE, t("Usuń: ${m.name}", "Delete: ${m.name}")) { remove = m }
            Switch(
                m.on, { on -> work(null, after = { round++ }) { Mods.turn(m, on) } }, Modifier.semantics { contentDescription = m.name },
                colors = SwitchDefaults.colors(Color.White, look.accent, uncheckedThumbColor = Color.White, uncheckedTrackColor = Color.White.copy(alpha = .1f), uncheckedBorderColor = Color.Transparent),
            )
        }
    }
    Item(Icon.IMPORT, t("Dodaj mod z pliku", "Add a mod from a file"), t("Plik .jar z telefonu", "A .jar file on the phone")) { pick.launch(arrayOf("*/*")) }
    Card {
        Heading(Icon.SEARCH, t("Szukaj na Modrinth", "Search on Modrinth"))
        Field(query, t("Nazwa moda", "Name of a mod"), onDone = { pages = 1; asked = query }) { query = it }
        val list = found
        when {
            trouble -> Text(t("Nie udało się połączyć z Modrinth. Sprawdź internet i szukaj jeszcze raz.", "Modrinth could not be reached. Check your connection and search again."), color = Bad)
            list == null -> Text(t("Szukam…", "Searching…"), color = Muted)
            list.isEmpty() -> Text(t("Nic nie znaleziono dla Minecrafta $version.", "Nothing found for Minecraft $version."), color = Muted)
        }
        for (f in list.orEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Remote(f.icon, Modifier.size(44.dp))
            Column(Modifier.weight(1f)) {
                Text(f.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(f.text, color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (f.project in added) Icon(Icon.DONE, look.light)
            else Tool(Icon.ADD, t("Dodaj: ${f.title}", "Add: ${f.title}"), look.light) { work(t("Dodano: ${f.title}.", "Added: ${f.title}."), after = { round++ }) { Mods.install(this@ModsPage, profile, f.project) } }
        }
        if (list != null && list.size >= pages * 20 - 1) Item(Icon.DOWN, t("Pokaż więcej", "Show more"), "") { pages++ }
        if (working) Text(t("Pobieranie…", "Downloading…"), color = look.light)
    }
    remove?.let { m ->
        Dialog(t("Usunąć mod?", "Delete the mod?"), m.name, t("Usuń", "Delete"), { remove = null; work(null, after = { round++ }) { m.file.delete() } }, t("Anuluj", "Cancel"), { remove = null })
    }
}

// ---- skin

@Composable
internal fun MainActivity.SkinPage() = Page("Skin") {
    var round by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<Skin?>(null) }
    var worn by remember { mutableStateOf<Skin?>(null) }
    var note by remember { mutableStateOf(t("Wczytuję…", "Loading…")) }
    val kept by produceState(emptyList<Skin>(), round) { value = withContext(Dispatchers.IO) { Skins.kept(this@SkinPage) } }
    LaunchedEffect(account?.uuid) {
        val a = account
        note = try {
            if (a != null && worn == null) worn = withContext(Dispatchers.IO) { Skins.current(a) }
            if (a == null) t("Zaloguj się, żeby zobaczyć swój skin.", "Sign in to see your skin.") else t("To konto ma domyślny skin.", "This account has the default skin.")
        } catch (e: java.io.IOException) {
            t("Nie udało się wczytać skina. Sprawdź internet.", "Your skin could not be loaded. Check your connection.")
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work(null, always = true) {
            val png = contentResolver.openInputStream(uri)!!.use { i -> ByteArray(Skin.MAX + 1).let { b -> var n = 0; while (n < b.size) { val k = i.read(b, n, b.size - n); if (k < 0) break; n += k }; b.copyOf(n) } }
            if (png.size > Skin.MAX) throw Problem(t("Plik skina jest za duży (najwyżej 24 KB).", "The skin file is too big (24 KB at most)."))
            picked = Skin(png, Skin.looksSlim(png))
        }
    }
    val shown = picked ?: worn
    Card {
        if (shown != null) SkinView(shown, Modifier.fillMaxWidth().height(320.dp)) else Text(note, color = Muted)
        if (shown != null) Text(if (picked != null) t("Podgląd. Obróć palcem.", "Preview. Turn it with a finger.") else t("Twój skin. Obróć palcem.", "Your skin. Turn it with a finger."), color = Muted, fontSize = 13.sp)
    }
    picked?.let { p ->
        Choice(Icon.SKIN, t("Ręce", "Arms"), t("Wybierz te, pod które skin był rysowany.", "Pick the ones the skin was drawn for."), listOf(false to t("Zwykłe", "Classic"), true to t("Cienkie", "Slim")), p.slim) { picked = Skin(p.png, it) }
        Primary(if (working) t("Zapisuję…", "Saving…") else t("Ustaw ten skin", "Wear this skin"), Modifier.fillMaxWidth()) {
            if (account == null) signIn() else work(t("Skin ustawiony. W grze zobaczysz go po ponownym wejściu.", "Skin set. You will see it in the game when you join again."), always = true, after = { round++ }) {
                val a = Accounts.fresh(this@SkinPage)!!
                Skins.upload(this@SkinPage, a, p)
                worn = p
                picked = null
            }
        }
    }
    Item(Icon.IMPORT, t("Wybierz plik ze skinem", "Pick a skin file"), t("PNG 64×64 albo 64×32", "PNG of 64×64 or 64×32")) { pick.launch(arrayOf("image/png")) }
    if (kept.isNotEmpty()) Card {
        Heading(Icon.UNDO, t("Poprzednie skiny", "Skins worn before"))
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            for (s in kept) SkinView(s, Modifier.width(72.dp).height(120.dp).glass(10.dp, Well).clickable(role = Role.Button, onClickLabel = t("Pokaż", "Show")) { picked = s }, turning = false)
        }
    }
}
