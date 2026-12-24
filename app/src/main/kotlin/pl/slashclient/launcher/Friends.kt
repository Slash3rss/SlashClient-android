package pl.slashclient.launcher

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.ui.viewinterop.AndroidView
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import org.json.JSONException
import org.json.JSONObject

internal val Online = Color(0xFF22C55E)

/** What was typed and not sent, by conversation: turning the phone or a look elsewhere keeps it. */
internal val drafts = mutableStateMapOf<String, String>()

/** Once, when the launcher opens: the session goes on, and a tapped notification leads to its conversation. */
internal fun MainActivity.startSocial() {
    lifecycleScope.launch {
        social = withContext(Dispatchers.IO) { Social.of(this@startSocial).also { it.start() } }
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) { social?.run { front = true; hurry() } }
            override fun onPause(owner: LifecycleOwner) { social?.front = false }
        })
    }
    fun follow(i: Intent) {
        val id = i.getStringExtra("chat") ?: return
        // once: the same intent comes again when Android makes the screen anew
        i.removeExtra("chat")
        if (id.isEmpty()) screen = MainActivity.Screen.FRIENDS
        else if (id == Communities.PLACE) screen = MainActivity.Screen.COMMUNITIES
        else if (Regex("[\\w-]+/[\\w-]+").matches(id)) openRoom(id.substringBefore('/'), id.substringAfter('/'))
        // any app can send this, and the id becomes part of an address
        else if (Regex("[\\w-]+").matches(id)) openChat(id, i.getBooleanExtra("group", false))
    }
    follow(intent)
    addOnNewIntentListener(::follow)
}

internal fun MainActivity.openChat(id: String, group: Boolean) {
    chat = id to group
    screen = MainActivity.Screen.CHAT
}

/** Work with the friends server; the game may run meanwhile. */
internal fun MainActivity.talk(done: String? = null, after: () -> Unit = {}, job: (Social) -> Unit) = social?.let { s -> work(done, always = true, after = after) { job(s) } } ?: Unit

private fun MainActivity.signInFriends(link: Boolean = false) = talk { s ->
    // the player tapped it: nothing signs in by itself
    val a = Accounts.fresh(this)?.takeIf { !it.offline } ?: throw Problem(t("Do tego potrzebne jest konto Microsoft. Wybierz je albo dodaj w „Konta”.", "This needs a Microsoft account. Choose or add one in “Accounts”."))
    s.signInMinecraft(a)
    if (!link) runOnUiThread { askNotes() }
}

internal fun MainActivity.askNotes() {
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
}

private fun legal(doc: String) = when (doc) {
    "privacy" -> t("/polityka-prywatnosci", "/privacy")
    "support-terms" -> t("/wsparcie/regulamin", "/support/terms")
    else -> t("/regulamin", "/terms")
}

internal fun statusName(s: String) = when (s) {
    "away" -> t("Zaraz wracam", "Away")
    "busy" -> t("Nie przeszkadzać", "Do not disturb")
    "invisible" -> t("Niewidoczny", "Invisible")
    else -> t("Dostępny", "Online")
}

@Composable
private fun MainActivity.link(text: String, url: String) = buildAnnotatedString {
    withLink(LinkAnnotation.Clickable(url, TextLinkStyles(SpanStyle(look.light, textDecoration = TextDecoration.Underline))) { open(url) }) { append(text) }
}

@Composable
internal fun Note(text: String) = Text(text, color = Muted, fontSize = 13.sp)

/** A face with a dot saying whether they are there. */
@Composable
internal fun MainActivity.Face(p: Person, dot: Color? = null) = Box(Modifier.size(44.dp)) {
    val url = if (Regex("/v1/head/[0-9a-f]{32}").matches(p.avatar)) social?.server + p.avatar
        else p.avatar.takeIf { Regex("https://(cdn\\.discordapp\\.com|lh3\\.googleusercontent\\.com|avatars\\.githubusercontent\\.com)/.*").matches(it) }
    if (url != null) Remote(url, Modifier.size(40.dp))
    else Box(Modifier.size(40.dp).glass(10.dp, Well), Alignment.Center) { Text(p.name.take(1).uppercase(), color = Muted, fontWeight = FontWeight.Bold) }
    if (dot != null) Box(Modifier.align(Alignment.BottomEnd).size(14.dp).clip(CircleShape).background(Panel).padding(2.dp).clip(CircleShape).background(dot))
}

private fun Friend.dot() = when {
    offline -> Faint
    playing -> Color(0xFF60A5FA)
    presence.optString("status") == "away" -> Gold
    presence.optString("status") == "busy" -> Color(0xFFEF4444)
    else -> Online
}

@Composable
internal fun MainActivity.PersonRow(p: Person, line: String, dot: Color? = null, unread: Int = 0, onClick: (() -> Unit)? = null, tools: @Composable RowScope.() -> Unit = {}) = Row(
    // no rounder than the picture, whose corners it would cut off
    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }.padding(vertical = 4.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Face(p, dot)
    Column(Modifier.weight(1f)) {
        Nick(p.name, (p as? Friend)?.rank, (p as? Friend)?.clan.orEmpty())
        Text(line, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Unread(unread)
    tools()
}

@Composable
internal fun RowScope.Names(name: String, line: String) = Column(Modifier.weight(1f)) {
    Text(name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(line, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun MainActivity.Unread(n: Int) {
    if (n > 0) Text(if (n > 99) "99+" else "$n", Modifier.clip(CircleShape).background(look.accent).padding(horizontal = 8.dp, vertical = 2.dp), Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
}

/** Names to tick. */
@Composable
internal fun Picks(people: List<Person>, picked: Set<String>, set: (Set<String>) -> Unit) {
    for (p in people) Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { set(if (p.id in picked) picked - p.id else picked + p.id) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(p.id in picked, null, Modifier.padding(12.dp))
        Text(p.name)
    }
}

// ---- the list

@Composable
internal fun MainActivity.FriendsPage() = Page(t("Znajomi", "Friends")) {
    val s = social ?: return@Page
    val state by s.state.collectAsState()
    if (!state.signedIn) return@Page SignInCard(s)
    var query by remember { mutableStateOf("") }
    var grouping by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    val me = state.me
    Card {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val clan by s.clans.state.collectAsState()
            if (me != null) OwnFace(me, state)
            Column(Modifier.weight(1f)) {
                Nick(me?.name ?: "SlashClient", me?.rank, clan?.clan?.takeUnless { it.tagHidden }?.tag.orEmpty())
                Text(if (state.connected) "@${me?.handle} · ${statusName(state.status)}" else t("Łączenie…", "Connecting…"), color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Tool(Icon.SETTINGS, t("Konto i czat", "Account and chat")) { screen = MainActivity.Screen.ACCOUNT }
        }
    }
    for (n in state.notices) Card {
        val what = when (n.doc) {
            "privacy" -> t("Zaktualizowaliśmy politykę prywatności", "We updated the privacy policy")
            "support-terms" -> t("Zaktualizowaliśmy regulamin wsparcia", "We updated the support terms")
            else -> t("Zaktualizowaliśmy regulamin", "We updated the terms")
        }
        Text(if (n.note.isEmpty()) "$what." else "$what: ${n.note}")
        Row {
            TextButton({ open(s.server + legal(n.doc)) }) { Text(t("Zobacz zmiany", "See the changes")) }
            TextButton({ talk { it.noticeSeen(n) } }) { Text("OK", color = Muted) }
        }
    }
    if (state.keys?.revoked == true) RevokedCard()
    val clans by s.clans.state.collectAsState()
    val communities by s.communities.state.collectAsState()
    if (state.incoming.isNotEmpty()) Card {
        Heading(Icon.INVITE, t("Zaproszenia", "Invitations"))
        for (p in state.incoming) PersonRow(p, "@${p.handle}") {
            Tool(Icon.DONE, t("Przyjmij: ${p.name}", "Accept: ${p.name}"), look.light) { talk(t("${p.name} jest teraz Twoim znajomym.", "${p.name} is now your friend.")) { it.accept(p) } }
            Tool(Icon.CLOSE, t("Odrzuć: ${p.name}", "Decline: ${p.name}")) { talk { it.decline(p) } }
            if (state.blocked != null) Tool(Icon.BLOCK, t("Zablokuj: ${p.name}", "Block: ${p.name}")) {
                sure = Triple(t("Zablokować ${p.name}?", "Block ${p.name}?"), t("Ta osoba nie zaprosi Cię ponownie. Odblokować możesz na dole tej strony.", "They cannot invite you again. You can unblock them at the bottom of this page.")) { talk { it.blockInvite(p) } }
            }
        }
    }
    Suggestions(state)
    val nick = query.trim().removePrefix("@")
    Field(query, t("Szukaj albo wpisz nick, żeby zaprosić", "Search, or type a nick to invite")) { query = it.take(32) }
    if (nick.isNotEmpty() && state.friends.none { it.handle.equals(nick, true) }) Item(Icon.INVITE, t("Zaproś @$nick", "Invite @$nick"), t("Nick w SlashClient", "A SlashClient nick")) {
        talk {
            val friends = it.invite(nick)
            query = ""
            message = if (friends) t("Jesteście teraz znajomymi.", "You are friends now.") else t("Wysłano zaproszenie do $nick.", "Invited $nick.")
        }
    }
    val friends = state.friends.filter { it.name.contains(nick, true) || it.handle.contains(nick, true) }
        .sortedWith(compareBy<Friend> { if (it.playing) 0 else if (it.offline) 3 else if (it.dot() == Online) 1 else 2 }.thenByDescending { it.lastAt }.thenBy { it.name.lowercase() })
    Card {
        Heading(Icon.FRIENDS, t("Znajomi · ${state.friends.count { !it.offline }} online", "Friends · ${state.friends.count { !it.offline }} online"))
        if (state.friends.isEmpty()) Note(t("Nie masz jeszcze znajomych. Wpisz nick powyżej, żeby kogoś zaprosić.", "You have no friends yet. Type a nick above to invite someone."))
        for (f in friends) PersonRow(
            f, if (f.id in state.typing) t("pisze…", "typing…") else f.line(), f.dot(), f.unread, { openChat(f.id, false) },
        ) {
            f.stream?.let { st -> Text("LIVE", Modifier.clip(CircleShape).background(Color(0xFFDC2626)).clickable(onClickLabel = t("Oglądaj: ${st.name}", "Watch: ${st.name}")) { open(st.url) }.padding(horizontal = 10.dp, vertical = 6.dp), Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            if (f.muted) Icon(Icon.MUTED, Faint, 13.sp)
            FriendMenu(f, state)
        }
    }
    PartyCard(state)
    val groups = state.groups.filter { it.name.contains(nick, true) }.sortedByDescending { it.lastAt }
    if (groups.isNotEmpty() || state.newGroups && state.friends.isNotEmpty()) Card {
        Heading(Icon.GROUP, t("Grupy", "Groups"))
        for (g in groups) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { openChat(g.id, true) }.padding(vertical = 4.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.size(40.dp).glass(10.dp, Well), Alignment.Center) { Icon(if (g.clan) Icon.CLAN else Icon.GROUP, look.light) }
            Names(g.name, g.members.joinToString { it.name })
            Unread(g.unread)
            if (g.unread > 0) More(t("Więcej: ${g.name}", "More: ${g.name}"), listOf(Option(t("Oznacz jako przeczytane", "Mark as read")) { talk { it.read(g.id, true) } }))
        }
        if (grouping) {
            var name by remember { mutableStateOf("") }
            var picked by remember { mutableStateOf(emptySet<String>()) }
            Field(name, t("Nazwa grupy", "Group name")) { name = it.take(32) }
            Picks(state.friends, picked) { picked = it }
            Primary(t("Utwórz grupę", "Create the group"), Modifier.fillMaxWidth()) {
                if (name.isBlank() || picked.isEmpty()) message = t("Podaj nazwę i wybierz znajomych.", "Give a name and pick friends.")
                else talk { val id = it.newGroup(name.trim(), picked); grouping = false; openChat(id, true) }
            }
        } else if (state.newGroups && state.friends.isNotEmpty()) TextButton({ grouping = true }) { Text(t("Nowa grupa", "New group")) }
    }
    communities?.let { c -> Item(Icon.GROUP, t("Społeczności", "Communities") + (state.badges["communities"]?.takeIf { it > 0 }?.let { " ($it)" } ?: ""), c.list.joinToString { it.name }.ifEmpty { t("Duże czaty na wspólny temat", "Big chats about one thing") }) { screen = MainActivity.Screen.COMMUNITIES } }
    clans?.let { c -> Item(Icon.CLAN, t("Klan", "Clan") + if (c.invites.isEmpty()) "" else " (${c.invites.size})", c.clan?.let { "[${it.tag}] ${it.name}" } ?: t("Załóż klan albo przyjmij zaproszenie", "Start a clan or accept an invitation")) { screen = MainActivity.Screen.CLAN } }
    val invites = answerTo(state.rewards) { s.call("GET", "/v1/referrals") }
    if (invites.value?.optBoolean("enabled") == true) Item(Icon.GIFT, t("Poleć SlashClient", "Recommend SlashClient"), t("Twój kod i link; gdy znajomy pogra, oboje dostaniecie Iskry", "Your code and link; once a friend has played, you both get Sparks")) { straight(MainActivity.Screen.REWARDS) }
    if (state.outgoing.isNotEmpty()) Card {
        Heading(Icon.INVITE, t("Wysłane zaproszenia", "Invitations sent"))
        for (p in state.outgoing) PersonRow(p, "@${p.handle}") { Tool(Icon.CLOSE, t("Cofnij: ${p.name}", "Take back: ${p.name}")) { talk { it.decline(p) } } }
    }
    if (!state.blocked.isNullOrEmpty()) Card {
        Heading(Icon.BLOCK, t("Zablokowani", "Blocked"))
        for (p in state.blocked.orEmpty()) PersonRow(p, "@${p.handle}") { TextButton({ talk { it.unblock(p) } }) { Text(t("Odblokuj", "Unblock")) } }
    }
    sure?.let { (title, text, yes) -> Dialog(title, text, t("Tak", "Yes"), { sure = null; yes() }, t("Anuluj", "Cancel"), { sure = null }) }
    NewDevice(state)
}

@Composable
internal fun MainActivity.SignInCard(s: Social) = Card {
    Heading(Icon.FRIENDS, t("Znajomi w SlashClient", "Friends in SlashClient"))
    Text(t("Zaloguj się, żeby dodawać znajomych, widzieć, w co grają, i pisać do nich prosto z launchera. To osobne konto SlashClient: nie zmienia kont Minecraft, którymi grasz.", "Sign in to add friends, see what they are playing and message them right from the launcher. This is a separate SlashClient account: it does not change the Minecraft accounts you play with."), color = Muted)
    val a = account
    if (a != null) {
        Primary(if (working) t("Logowanie…", "Signing in…") else t("Zaloguj kontem Minecraft", "Sign in with Minecraft"), Modifier.fillMaxWidth()) { signInFriends() }
        Note(t("Jeśli nie masz jeszcze konta SlashClient, założymy je z nickiem ${a.name}. Zmienisz go później w ustawieniach konta.", "If you have no SlashClient account yet, we will make one with the nick ${a.name}. You can change it later in the account's settings."))
    } else {
        Note(t("Konto SlashClient loguje się razem z kontem Minecraft, więc najpierw zaloguj się kontem Microsoft.", "The SlashClient account signs in with your Minecraft account, so sign in with Microsoft first."))
        Primary(t("Zaloguj się", "Sign in"), Modifier.fillMaxWidth()) { signIn() }
    }
    val health by produceState<JSONObject?>(null) { value = withContext(Dispatchers.IO) { try { s.health() } catch (e: Problem) { null } } }
    LoginButtons(s, health)
    Text(
        buildAnnotatedString {
            append(t("Logując się, akceptujesz ", "By signing in you accept the "))
            append(link(t("Regulamin", "Terms"), s.server + legal("terms")))
            append(t(" i ", " and the "))
            append(link(t("Politykę prywatności", "Privacy policy"), s.server + legal("privacy")))
            append(".")
        },
        color = Muted, fontSize = 13.sp,
    )
    // a server run for tests signs in with a nick alone
    if (BuildConfig.DEBUG && health?.optBoolean("dev") == true) {
        var nick by remember { mutableStateOf("") }
        Field(nick, t("Nick (tryb testowy)", "Nick (test mode)")) { nick = it.take(16) }
        TextButton({ talk { it.signInTest(nick.trim()); runOnUiThread { askNotes() } } }) { Text(t("Zaloguj", "Sign in")) }
    }
}

// ---- one conversation

@Composable
internal fun MainActivity.ChatPage() {
    val s = social ?: return
    val (id, group) = chat ?: return
    val state by s.state.collectAsState()
    val friend = state.friends.find { it.id == id && !group }
    val g = state.groups.find { it.id == id && group }
    val open = state.chat?.takeIf { it.id == id && it.group == group }
    var trouble by remember(id) { mutableStateOf<String?>(null) }
    var members by remember(id) { mutableStateOf(false) }
    var plain by remember(id) { mutableStateOf<String?>(null) }
    // asked again when the connection is back: the account is known only then
    LaunchedEffect(id, group, state.me != null) {
        if (state.me != null) trouble = withContext(Dispatchers.IO) { try { s.openChat(id, group); null } catch (e: Problem) { e.message } }
    }
    DisposableEffect(id, group) { onDispose { s.closeChat() } }
    var editing by remember(id) { mutableStateOf<Message?>(null) }
    var pictures by remember(id) { mutableStateOf(false) }
    var edited by remember(id) { mutableStateOf("") }
    var sure by remember(id) { mutableStateOf<Sure?>(null) }
    val clan by s.clans.state.collectAsState()
    fun say(text: String, sent: () -> Unit = {}) = talk { try { it.send(id, group, text); sent() } catch (e: NoKeys) { plain = text } }
    Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp).padding(top = 14.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PageTitle(friend?.name ?: g?.name ?: t("Czat", "Chat")) }
            if (friend != null || g != null) Tool(Icon.IMAGE, t("Zdjęcia z rozmowy", "Pictures of this chat"), if (pictures) look.light else Muted) { pictures = !pictures; members = false }
            if (friend != null) FriendMenu(friend, state)
            if (g != null) Tool(Icon.GROUP, t("Kto jest w grupie", "Who is in the group"), if (members) look.light else Muted) { members = !members; pictures = false }
        }
        val line = when {
            !state.connected -> t("Łączenie…", "Connecting…")
            friend != null -> if (id in state.typing) t("${friend.name} pisze…", "${friend.name} is typing…") else friend.line()
            g != null -> t("Osób: ${g.members.size} · szyfrowane", "People: ${g.members.size} · encrypted")
            else -> t("Tej rozmowy już nie ma.", "This conversation is gone.")
        }
        Note(line)
        friend?.stream?.let { st -> Item(Icon.LIVE, st.title.ifEmpty { t("${friend.name} nadaje na żywo", "${friend.name} is live") }, listOf(st.platform, st.category, t("widzów: ${st.viewers}", "viewers: ${st.viewers}")).filter { it.isNotEmpty() }.joinToString(" · ")) { open(st.url) } }
        if (members && g != null) return@Column GroupCard(state, g)
        if (pictures) return@Column Column(Modifier.verticalScroll(rememberScrollState())) { MediaCard(id, group, state.me?.id) }
        if (open != null && open.messages.any { it.unreadable }) KeyNotice(state)
        val cannot = open?.cannotRead.orEmpty()
        if (cannot.isNotEmpty()) Note(t("Nie odczytają nowych wiadomości, bo mają launcher bez szyfrowania: ", "They cannot read new messages, because their launcher has no encryption: ") + cannot.joinToString())
        trouble?.let { Text(it, color = Bad) }
        val list = rememberLazyListState()
        val messages = open?.messages.orEmpty().asReversed()
        val newest = messages.firstOrNull()
        LaunchedEffect(newest?.id) { if (newest != null && (list.firstVisibleItemIndex < 3 || newest.from == state.me?.id)) if (calm) list.scrollToItem(0) else list.animateScrollToItem(0) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, reverseLayout = true, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)) {
            itemsIndexed(messages, { _, m -> m.id }) { i, m ->
                val role = clan?.clan?.takeIf { it.chat == id }?.members?.find { it.optString("id") == m.from }?.optString("role")
                Bubble(m, messages.getOrNull(i + 1), state, group, g, listOfNotNull(
                    if (open?.canEdit(m, state.me?.id) == true) Option(t("Edytuj", "Edit")) { editing = m; edited = m.text } else null,
                    if (open?.editMs != null && m.picture != null && m.from == state.me?.id) Option(t("Usuń zdjęcie", "Delete the picture"), true) {
                        sure = Sure(t("Usunąć zdjęcie?", "Delete the picture?"), t("Wiadomość zostanie z napisem „Zdjęcie usunięte”. Tego nie da się cofnąć.", "The message stays and says “Picture deleted”. This cannot be undone."), t("Usuń", "Delete")) { talk { it.deletePicture(open, m) } }
                    } else null,
                    if (open?.canDelete(m, state.me?.id, role) == true) Option(t("Usuń", "Delete"), true) {
                        sure = Sure(
                            t("Usunąć wiadomość?", "Delete the message?"), if (group) t("Zniknie u wszystkich w grupie. Tego nie da się cofnąć.", "It disappears for everyone in the group. This cannot be undone.") else t("Zniknie u Was obojga. Tego nie da się cofnąć.", "It disappears for both of you. This cannot be undone."),
                            t("Usuń", "Delete"),
                        ) { if (editing?.id == m.id) editing = null; talk { it.delete(open, m) } }
                    } else null,
                ))
            }
            if (open?.more == true) item("older") {
                LaunchedEffect(messages.size) { withContext(Dispatchers.IO) { try { s.older() } catch (e: Problem) { trouble = e.message } } }
                Note(t("Wczytuję wcześniejsze…", "Loading earlier ones…"))
            }
            if (open?.loaded == true && messages.isEmpty()) item { Note(t("Napisz pierwszą wiadomość.", "Write the first message.")) }
        }
        if (friend == null && g == null) return@Column
        val draft = drafts[id].orEmpty()
        var typed by remember(id) { mutableStateOf(0L) }
        val now = editing
        Composer(
            if (now != null) edited else draft,
            {
                if (now != null) edited = it.take(Social.MAX_TEXT)
                else {
                    drafts[id] = it.take(Social.MAX_TEXT)
                    if (!group && it.isNotEmpty() && System.currentTimeMillis() - typed > 3000) { typed = System.currentTimeMillis(); s.typing(id) }
                }
            },
            now?.let { t("Zmieniasz: ", "Changing: ") + it.text }, { editing = null }, state.gifs.takeIf { now == null },
            if (state.pictures && now == null) { uri -> sendPicture(id, group, uri) } else null, { say(it.message) },
        ) {
            if (now == null) say(draft.trim()) { if (drafts[id] == draft) drafts.remove(id) }
            else if (open != null) talk { it.edit(open, now, edited.trim()); editing = null }
        }
    }
    Ask(sure) { sure = null }
    plain?.let { text ->
        Dialog(
            t("Wysłać bez szyfrowania?", "Send without encryption?"),
            t("${friend?.name} ma starszy launcher, który nie zna szyfrowania. Tę wiadomość dałoby się odczytać na serwerze.", "${friend?.name} has an older launcher without encryption. This message could be read on the server."),
            t("Wyślij niezaszyfrowaną", "Send unencrypted"), { plain = null; talk { it.send(id, group, text, open = true); if (drafts[id]?.trim() == text) drafts.remove(id) } }, t("Nie wysyłaj", "Do not send"), { plain = null },
        )
    }
    NewDevice(state)
}

internal fun MainActivity.sendPicture(id: String, group: Boolean, uri: Uri, done: String? = null) = talk(done) { s ->
    val (jpeg, w, h) = packPicture(ImageDecoder.createSource(contentResolver, uri), s, s.mostPicture(id, group))
    try {
        s.sendPicture(id, group, jpeg, w, h)
    } catch (e: NoKeys) {
        throw Problem(t("Znajomy ma starszy launcher bez szyfrowania: zdjęcie nie zostało wysłane.", "Your friend has an older launcher without encryption: the picture was not sent."))
    }
}

/** A picture not bigger than `side`. */
internal fun readPicture(source: ImageDecoder.Source, side: Int): Bitmap = try {
    ImageDecoder.decodeBitmap(source) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = minOf(1f, side.toFloat() / maxOf(info.size.width, info.size.height))
        d.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
    }
} catch (e: java.io.IOException) {
    throw Problem(t("Nie udało się odczytać tego zdjęcia.", "This picture could not be read."))
}

/** Ready to send: a JPEG as big as the server takes, and its size. Made anew, so where and when it was taken stays on the phone. */
internal fun packPicture(source: ImageDecoder.Source, s: Social, most: Int = Social.MAX_PICTURE): Triple<ByteArray, Int, Int> {
    val (side, quality) = s.pictureLook()
    val picture = readPicture(source, side)
    val jpeg = (listOf(quality) + listOf(80, 70, 55).filter { it < quality }).firstNotNullOfOrNull { q ->
        ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray().takeIf { it.size <= most }
    } ?: throw SocialError("too_large", 0)
    return Triple(jpeg, picture.width, picture.height)
}

/** Joins the server an invitation or a party names, with the profile chosen now. */
internal fun MainActivity.join(server: String) {
    if (busy()) return
    screen = MainActivity.Screen.HOME // it shows the download and the start
    play(LastPlace(server, null).arguments)
}

/** The bubble of a message: its colour, and a tap or a long press for what can be done with it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MainActivity.Bubbled(mine: Boolean, modifier: Modifier, options: List<Option>, edge: Color = GlassEdge, content: @Composable ColumnScope.(menu: () -> Unit) -> Unit) = Box(modifier.widthIn(max = 300.dp)) {
    var open by remember { mutableStateOf(false) }
    val menu = { open = options.isNotEmpty() }
    Column(
        Modifier.glass(14.dp, if (mine) look.accent.copy(alpha = .22f) else Shine.copy(alpha = .05f), edge)
            .combinedClickable(options.isNotEmpty(), t("Opcje wiadomości", "Message options"), onLongClick = menu, onClick = menu).padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(2.dp),
    ) { content(menu) }
    Options(open, { open = false }, options)
}

internal fun MainActivity.copy(text: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("SlashClient", text))

@Composable
private fun MainActivity.Bubble(m: Message, before: Message?, state: SocialState, group: Boolean, g: Group?, changes: List<Option>) {
    val day = DateFormat.getDateInstance(DateFormat.LONG)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        if (before == null || day.format(Date(before.at)) != day.format(Date(m.at))) Text(day.format(Date(m.at)), Modifier.fillMaxWidth(), Faint, fontSize = 12.sp, textAlign = TextAlign.Center)
        m.event?.let { return@Column Text(eventText(it), Modifier.fillMaxWidth(), Faint, fontSize = 13.sp, textAlign = TextAlign.Center) }
        val mine = m.from == state.me?.id
        val words = !m.deleted && !m.unreadable && m.picture == null && gif(m.text) == null
        Bubbled(mine, Modifier.align(if (mine) Alignment.End else Alignment.Start), (if (words) listOf(Option(t("Kopiuj", "Copy")) { copy(m.text) }) else emptyList()) + changes) { menu ->
            if (group && !mine && before?.from != m.from) Text(g?.members?.find { it.id == m.from }?.name ?: "?", color = look.light, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            val waypoint = m.raw.optJSONObject("waypoint")?.let(::Waypoint)
            val gif = if (m.sealed && !m.unreadable && !m.deleted) gif(m.text) else null
            when {
                m.deleted -> Text(t("Wiadomość usunięta", "Message deleted"), color = Faint)
                m.invite != null -> {
                    val until = m.invite.optLong("expiresAt")
                    val party = m.invite.text("party").takeIf { Regex("[\\w-]+").matches(it) }
                    val server = m.invite.optString("server")
                    Text(if (party != null) t("Zaproszenie do drużyny", "Invitation to a party") else t("Zaproszenie do gry", "Invitation to play"), fontWeight = FontWeight.Bold)
                    Text(listOf(m.invite.optString("server"), m.invite.optString("version")).filter { it.isNotEmpty() }.joinToString(" · "))
                    if (until in 1..System.currentTimeMillis()) Note(t("Wygasło.", "Expired."))
                    else if (!mine && Parties.ADDRESS.matches(server)) Primary(t("Dołącz", "Join"), Modifier.fillMaxWidth()) {
                        // a party that is over still has a server to join
                        if (party != null) lifecycleScope.launch(Dispatchers.IO) { try { social?.parties?.answer(party, "accept") } catch (e: Problem) { /* joins all the same */ } }
                        join(server)
                    }
                }
                waypoint != null -> WaypointCard(waypoint, mine)
                m.picture != null -> ChatPicture(m.picture, m.w, m.h, menu) { social!!.picture(m.picture) }
                gif != null -> GifShot(gif, m.text)
                else -> {
                    Text(linked(m.text), color = if (m.unreadable) Muted else Ink)
                    if (!m.unreadable) CommunityLink(m.text)
                }
            }
            val meta = listOfNotNull(
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(m.at)), if (m.edited && !m.deleted) t("edytowano", "edited") else null,
                if (!m.sealed && !m.deleted && m.invite == null && waypoint == null) t("bez szyfrowania", "not encrypted") else null, if (mine && !group && m.read) t("przeczytano", "read") else null,
            )
            Text(meta.joinToString(" · "), color = Faint, fontSize = 11.sp)
        }
    }
}

@Composable
internal fun MainActivity.linked(text: String) = buildAnnotatedString {
    var at = 0
    for (l in Regex("https?://[^\\s<>\"]+").findAll(text)) {
        append(text.substring(at, l.range.first))
        append(link(l.value, l.value))
        at = l.range.last + 1
    }
    append(text.substring(at))
}

/** A still picture of the GIF a message carries and its shape; only from the two providers the launcher on a PC trusts. */
internal fun gif(text: String): Pair<String, Float>? {
    val at = text.indexOf("\nslashgif:")
    if (at < 0 || !text.startsWith("[GIF]")) return null
    return try {
        val j = JSONObject(text.substring(at + 10))
        val url = j.optString("s").ifEmpty { j.getString("a") }
        val shape = j.getInt("w").toFloat() / j.getInt("h")
        if (Gif.fine(url)) url to shape.coerceIn(.3f, 4f) else null
    } catch (e: JSONException) {
        null
    } catch (e: ArithmeticException) {
        null
    }
}

/** The moving picture of a message in which gif() found a still one. */
internal fun moving(text: String) = try { JSONObject(text.substringAfter("\nslashgif:")).text("a").takeIf(Gif::fine) } catch (e: JSONException) { null }

@Composable
internal fun MainActivity.GifShot(gif: Pair<String, Float>, text: String) =
    GifShot(gif.first, moving(text), Modifier.width(220.dp).aspectRatio(gif.second).semantics { contentDescription = "GIF" })

/** It moves unless the player wants fewer animations; still until it is here. */
@Composable
internal fun MainActivity.GifShot(still: String, moving: String?, modifier: Modifier) {
    val film by produceState<AnimatedImageDrawable?>(null, moving, calm) {
        value = null
        if (moving != null && !calm) value = withContext(Dispatchers.IO) {
            try {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(WebText.bytes(social!!.media(moving), 8 shl 20)))) { d, info, _ ->
                    // someone else sent it, so its size can be anything
                    val most = maxOf(info.size.width, info.size.height)
                    if (most > 480) d.setTargetSize(maxOf(1, info.size.width * 480 / most), maxOf(1, info.size.height * 480 / most))
                } as? AnimatedImageDrawable
            } catch (e: IOException) {
                null
            }
        }
    }
    film?.let { f ->
        AndroidView({ ImageView(it) }, modifier) { v ->
            v.setImageDrawable(f)
            f.start()
        }
    } ?: Shot(social!!.media(still), modifier)
}

/** At most about 2048 pixels wide, however big a picture the other side sent. */
internal fun picture(data: ByteArray): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(data, 0, data.size, o)
    o.inSampleSize = 1
    while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > 2560) o.inSampleSize *= 2
    o.inJustDecodeBounds = false
    return BitmapFactory.decodeByteArray(data, 0, data.size, o)
}

/** "Ala adds Ola": a group's own line. */
private fun eventText(e: JSONObject): String {
    val by = e.optString("by")
    val name = e.optString("name")
    val users = e.optJSONArray("users")?.strings().orEmpty().joinToString()
    return when (e.optString("kind")) {
        "created" -> t("$by tworzy grupę „$name”", "$by creates the group “$name”")
        "added" -> t("$by dodaje: $users", "$by adds: $users")
        "removed" -> t("$by usuwa: $users", "$by removes: $users")
        "left" -> t("$by opuszcza grupę", "$by leaves the group")
        "joined" -> t("$by dołącza do klanu", "$by joins the clan")
        "renamed" -> t("$by zmienia nazwę na „$name”", "$by renames it to “$name”")
        "promoted" -> t("$by awansuje $users na oficera", "$by promotes $users to officer")
        "demoted" -> t("$by degraduje $users do członka", "$by demotes $users to member")
        "owner" -> t("$by przekazuje klan: $users jest teraz założycielem", "$by hands the clan over: $users is now the founder")
        "heir" -> t("$by zostaje założycielem klanu", "$by becomes the clan's founder")
        "logo" -> t("$by zmienia logo klanu", "$by changes the clan's logo")
        else -> ""
    }
}

@Composable
private fun MainActivity.GroupCard(state: SocialState, g: Group) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
    val me = state.me?.id
    var gone by remember { mutableStateOf<Person?>(null) }
    var leaving by remember { mutableStateOf(false) }
    var picked by remember(g.members.size) { mutableStateOf(emptySet<String>()) }
    var name by remember(g.name) { mutableStateOf(g.name) }
    Card {
        Heading(Icon.GROUP, t("W tej grupie", "In this group"))
        for (p in g.members) PersonRow(p, if (p.id == g.owner) t("Założyciel", "Founder") else "@${p.handle}") {
            if (!g.clan && g.owner == me && p.id != me) Tool(Icon.KICK, t("Usuń z grupy: ${p.name}", "Remove from the group: ${p.name}")) { gone = p }
        }
        if (g.clan) TextButton({ screen = MainActivity.Screen.CLAN }) { Text(t("To czat klanu. Osoby zmienia się w klanie.", "This is a clan's chat. Its people change in the clan.")) }
    }
    if (!g.clan) {
        val others = state.friends.filter { f -> g.members.none { it.id == f.id } }
        if (others.isNotEmpty()) Card {
            Heading(Icon.INVITE, t("Dodaj znajomych", "Add friends"))
            Picks(others, picked) { picked = it }
            if (picked.isNotEmpty()) Primary(t("Dodaj", "Add"), Modifier.fillMaxWidth()) { talk { it.addMembers(g, picked) } }
        }
        Card {
            Field(name, t("Nazwa grupy", "Group name")) { name = it.take(32) }
            if (name.isNotBlank() && name.trim() != g.name) Primary(t("Zapisz", "Save"), Modifier.fillMaxWidth()) { talk { it.renameGroup(g, name.trim()) } }
        }
        Item(Icon.SIGN_OUT, t("Opuść grupę", "Leave the group"), t("Nie zobaczysz dalszych wiadomości", "You will not see further messages")) { leaving = true }
    }
    gone?.let { p -> Dialog(t("Usunąć ${p.name} z grupy?", "Remove ${p.name} from the group?"), g.name, t("Usuń", "Remove"), { gone = null; talk { it.removeMember(g, p) } }, t("Anuluj", "Cancel"), { gone = null }) }
    if (leaving) Dialog(t("Opuścić grupę „${g.name}”?", "Leave the group “${g.name}”?"), t("Wrócisz tylko, gdy ktoś Cię znowu doda.", "You come back only when someone adds you again."), t("Opuść", "Leave"), { leaving = false; talk { it.leave(g); screen = MainActivity.Screen.FRIENDS } }, t("Anuluj", "Cancel"), { leaving = false })
}

// ---- the account and the chat's keys

@Composable
internal fun MainActivity.AccountPage() = Page(t("Konto i czat", "Account and chat")) {
    val s = social ?: return@Page
    val state by s.state.collectAsState()
    if (!state.signedIn) return@Page SignInCard(s)
    state.me?.let { me ->
        Card {
            Toggle(t("Pokazuj znajomym, na jakim serwerze gram", "Show friends which server I play on"), me.showServer) { on -> talk { it.setShowServer(on) } }
        }
        if (me.nickAt != null) Card {
            var nick by remember(me.handle) { mutableStateOf(me.handle) }
            Heading(Icon.EDIT, "@${me.handle}")
            if (me.nickAt > System.currentTimeMillis()) Note(t("Kolejna zmiana nicku od ", "The nick can change again from ") + DateFormat.getDateInstance(DateFormat.LONG).format(Date(me.nickAt)))
            else {
                Field(nick, t("Nick", "Nick")) { nick = it.trim().take(24) }
                if (nick != me.handle) {
                    Note(t("Następną zmianę zrobisz dopiero za jakiś czas (wielkość liter możesz zmienić zawsze).", "The next change will have to wait a while (letter case can be changed any time)."))
                    Primary(t("Zmień nick", "Change the nick"), Modifier.fillMaxWidth()) { talk { it.setNick(nick) } }
                }
            }
        }
        Card {
            Heading(Icon.USER, t("Konta Minecraft", "Minecraft accounts"))
            Text(me.minecraft.joinToString { it.second }.ifEmpty { t("Żadne nie jest podpięte.", "None is linked.") }, color = Muted)
            val a = account
            if (a != null && !a.offline && me.minecraft.none { it.first == a.uuid.replace("-", "") }) TextButton({ signInFriends(link = true) }) { Text(t("Podepnij ${a.name}", "Link ${a.name}")) }
        }
    }
    state.me?.let { LoginCard(it, s); BadgeChoice(it) }
    Privacy(state)
    StreamsCard(s)
    state.keys?.takeIf { it.supported }?.let { Encryption(it) }
    Item(Icon.SIGN_OUT, t("Wyloguj się ze znajomych", "Sign out of friends"), t("Klucz czatu zostaje na telefonie", "The chat key stays on the phone")) { talk { it.signOut(); screen = MainActivity.Screen.FRIENDS } }
}

@Composable
private fun MainActivity.RevokedCard() = Card {
    Text(t("Ten telefon został usunięty z czatu na innym Twoim urządzeniu – nowe wiadomości nie są dla niego szyfrowane.", "This phone was removed from the chat on another of your devices – new messages are not encrypted for it."), color = Gold)
    TextButton({ talk { it.newKey() } }) { Text(t("Utwórz nowy klucz", "Make a new key")) }
}

@Composable
private fun MainActivity.Encryption(k: KeysView) {
    var form by remember { mutableStateOf<String?>(null) }
    var gone by remember { mutableStateOf<Device?>(null) }
    var drop by remember { mutableStateOf(false) }
    val time = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT)
    if (k.revoked) RevokedCard()
    Card {
        Heading(Icon.KEY, t("Szyfrowanie czatu", "Chat encryption"))
        Note(t("Wiadomości do znajomych są szyfrowane na Twoich urządzeniach. Kod tego telefonu: ${k.code}", "Messages to friends are encrypted on your devices. This phone's code: ${k.code}"))
        for (d in k.devices) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val how = k.sharing[d.id]?.let { t("udostępniam historię ($it)", "sharing history ($it)") } ?: when {
                d.own -> t("ten telefon", "this phone")
                d.handover == "pending" -> t("czeka na potwierdzenie", "waits for your yes")
                d.handover == "declined" -> t("bez historii", "no history")
                else -> t("ostatnio: ", "last seen: ") + time.format(Date(d.seenAt))
            }
            Column(Modifier.weight(1f)) {
                Text(deviceName(d), fontWeight = FontWeight.Bold)
                Note("$how · ${d.code}")
            }
            if (d in k.pending) TextButton({ asked.remove(d.id) }) { Text(t("Udostępnij", "Share")) }
            if (!d.own) Tool(Icon.DELETE, t("Usuń urządzenie: ${deviceName(d)}", "Remove the device: ${deviceName(d)}")) { gone = d }
        }
    }
    Card {
        Heading(Icon.KEY, t("Kopia klucza czatu", "Chat key backup"))
        if (k.backupSince == null) {
            Note(t("Hasło czatu pozwala odczytać całą historię na nowym urządzeniu, nawet gdy nie masz pod ręką innego.", "A chat password lets you read the whole history on a new device, even without another one at hand."))
            TextButton({ form = "set" }) { Text(t("Ustaw hasło czatu", "Set a chat password")) }
        } else {
            Note(t("Kopia klucza włączona od ", "The key backup is on since ") + time.format(Date(k.backupSince)))
            if (!k.unlocked) TextButton({ form = "unlock" }) { Text(t("Odczytaj historię hasłem", "Read the history with the password")) }
            TextButton({ form = "change" }) { Text(t("Zmień hasło", "Change the password")) }
            TextButton({ drop = true }) { Text(t("Usuń kopię", "Remove the backup"), color = Bad) }
        }
        form?.let { PasswordForm(it) { form = null } }
    }
    gone?.let { d ->
        Dialog(
            t("Usunąć urządzenie ${deviceName(d)}?", "Remove the device ${deviceName(d)}?"),
            t("Nowe wiadomości nie będą już dla niego szyfrowane, a ono samo nie wróci z tym samym kluczem. To, co już na nim przeczytano, zostaje na nim.", "New messages will not be encrypted for it, and it cannot come back with the same key. What was read on it stays on it."),
            t("Usuń", "Remove"), { gone = null; talk { it.keys.revoke(d) } }, t("Anuluj", "Cancel"), { gone = null },
        )
    }
    if (drop) Dialog(
        t("Usunąć kopię klucza czatu?", "Remove the chat key backup?"),
        t("Kopia zniknie z serwera, a nowe wiadomości nie będą już dla niej szyfrowane. Hasło czatu przestanie cokolwiek otwierać.", "The backup is removed from the server and new messages are no longer encrypted for it. The chat password will open nothing."),
        t("Usuń kopię", "Remove"), { drop = false; talk { it.keys.removeBackup() } }, t("Anuluj", "Cancel"), { drop = false },
    )
}

@Composable
private fun MainActivity.PasswordForm(kind: String, close: () -> Unit) {
    var now by remember(kind) { mutableStateOf("") }
    var next by remember(kind) { mutableStateOf("") }
    var again by remember(kind) { mutableStateOf("") }
    if (kind != "set") Field(now, if (kind == "change") t("Obecne hasło czatu", "Present chat password") else t("Hasło czatu", "Chat password"), secret = true) { now = it.take(256) }
    if (kind != "unlock") {
        Field(next, t("Nowe hasło czatu", "New chat password"), secret = true) { next = it.take(256) }
        Field(again, t("Powtórz hasło", "Repeat the password"), secret = true) { again = it.take(256) }
        Text(t("Bez hasła czatu kopii nie da się odzyskać: nie zna go nikt poza Tobą – ani serwer, ani SlashClient. Zapisz je w bezpiecznym miejscu.", "Without the chat password the backup cannot be recovered: nobody but you knows it – not the server, not SlashClient. Keep it somewhere safe."), color = Gold, fontSize = 13.sp)
        Note(t("Co najmniej 10 znaków; krótsze niż 14 – z cyfrą albo innym znakiem.", "At least 10 characters; under 14, with a digit or another character."))
    }
    Primary(if (working) t("Chwila, liczę klucz…", "A moment, working out the key…") else t("Zatwierdź", "Confirm"), Modifier.fillMaxWidth()) {
        if (kind != "unlock" && next != again) message = t("Hasła się różnią.", "The passwords differ.")
        else talk {
            when (kind) { "set" -> it.keys.setBackup(next); "change" -> it.keys.changeBackup(now, next); else -> it.keys.unlock(now) }
            close()
        }
    }
    TextButton(close) { Text(t("Anuluj", "Cancel"), color = Muted) }
}

/** Above a chat this phone cannot read whole: the history comes after a yes on another device, or with the chat password. */
@Composable
private fun MainActivity.KeyNotice(state: SocialState) {
    val k = state.keys?.takeIf { it.supported } ?: return
    val password = k.backupSince != null && !k.unlocked && !k.reading
    Column(Modifier.fillMaxWidth().glass().padding(12.dp)) {
        Note(
            if (k.reading) t("Odczytuję historię czatu…", "Reading the chat history…")
            else if (password) t("Masz kopię klucza – wpisz hasło czatu, żeby odczytać historię. Albo potwierdź to na innym swoim urządzeniu.", "You have a key backup – type your chat password to read the history. Or confirm it on another of your devices.")
            else t("Historia czatu pojawi się, gdy potwierdzisz to na innym swoim urządzeniu.", "Your chat history will appear once you confirm it on another of your devices."),
        )
        Note(t("Kod tego telefonu: ${k.code}", "This phone's code: ${k.code}"))
        if (password) TextButton({ screen = MainActivity.Screen.ACCOUNT }) { Text(t("Wpisz hasło czatu", "Type the chat password")) }
    }
}

private fun deviceName(d: Device) = d.name.ifEmpty { t("Urządzenie bez nazwy (telefon lub starszy launcher)", "Unnamed device (a phone or an older launcher)") }

/** New devices the player put off answering about, until the launcher starts again. */
private val asked = mutableStateMapOf<String, Boolean>()

/** Another device of the account wants the history: only the player knows whether it is theirs. */
@Composable
private fun MainActivity.NewDevice(state: SocialState) {
    val d = state.keys?.pending?.firstOrNull { it.id !in asked } ?: return
    androidx.compose.material3.AlertDialog(
        { asked[d.id] = true }, containerColor = Panel,
        title = { Text(t("Nowe urządzenie", "New device"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(t("${deviceName(d)}, ${ago(d.createdAt)}. Udostępnić mu historię czatu?", "${deviceName(d)}, ${ago(d.createdAt)}. Share the chat history with it?"))
                Text(d.code, color = Gold, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Note(t("Sprawdź, czy na nowym urządzeniu widać ten sam kod (Znajomi, ustawienia konta, Szyfrowanie czatu). Jeśli to nie Twoje urządzenie, wybierz „Nie” i usuń je z listy urządzeń.", "Check that the new device shows the same code (Friends, account settings, Chat encryption). If it is not your device, choose “No” and remove it from the list of devices."))
            }
        },
        confirmButton = { TextButton({ asked[d.id] = true; talk { it.keys.decide(d, true) } }) { Text(t("Udostępnij", "Share")) } },
        dismissButton = { TextButton({ asked[d.id] = true; talk { it.keys.decide(d, false) } }) { Text(t("Nie", "No"), color = Muted) } },
    )
}
