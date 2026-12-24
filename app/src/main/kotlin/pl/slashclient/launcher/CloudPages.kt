package pl.slashclient.launcher

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun mb(bytes: Long) = java.text.NumberFormat.getInstance().apply { maximumFractionDigits = 1 }.format(bytes / 1048576.0) + " MB"

private fun loader(j: JSONObject) = j.optString("loader").replaceFirstChar { it.uppercase() }

/** Profiles on the SlashClient account, and codes that give a profile to a friend. Everything goes out only when tapped. */
@Composable
internal fun MainActivity.CloudPage() = Page(t("Konto i kody", "Account and codes")) {
    val s = social ?: return@Page
    val state by s.state.collectAsState()
    val versions = remember { Install.versions(this@CloudPage) }
    var codes by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var pack by remember { mutableStateOf<ProfilePack.Pack?>(null) }
    var progress by remember { mutableStateOf("") }
    Awake()
    /** Downloads a pack and shows what is in it; nothing is added before the player says yes. */
    fun fetch(path: String, auth: Boolean) {
        progress = t("Pobieram…", "Downloading…")
        work(null) {
            val file = File(cacheDir, "profile.mrpack")
            Cloud.get(s, path, file, auth)
            try { pack = ProfilePack.open(file, versions) } finally { if (pack == null) file.delete() }
        }
    }
    if (working) Text(progress.ifEmpty { t("Chwila…", "One moment…") }, color = look.light)
    Chips(listOf(false to t("Na koncie", "On the account"), true to t("Kody", "Codes")), codes) { codes = it }
    if (codes) Card {
        Heading(Icon.IMPORT, t("Masz kod profilu?", "Got a profile's code?"))
        Note(t("Wpisz kod od znajomego, z telefonu albo z launchera na komputerze.", "Type a friend's code, from a phone or from the launcher on a PC."))
        Field(typed, t("Kod, np. ABCD-EFGH", "Code, like ABCD-EFGH")) { typed = it.take(200) }
        if (typed.isNotBlank()) Primary(t("Pobierz profil", "Get the profile"), Modifier.fillMaxWidth()) {
            val code = Cloud.code(typed)
            if (code == null) message = t("To nie wygląda na kod profilu. Ma 8 liter i cyfr.", "This does not look like a profile's code. It has 8 letters and digits.")
            else fetch("/v1/profile-shares/$code/file", false)
        }
    }
    if (!state.signedIn) SignInCard(s) else if (codes) Codes(s) { progress = it } else Kept(s, versions, "cloud" !in state.off, { progress = it }) { fetch("/v1/cloud-profiles/$it/file", true) }
    pack?.let { k -> AddPack(k, { pack = null }, { progress = it }) { typed = "" } }
}

// ---- on the account

@Composable
private fun MainActivity.Kept(s: Social, versions: List<String>, open: Boolean, progress: (String) -> Unit, fetch: (String) -> Unit) {
    val got = answerTo { s.call("GET", "/v1/cloud-profiles").also { it.getJSONArray("profiles") } }
    if (got.status == 404) return Card { Note(t("Ten serwer nie przechowuje profili.", "This server does not keep profiles.")) }
    val all = got.value ?: return Waiting(got)
    val list = all.list("profiles")
    val limits = all.optJSONObject("limits") ?: JSONObject()
    val there = list.map { it.getString("id") }.toSet()
    var drop by remember { mutableStateOf<JSONObject?>(null) }
    var clash by remember { mutableStateOf<Profile?>(null) }
    val here = remember(got) { Profiles.visible(this).map { it to CloudLink.of(it) } }
    var choosing by remember { mutableStateOf<Profile?>(null) }
    fun keep(p: Profile, force: Boolean) {
        progress(t("Pakuję i wysyłam…", "Packing and sending…"))
        var other = false
        work(null, after = { got.read(); if (other) clash = p }) {
            try {
                Cloud.keep(s, p, there, limits.optLong("maxBytes"), cacheDir, Build.MODEL, force) { f -> Cloud.pack(this, p, f) }
                message = t("Profil „${p.name}” jest na koncie. Pobierzesz go na komputerze i na innym telefonie.", "The profile “${p.name}” is on your account. You can get it on a PC and on another phone.")
            } catch (e: SocialError) {
                if (e.code == "cloud_conflict") other = true else throw e
            }
        }
    }
    Card {
        Heading(Icon.CLOUD, t("Na koncie: ${list.size} z ${limits.optInt("maxProfiles")}", "On the account: ${list.size} of ${limits.optInt("maxProfiles")}"))
        Note(t("Zajęte: ${mb(limits.optLong("used"))} z ${mb(limits.optLong("quotaBytes"))}. Pobranie zawsze tworzy nowy profil, a Twoje zostają bez zmian.", "Used: ${mb(limits.optLong("used"))} of ${mb(limits.optLong("quotaBytes"))}. A download always makes a new profile, and yours stay as they are."))
        for (c in list) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val own = Loader.entries.firstOrNull { it.word == c.optString("loader") }
            val fits = c.optString("gameVersion") in versions && (own?.may(c.optString("gameVersion")) ?: true)
            Column(Modifier.weight(1f)) {
                Text(c.optString("name"), fontWeight = FontWeight.Bold)
                Note(listOf("Minecraft ${c.optString("gameVersion")} ${loader(c)}", mb(c.optLong("size")), c.optString("device"), ago(c.optLong("updatedAt"))).filter { it.isNotBlank() }.joinToString(" · "))
                if (!fits) Text(Install.unsupported(c.optString("gameVersion"), versions) ?: Modpacks.tooOld(own!!, c.optString("gameVersion")).message!!, color = Gold)
            }
            if (fits) Tool(Icon.IMPORT, t("Pobierz: ${c.optString("name")}", "Get: ${c.optString("name")}"), look.light) { fetch(c.getString("id")) }
            Tool(Icon.DELETE, t("Usuń z konta: ${c.optString("name")}", "Delete from the account: ${c.optString("name")}")) { drop = c }
        }
    }
    if (open) Card {
        Heading(Icon.EXPORT, t("Zapisz na koncie", "Keep on the account"))
        Note(t("Mody, ich ustawienia, opcje gry i lista serwerów. Światy zostają na telefonie.", "Mods, their settings, the game's options and the server list. Worlds stay on the phone."))
        for ((p, link) in here) {
            val on = link != null && link.id in there
            var auto by remember(got) { mutableStateOf(link?.auto == true) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, fontWeight = FontWeight.Bold)
                    Note("Minecraft ${p.version}" + if (link == null || link.skip.isEmpty()) "" else t(" · pomijane: ${link.skip.size}", " · left out: ${link.skip.size}"))
                    if (on && link!!.clash) Text(t("Kopia zmieniła się na innym urządzeniu.", "The copy was changed on another device."), color = Gold, fontSize = 13.sp)
                }
                Tool(Icon.CONFIGS, t("Co pomijać: ${p.name}", "What to leave out: ${p.name}")) { choosing = p }
                TextButton({ keep(p, false) }) { Text(if (!on) t("Zapisz", "Keep") else t("Zaktualizuj", "Update")) }
            }
            if (on) Toggle(t("Zapisuj zmiany sam, przez Wi-Fi", "Keep changes by itself, over Wi-Fi"), auto) { auto = it; (CloudLink.of(p) ?: link!!).copy(auto = it).save(p) }
        }
    }
    choosing?.let { p -> LeaveOut(p) { choosing = null; got.read() } }
    drop?.let { c ->
        val name = c.optString("name")
        Dialog(
            t("Usunąć „$name” z konta?", "Delete “$name” from the account?"), t("Profile na telefonie i na komputerze zostają. Kopii na koncie nie da się przywrócić.", "Profiles on the phone and on a PC stay. The copy on the account cannot be brought back."),
            t("Usuń", "Delete"), { drop = null; talk(after = got.read) { it.call("DELETE", "/v1/cloud-profiles/${c.getString("id")}") } }, t("Anuluj", "Cancel"), { drop = null },
        )
    }
    clash?.let { p ->
        Dialog(
            t("Zastąpić kopię na koncie?", "Replace the copy on the account?"),
            t("Kopia profilu „${p.name}” zmieniła się na innym urządzeniu od ostatniego wysłania stąd. Jeśli ją zastąpisz, tamte zmiany znikną z konta. Możesz ją najpierw pobrać jako nowy profil.", "The copy of “${p.name}” was changed on another device since it was last sent from here. If you replace it, those changes are gone from the account. You can first get it as a new profile."),
            t("Zastąp", "Replace"), { clash = null; keep(p, true) }, t("Anuluj", "Cancel"), { clash = null },
        )
    }
}

/** What of a profile stays home when it goes to the account. */
@Composable
private fun MainActivity.LeaveOut(p: Profile, close: () -> Unit) {
    var skip by remember { mutableStateOf(CloudLink.of(p)?.skip.orEmpty()) }
    val all by produceState<Map<String, List<Pair<String, Long>>>?>(null) { value = withContext(Dispatchers.IO) { ProfilePack.choices(p) } }
    Form(t("Co zapisać z „${p.name}”", "What to keep of “${p.name}”"), t("Zapisz", "Save"), { (CloudLink.of(p) ?: CloudLink("", 0)).copy(skip = skip).save(p); close() }, close) {
        Note(t("Wyłączone rzeczy zostają na telefonie i nie trafiają do kopii na koncie.", "What is off stays on the phone and does not go into the copy on the account."))
        if (all == null) Note(t("Wczytuję…", "Loading…"))
        for ((folder, files) in all.orEmpty()) {
            if (folder.isNotEmpty()) Toggle(
                when (folder) { "mods" -> t("Mody", "Mods"); "resourcepacks" -> t("Paczki zasobów", "Resource packs"); "shaderpacks" -> t("Shadery", "Shaders"); "config" -> t("Ustawienia modów", "Mods' settings"); else -> folder } + " (${mb(files.sumOf { it.second })})",
                folder !in skip,
            ) { on -> skip = if (on) skip - folder else skip + folder }
            if (folder !in skip) for ((path, size) in files) Row(Modifier.padding(start = if (folder.isEmpty()) 0.dp else 14.dp)) {
                Toggle(when (path) { "options.txt" -> t("Opcje gry", "The game's options"); "servers.dat" -> t("Lista serwerów", "The server list"); else -> path.substringAfter('/') } + if (size >= 100_000) " · ${mb(size)}" else "", path !in skip) { on -> skip = if (on) skip - path else skip + path }
            }
        }
    }
}

// ---- by a code

@Composable
private fun MainActivity.Codes(s: Social, progress: (String) -> Unit) {
    val got = answerTo { s.call("GET", "/v1/profile-shares").also { it.getJSONArray("shares") } }
    var p by remember { mutableStateOf(profile) }
    var worlds by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var servers by remember { mutableStateOf(false) }
    // files that may hold a password, and those the player lets go anyway
    var risky by remember(p, options) { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    var allowed by remember(p, options) { mutableStateOf(emptySet<String>()) }
    var drop by remember { mutableStateOf<JSONObject?>(null) }
    fun copy(code: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", Cloud.shown(code)))
    if (got.status == 404) return Card { Note(t("Ten serwer nie udostępnia profili kodem.", "This server does not share profiles by a code.")) }
    val all = got.value ?: return Waiting(got)
    val limits = all.optJSONObject("limits") ?: JSONObject()
    Card {
        Heading(Icon.SHARE, t("Udostępnij profil kodem", "Share a profile by a code"))
        Chips(Profiles.visible(this@Codes).map { it to it.name }, p) { p = it }
        Note(t("Pójdą mody i ich ustawienia. Każdy, kto ma kod, może pobrać kopię. Kod działa ${limits.optInt("days")} dni.", "Mods and their settings go. Anyone with the code can get a copy. The code works for ${limits.optInt("days")} days."))
        Toggle(t("Także światy", "Worlds too"), worlds) { worlds = it }
        Toggle(t("Także opcje gry", "The game's options too"), options) { options = it }
        Toggle(t("Także lista serwerów", "The server list too"), servers) { servers = it }
        if (risky.isNotEmpty()) {
            Text(t("W tych plikach mogą być hasła albo tokeny, więc zostaną na telefonie. Włącz te, które na pewno można dać innym.", "These files may hold passwords or tokens, so they stay on the phone. Turn on those that are surely fine to give to others."), color = Gold)
            for ((file, keys) in risky) Toggle((if (file == ProfilePack.SETTINGS) t("Dodatkowe argumenty Javy", "More Java arguments") else file) + "\n" + keys.joinToString().ifEmpty { t("za duży, żeby go sprawdzić", "too big to check") }, file in allowed) { allowed = if (it) allowed + file else allowed - file }
        }
        Primary(t("Utwórz kod", "Make a code"), Modifier.fillMaxWidth()) {
            progress(t("Pakuję i wysyłam…", "Packing and sending…"))
            work(null, after = got.read) {
                val found = ProfilePack.risky(p, options)
                if (!risky.keys.containsAll(found.keys)) {
                    // the player looks at the list first; a second tap sends
                    risky = found
                    message = t("Sprawdź listę plików, w których mogą być hasła, i dotknij jeszcze raz.", "Look at the list of files that may hold passwords, and tap again.")
                } else {
                    val code = Cloud.share(s, p, limits.optLong("maxBytes"), cacheDir) { f ->
                        ProfilePack.write(p, Loaders.version(this@Codes, p), worlds, f.outputStream(), options, servers, found.keys - allowed, links = ProfilePack::modrinth)
                    }
                    runOnUiThread { copy(code) }
                    message = t("Kod profilu „${p.name}”: ${Cloud.shown(code)}. Jest już skopiowany.", "The code of “${p.name}”: ${Cloud.shown(code)}. It is copied already.")
                }
            }
        }
    }
    val list = all.list("shares")
    if (list.isNotEmpty()) Card {
        Heading(Icon.KEY, t("Twoje kody", "Your codes"))
        for (c in list) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val code = c.getString("code")
            Column(Modifier.weight(1f)) {
                Text(Cloud.shown(code), color = Gold, fontWeight = FontWeight.Bold)
                Note("${c.optString("name")} · Minecraft ${c.optString("gameVersion")} · ${mb(c.optLong("size"))}")
                Note(t("Pobrania: ${c.optInt("downloads")} · działa do ", "Downloads: ${c.optInt("downloads")} · works until ") + DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(c.optLong("expiresAt"))))
            }
            Tool(Icon.COPY, t("Kopiuj kod", "Copy the code")) { copy(code); message = t("Kod skopiowany.", "The code is copied.") }
            Tool(Icon.SHARE, t("Wyślij kod", "Send the code")) { send(t("Mój profil „${c.optString("name")}” w SlashClient: ${Cloud.shown(code)}", "My profile “${c.optString("name")}” in SlashClient: ${Cloud.shown(code)}")) }
            Tool(Icon.DELETE, t("Usuń kod", "Delete the code")) { drop = c }
        }
    }
    drop?.let { c ->
        Dialog(
            t("Usunąć kod ${Cloud.shown(c.getString("code"))}?", "Delete the code ${Cloud.shown(c.getString("code"))}?"), t("Nikt więcej nie pobierze nim profilu. Kto już pobrał, ten ma swoją kopię.", "Nobody else can get the profile with it. Those who did keep their copy."),
            t("Usuń", "Delete"), { drop = null; talk(after = got.read) { it.call("DELETE", "/v1/profile-shares/${c.getString("code")}") } }, t("Anuluj", "Cancel"), { drop = null },
        )
    }
}
