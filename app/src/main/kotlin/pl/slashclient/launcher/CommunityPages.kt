package pl.slashclient.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun MainActivity.openRoom(community: String, channel: String) {
    room = community to channel
    screen = MainActivity.Screen.COMMUNITY
}

internal fun roleName(role: String) = when (role) { "owner" -> t("Założyciel", "Founder"); "admin" -> t("Administrator", "Admin"); "moderator" -> "Moderator"; else -> t("Członek", "Member") }
internal fun people(n: Int) = if (n == 1) t("1 członek", "1 member") else t("$n członków", "$n members")
internal fun moment(at: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at))

/** A colour of a community's own role; grey for one that cannot be read. */
internal fun colorOf(role: JSONObject?) = role?.optString("color")?.takeIf { Regex("#[0-9a-fA-F]{6}").matches(it) }?.let { Color(0xFF000000 or it.drop(1).toLong(16)) } ?: Muted

private fun Community.line() = listOfNotNull(if (tag.isEmpty()) null else "#$tag", people(members), if (public) null else t("prywatna", "private")).joinToString(" · ")

@Composable
private fun MainActivity.CommunityRow(c: Community, line: String = c.line(), onClick: (() -> Unit)? = null, tools: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }.padding(vertical = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Emblem(c.logo, Icon.GROUP)
    Names(c.name, line)
    tools()
}

// ---- the list

@Composable
internal fun MainActivity.CommunitiesPage() {
    val s = social ?: return
    val state by s.communities.state.collectAsState()
    var part by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    val now = state ?: return Page(t("Społeczności", "Communities")) { Note(t("Społeczności są teraz niedostępne.", "Communities are not available now.")) }
    fun enter(c: Community) { c.channels.firstOrNull()?.let { openRoom(c.id, it.id) } }
    BackHandler(part.isNotEmpty()) { part = "" }
    if (part == "find") return Discover(now, ::enter)
    if (part == "new") return Page(t("Nowa społeczność", "New community")) {
        Note(t("Społeczność to duża grupa (do ${now.limits.optInt("members")} osób) z czatem. Możesz być w kilku naraz, niezależnie od klanu.", "A community is a big group (up to ${now.limits.optInt("members")} people) with a chat. You can be in several at once, whatever your clan."))
        Card { About(null, now.limits, t("Załóż społeczność", "Start the community")) { body -> talk { val id = it.communities.act("POST", "", body).getJSONObject("community").getString("id"); part = ""; it.communities.community(id)?.let(::enter) } } }
    }
    Page(t("Społeczności", "Communities")) {
        if (now.invites.isNotEmpty()) Card {
            Heading(Icon.INVITE, t("Zaproszenia", "Invitations"))
            for (i in now.invites) {
                val c = Community(i.getJSONObject("community"))
                CommunityRow(c, t("Zaprasza: ", "Invited by: ") + i.optJSONObject("by")?.optString("name")) {
                    Tool(Icon.DONE, t("Przyjmij: ${c.name}", "Accept: ${c.name}"), look.light) { talk { it.communities.act("POST", "/${c.id}/invites/accept") } }
                    Tool(Icon.CLOSE, t("Odrzuć: ${c.name}", "Decline: ${c.name}")) { talk { it.communities.act("POST", "/${c.id}/invites/decline") } }
                }
            }
        }
        if (now.list.isEmpty()) Note(t("Nie jesteś jeszcze w żadnej społeczności.", "You are not in any community yet."))
        else Card { for (c in now.list) CommunityRow(c, c.line() + if (c.unread > c.news) t(" · nowe: ${c.unread}", " · new: ${c.unread}") else "", onClick = { enter(c) }) { if (c.notify == "none") Icon(Icon.MUTED, Faint, 13.sp); Unread(c.news + c.pending + c.reports) } }
        Item(Icon.SEARCH, t("Odkrywaj", "Discover"), t("Publiczne społeczności", "Public communities")) { part = "find" }
        Item(Icon.ADD, t("Załóż własną", "Start your own"), t("Z kanałami, rolami i ogłoszeniami", "With channels, roles and announcements")) { part = "new" }
        Card {
            Heading(Icon.LINK, t("Masz link z zaproszeniem?", "Do you have an invite link?"))
            Field(link, t("Wklej link albo kod", "Paste the link or the code")) { link = it.trim().take(200) }
            val code = link.substringBefore('?').trimEnd('/').substringAfterLast('/')
            if (Regex("[A-Za-z0-9]{4,32}").matches(code)) Primary(t("Dołącz", "Join"), Modifier.fillMaxWidth()) {
                talk { val id = it.communities.act("POST", "/links/$code/join").optString("id"); link = ""; it.communities.community(id)?.let(::enter) }
            }
        }
        if (now.requests.isNotEmpty()) Card {
            Heading(Icon.LIST, t("Wysłane prośby", "Requests sent"))
            for (r in now.requests) {
                val c = Community(r.getJSONObject("community"))
                CommunityRow(c, t("Czeka na moderatorów", "Waits for the moderators")) { Tool(Icon.CLOSE, t("Cofnij: ${c.name}", "Take back: ${c.name}")) { talk { it.communities.act("DELETE", "/${c.id}/requests/mine") } } }
            }
        }
    }
}

@Composable
private fun MainActivity.Discover(now: CommunitiesState, enter: (Community) -> Unit) = Page(t("Odkrywaj społeczności", "Discover communities")) {
    var typed by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var most by remember { mutableStateOf(20) }
    LaunchedEffect(typed) { delay(350); query = typed.trim() }
    Field(typed, t("Szukaj po nazwie lub tagu", "Search by name or tag")) { typed = it.take(40); most = 20 }
    val found = asked(query, most, now.list.size, now.requests.size) { s ->
        s.communities.get("/discover?q=${WebText.enc(query)}&offset=0&limit=$most").let { it.optJSONArray("communities").rows().map(::Community) to it.optInt("total") }
    }
    Waiting(found, found.value?.first?.isEmpty() == true, if (query.isEmpty()) t("Nie ma jeszcze publicznych społeczności. Załóż pierwszą!", "There are no public communities yet. Start the first one!") else t("Nic nie pasuje.", "Nothing fits."))
    val (list, total) = found.value ?: return@Page
    for (c in list) Card {
        CommunityRow(c)
        if (c.description.isNotEmpty()) Text(c.description, color = Muted, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        fun join() = talk {
            val res = it.communities.act("POST", "/${c.id}/join")
            if (res.optString("status") == "requested") message = t("Wysłano prośbę do moderatorów: ${c.name}.", "Your request went to the moderators: ${c.name}.") else it.communities.community(c.id)?.let(enter)
        }
        when (c.state) {
            "member" -> TextButton({ now.list.find { it.id == c.id }?.let(enter) }) { Text(t("Otwórz", "Open")) }
            "open" -> TextButton(::join) { Text(t("Dołącz", "Join")) }
            "request" -> TextButton(::join) { Text(t("Poproś o dołączenie", "Ask to join")) }
            "invited" -> TextButton(::join) { Text(t("Przyjmij zaproszenie", "Accept the invitation")) }
            else -> Note(when (c.state) { "requested" -> t("Prośba wysłana", "Request sent"); "banned" -> t("Masz tu bana", "You are banned here"); "full" -> t("Pełna", "Full"); else -> t("Tylko na zaproszenie", "By invitation only") })
        }
    }
    // the server gives at most 50 at once
    if (total > list.size && most < 50) TextButton({ most = 50 }) { Text(t("Pokaż więcej", "Show more")) }
    else if (total > list.size) Note(t("Jest ich więcej: wpisz nazwę, żeby znaleźć.", "There are more: type a name to find them."))
}

/** Name, tag, description, who sees it and how one joins. */
@Composable
internal fun MainActivity.About(c: Community?, limits: JSONObject, yes: String, save: (JSONObject) -> Unit) {
    var name by remember(c?.id) { mutableStateOf(c?.name.orEmpty()) }
    var tag by remember(c?.id) { mutableStateOf(c?.tag.orEmpty()) }
    var text by remember(c?.id) { mutableStateOf(c?.description.orEmpty()) }
    var public by remember(c?.id) { mutableStateOf(c?.public ?: true) }
    var join by remember(c?.id) { mutableStateOf(c?.joinMode ?: "open") }
    Field(name, t("Nazwa społeczności", "Community name")) { name = it.take(40) }
    Field(tag, t("Tag: 2–6 liter lub cyfr (nie jest wymagany)", "Tag: 2–6 letters or digits (not required)")) { v -> tag = v.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.take(6) }
    Field(text, t("Opis: o czym jest, zasady…", "Description: what it is about, rules…"), lines = 5) { text = it.take(limits.optInt("description", 500)) }
    Toggle(t("Publiczna: widać ją w „Odkrywaj”", "Public: shown under “Discover”"), public) { public = it }
    if (public) Toggle(t("Każdy dołącza od razu (inaczej na prośbę)", "Everyone joins at once (else by request)"), join == "open") { join = if (it) "open" else "request" }
    Primary(yes, Modifier.fillMaxWidth()) {
        save(JSONObject().put("name", name.trim()).put("tag", tag).put("description", text).put("visibility", if (public) "public" else "private").put("joinMode", join))
    }
}

// ---- one community

@Composable
internal fun MainActivity.CommunityPage() {
    val s = social ?: return
    val (id, channel) = room ?: return
    val state by s.communities.state.collectAsState()
    val c = state?.list?.find { it.id == id }
    var part by remember(id) { mutableStateOf("") }
    BackHandler(part.isNotEmpty()) { part = "" }
    // a tapped notification can come before the list
    if (c == null) return Page(t("Społeczność", "Community")) { Note(if (state == null) t("Łączenie…", "Connecting…") else t("Nie jesteś już w tej społeczności.", "You are not in this community any more.")) }
    if (part.isNotEmpty()) return CommunityPart(c, channel, state!!.limits, part) { part = it }
    ChannelPage(s, c, c.channels.find { it.id == channel }, state!!.limits) { part = it }
}

@Composable
private fun MainActivity.ChannelPage(s: Social, c: Community, ch: Channel?, limits: JSONObject, go: (String) -> Unit) {
    val state by s.state.collectAsState()
    val open by s.communities.room.collectAsState()
    val now = open?.takeIf { it.community == c.id && it.channel == ch?.id }
    val me = state.me
    var trouble by remember(ch?.id) { mutableStateOf<String?>(null) }
    var reply by remember(ch?.id) { mutableStateOf<Post?>(null) }
    var editing by remember(ch?.id) { mutableStateOf<Post?>(null) }
    var edited by remember(ch?.id) { mutableStateOf("") }
    var smile by remember(ch?.id) { mutableStateOf<Post?>(null) }
    var report by remember(ch?.id) { mutableStateOf<Post?>(null) }
    var sure by remember(ch?.id) { mutableStateOf<Sure?>(null) }
    var goal by remember(ch?.id) { mutableLongStateOf(jump?.takeIf { it.first == ch?.id }?.second ?: 0) }
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val list = rememberLazyListState()
    if (ch == null) return Page(c.name) { Note(t("Tego kanału już nie ma.", "This channel is gone.")); ChannelTabs(c, "") }
    LaunchedEffect(ch.id, me != null) { if (me != null) trouble = withContext(Dispatchers.IO) { try { s.communities.open(c.id, ch.id); null } catch (e: Problem) { e.message } } }
    DisposableEffect(ch.id) { onDispose { s.communities.close(); jump = null } }
    // slow mode and a mute end by themselves
    LaunchedEffect(now?.nextAt, now?.mutedUntil) { while (maxOf(now?.nextAt ?: 0, now?.mutedUntil ?: 0) > clock) { delay(1000); clock = System.currentTimeMillis() } }
    val posts = now?.posts.orEmpty().asReversed()
    LaunchedEffect(goal, now?.loaded) {
        if (goal == 0L || now?.loaded != true) return@LaunchedEffect
        val id = goal
        goal = 0
        val there = withContext(Dispatchers.IO) { try { s.communities.find(id) } catch (e: Problem) { false } }
        val at = s.communities.room.value?.posts.orEmpty().asReversed().indexOfFirst { it.id == id }
        if (there && at >= 0) list.scrollToItem(at) else message = t("Tej wiadomości już tu nie ma albo jest bardzo stara.", "This message is gone or very old.")
    }
    val newest = posts.firstOrNull()
    LaunchedEffect(newest?.id) { if (newest != null && (list.firstVisibleItemIndex < 3 || newest.from == me?.id)) if (calm) list.scrollToItem(0) else list.animateScrollToItem(0) }
    val muted = maxOf(c.mutedUntil, now?.mutedUntil ?: 0).takeIf { it > clock }
    fun change(p: Post, method: String, what: String, body: JSONObject? = null, done: String? = null) = talk(done) { it.communities.change(p, method, what, body) }
    fun react(p: Post, emoji: String) { if (muted == null) change(p, "POST", "/reactions", JSONObject().put("emoji", emoji).put("on", p.reactions.none { it.me && it.emoji == emoji })) }
    Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp).padding(top = 14.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PageTitle(c.name) }
            Tool(Icon.GROUP, t("Członkowie", "Members")) { go("members") }
            if ((now?.pins ?: 0) > 0) Tool(Icon.PIN, t("Przypięte wiadomości: ${now?.pins}", "Pinned messages: ${now?.pins}")) { go("pins") }
            if (c.can("requests") && c.pending > 0) Tool(Icon.INVITE, t("Prośby o dołączenie: ${c.pending}", "Requests to join: ${c.pending}"), Gold) { go("requests") }
            if (c.can("reports") && c.reports > 0) Tool(Icon.NOTICE, t("Zgłoszenia: ${c.reports}", "Reports: ${c.reports}"), Gold) { go("reports") }
            More(c.name, listOfNotNull(
                Option(t("O społeczności i powiadomienia", "About and notifications")) { go("about") },
                if (limits.optInt("pollOptions") > 0 && ch.canPost && muted == null) Option(t("Nowa ankieta", "New poll")) { go("poll") } else null,
                if (c.can("requests")) Option(t("Prośby o dołączenie", "Requests to join")) { go("requests") } else null,
                if (c.can("reports")) Option(t("Zgłoszenia wiadomości", "Reported messages")) { go("reports") } else null,
                if (c.links) Option(t("Linki zaproszeń", "Invite links")) { go("links") } else null,
                if (c.can("slowMode")) Option(t("Tryb powolny", "Slow mode")) { go("slow") } else null,
                if (rank(c.role) >= 2) Option(t("Nazwa, opis i logo", "Name, description and logo")) { go("settings") } else null,
                if (c.roles != null && c.can("manageChannels")) Option(t("Kanały", "Channels")) { go("channels") } else null,
                if (c.roles != null && c.can("manageRoles")) Option(t("Role", "Roles")) { go("roles") } else null,
                if (c.can("ban")) Option(t("Bany", "Bans")) { go("bans") } else null,
                if (c.can("log")) Option(t("Dziennik moderacji", "Moderation log")) { go("log") } else null,
            ))
        }
        ChannelTabs(c, ch.id)
        Note(if (!state.connected) t("Łączenie…", "Connecting…") else t("Czat społeczności nie jest szyfrowany: czytają go wszyscy członkowie.", "A community's chat is not encrypted: all its members read it.") + if (ch.slowMode > 0) t(" Tryb powolny: ${wait(ch.slowMode)}.", " Slow mode: ${wait(ch.slowMode)}.") else "")
        trouble?.let { Text(it, color = Bad) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, reverseLayout = true, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)) {
            itemsIndexed(posts, { _, p -> p.id }) { i, p ->
                val mine = p.from == me?.id
                val removes = c.can("deleteMessage", p.role, p.customRole)
                PostBubble(p, posts.getOrNull(i + 1), me, muted == null, { goal = it }, { react(p, it) }, { smile = p }, { change(p, "POST", "/vote", JSONObject().put("options", JSONArray(it))) }, if (p.deleted) emptyList() else listOfNotNull(
                    if (ch.canPost && muted == null) Option(t("Odpowiedz", "Reply")) { reply = p; editing = null } else null,
                    if (muted == null) Option(t("Dodaj reakcję", "Add a reaction")) { smile = p } else null,
                    if (p.canEdit(me?.id, now?.editMs ?: 0, clock)) Option(t("Edytuj", "Edit")) { editing = p; edited = p.text; reply = null } else null,
                    if (p.image == null && p.poll == null && gif(p.text) == null) Option(t("Kopiuj", "Copy")) { copy(p.text) } else null,
                    if (c.can("pin")) Option(if (p.pinned) t("Odepnij", "Unpin") else t("Przypnij", "Pin")) { change(p, "POST", "/pin", JSONObject().put("pinned", !p.pinned)) } else null,
                    if (p.poll?.open() == true && (mine || c.can("pin"))) Option(t("Zakończ ankietę", "End the poll")) { change(p, "POST", "/poll/close") } else null,
                    if (p.picture != null && (mine || removes)) Option(t("Usuń samo zdjęcie", "Delete only the picture"), true) {
                        sure = Sure(t("Usunąć zdjęcie?", "Delete the picture?"), t("Zniknie u wszystkich, a wiadomość zostanie z napisem „Zdjęcie usunięte”. Tego nie da się cofnąć.", "It disappears for everyone; the message stays and says “Picture deleted”. This cannot be undone."), t("Usuń", "Delete")) { change(p, "DELETE", "/image") }
                    } else null,
                    if (mine || removes) Option(t("Usuń", "Delete"), true) {
                        sure = Sure(
                            t("Usunąć wiadomość?", "Delete the message?"),
                            if (mine) t("Zniknie u wszystkich w społeczności. Tego nie da się cofnąć.", "It disappears for everyone in the community. This cannot be undone.") else t("Wiadomość od ${p.name} zniknie u wszystkich i trafi to do dziennika moderacji.", "The message from ${p.name} disappears for everyone and the moderation log says so."),
                            t("Usuń", "Delete"),
                        ) { change(p, "DELETE", "") }
                    } else null,
                    if (!mine) Option(t("Zgłoś", "Report"), true) { report = p } else null,
                ))
            }
            if (now?.more == true) item("older") {
                LaunchedEffect(posts.size) { withContext(Dispatchers.IO) { try { s.communities.older() } catch (e: Problem) { trouble = e.message } } }
                Note(t("Wczytuję wcześniejsze…", "Loading earlier ones…"))
            }
            if (now?.loaded == true && posts.isEmpty()) item { Note(if (ch.kind == "announcements") t("Tu administratorzy piszą ogłoszenia dla wszystkich.", "Here admins write announcements for everyone.") else t("Napisz pierwszą wiadomość w społeczności.", "Write the community's first message.")) }
        }
        if (now == null) return@Column
        if (!ch.canPost) return@Column Note(if (ch.kind == "custom") t("W tym kanale możesz tylko czytać.", "You can only read in this channel.") else t("Tu piszą tylko administratorzy społeczności.", "Only the community's admins write here."))
        if (muted != null) return@Column Note(t("Wyciszono Cię do ${moment(muted)}: możesz tylko czytać.", "You are muted until ${moment(muted)}: you can only read."))
        val key = "${c.id}/${ch.id}"
        val draft = drafts[key].orEmpty()
        val old = editing
        val most = limits.optInt("message", Social.MAX_TEXT)
        fun say(text: String, sent: () -> Unit = {}) = talk { val body = JSONObject().put("text", text); reply?.let { r -> body.put("replyTo", r.id) }; it.communities.send(now, body); reply = null; sent() }
        if (old == null && now.nextAt > clock) Note(t("Tryb powolny: możesz napisać za ${wait(((now.nextAt - clock) / 1000 + 1).toInt())}.", "Slow mode: you can write in ${wait(((now.nextAt - clock) / 1000 + 1).toInt())}."))
        Composer(
            if (old != null) edited else draft, { if (old != null) edited = it.take(most) else drafts[key] = it.take(most) },
            old?.let { t("Zmieniasz: ", "Changing: ") + it.text } ?: reply?.let { t("Odpowiadasz: ", "Replying to: ") + "${it.name}: ${it.short()}" }, { editing = null; reply = null },
            state.gifs.takeIf { old == null }, if (old == null && limits.has("imageBytes")) { uri -> talk { it.communities.sendPicture(now, jpeg(it, uri, limits.optInt("imageBytes")).first) } } else null, { say(it.message) },
        ) {
            if (old == null) say(draft.trim()) { if (drafts[key] == draft) drafts.remove(key) }
            else talk { it.communities.change(old, "POST", "/edit", JSONObject().put("text", edited.trim())); editing = null }
        }
    }
    smile?.let { p -> Smiles({ smile = null }) { smile = null; react(p, it) } }
    report?.let { p ->
        var why by remember { mutableStateOf("") }
        Form(t("Zgłoś wiadomość", "Report the message"), t("Zgłoś", "Report"), { report = null; change(p, "POST", "/report", JSONObject().put("reason", why.trim()), t("Zgłoszono. Dziękujemy!", "Reported. Thank you!")) }, { report = null }) {
            Text("${p.name}: ${p.short()}", color = Muted, maxLines = 4, overflow = TextOverflow.Ellipsis)
            Note(t("Zgłoszenie zobaczą moderatorzy tej społeczności i administracja SlashClient.", "This community's moderators and SlashClient's team will see it."))
            Field(why, t("Co jest nie tak? (opcjonalnie)", "What is wrong? (optional)"), lines = 4) { why = it.take(300) }
        }
    }
    Ask(sure) { sure = null }
}

/** A message to scroll to when its channel opens: a pinned one, tapped on another page. */
internal var jump: Pair<String, Long>? = null

internal fun wait(seconds: Int) = when { seconds < 60 -> "$seconds s"; seconds < 3600 -> "${(seconds + 59) / 60} min"; else -> "${seconds / 3600} h" }

@Composable
private fun MainActivity.ChannelTabs(c: Community, open: String) = Chips(
    c.channels.map { it.id to (if (it.kind == "announcements") "" else "# ") + it.name + if (it.id != open && (it.unread > 0 || it.mentions > 0)) (if (it.mentions > 0) " @${it.mentions}" else " •") else "" }, open,
) { openRoom(c.id, it) }

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun MainActivity.PostBubble(p: Post, before: Post?, me: Me?, may: Boolean, find: (Long) -> Unit, react: (String) -> Unit, smile: () -> Unit, vote: (List<Int>) -> Unit, options: List<Option>) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
    val day = DateFormat.getDateInstance(DateFormat.LONG)
    if (before == null || day.format(Date(before.at)) != day.format(Date(p.at))) Text(day.format(Date(p.at)), Modifier.fillMaxWidth(), Faint, fontSize = 12.sp, textAlign = TextAlign.Center)
    val mine = p.from == me?.id
    var who by remember(p.id) { mutableStateOf<String?>(null) }
    val side = Modifier.align(if (mine) Alignment.End else Alignment.Start)
    Bubbled(mine, side, options, if (me != null && me.id in p.mentions) Gold.copy(alpha = .6f) else GlassEdge) { menu ->
        if (!mine && (before?.from != p.from || p.reply != null)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(p.name, color = look.light, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            if (p.role != "member") Text(roleName(p.role), color = Gold, fontSize = 12.sp)
            p.customRole?.let { Text(it.optString("name"), color = colorOf(it), fontSize = 12.sp) }
        }
        p.reply?.let { r ->
            val gone = r.optBoolean("deleted") || r.optJSONObject("author") == null
            Text(
                if (gone) t("Wiadomość niedostępna", "Message not available") else "${r.optJSONObject("author")?.optString("name")}: ${gifless(r.text("text"))}",
                Modifier.glass(8.dp, Well).clickable(!gone, t("Pokaż wiadomość", "Show the message")) { find(r.optLong("id")) }.padding(8.dp), Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        val gif = gif(p.text)
        when {
            p.deleted -> Text(t("Wiadomość usunięta", "Message deleted"), color = Faint)
            p.poll != null -> PollView(p.poll, may, vote)
            p.picture != null -> ChatPicture(p.picture, p.image?.optInt("w") ?: 0, p.image?.optInt("h") ?: 0, menu) { social!!.communities.picture(p) }
            p.image != null -> Text(if (p.image.optBoolean("expired")) t("Zdjęcie wygasło i zniknęło z serwera.", "The picture expired and is gone from the server.") else t("Zdjęcie usunięte", "Picture deleted"), color = Faint)
            gif != null -> GifShot(gif, p.text)
            else -> { Text(linked(p.text)); CommunityLink(p.text) }
        }
        Text(listOfNotNull(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(p.at)), if (p.edited && !p.deleted) t("edytowano", "edited") else null, if (p.pinned) t("przypięta", "pinned") else null).joinToString(" · "), color = Faint, fontSize = 11.sp)
    }
    if (!p.deleted && p.reactions.isNotEmpty()) FlowRow(side.widthIn(max = 300.dp), Arrangement.spacedBy(4.dp), Arrangement.spacedBy(4.dp)) {
        for (r in p.reactions) Text(
            "${r.emoji} ${r.count}", Modifier.glass(14.dp, if (r.me) look.accent.copy(alpha = .3f) else Glass, if (r.me) look.accent.copy(alpha = .6f) else GlassEdge)
                // holding it says who, also to those who can only read
                .combinedClickable(onClickLabel = if (!may) null else if (r.me) t("Zabierz reakcję", "Take the reaction off") else t("Dodaj reakcję", "Add a reaction"), onLongClickLabel = t("Kto zareagował", "Who reacted"), onLongClick = { who = r.emoji }) { if (may) react(r.emoji) }.padding(horizontal = 10.dp, vertical = 8.dp), fontSize = 13.sp,
        )
        if (may) Text("+", Modifier.glass(14.dp).clickable(onClickLabel = t("Dodaj reakcję", "Add a reaction"), onClick = smile).padding(horizontal = 14.dp, vertical = 8.dp), Muted, fontSize = 13.sp)
    }
    who?.let { Reactors(p, it) { who = null } }
}

@Composable
private fun MainActivity.PollView(p: Poll, may: Boolean, vote: (List<Int>) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val open = p.open()
    Text(p.question, fontWeight = FontWeight.Bold)
    p.options.forEachIndexed { i, (text, votes) ->
        val on = i in p.mine
        Row(
            Modifier.fillMaxWidth().glass(8.dp, if (on) look.accent.copy(alpha = .3f) else Well, if (on) look.accent.copy(alpha = .6f) else GlassEdge)
                // tapped again, the vote is taken back
                .clickable(open && may, role = if (p.multiple) Role.Checkbox else Role.RadioButton) { vote(if (on) p.mine - i else if (p.multiple) p.mine + i else listOf(i)) }.padding(10.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            Text(text, Modifier.weight(1f))
            Text("${p.percent(votes)}% · $votes", color = Muted, fontSize = 13.sp)
        }
    }
    Note(listOfNotNull(t("głosujących: ${p.voters}", "voters: ${p.voters}"), if (!open) t("zakończona", "ended") else if (p.endsAt > 0) t("do ", "until ") + moment(p.endsAt) else null, if (p.multiple) t("można wybrać kilka", "several can be picked") else null).joinToString(" · "))
}

/** The same faces the server takes, the common ones first (communities.ts on a PC). */
private val smiles = "👍 ❤️ 😂 😮 😢 🔥 👎 🎉 👏 🙏 💯 😀 😅 😍 🤔 😎 🙄 😴 🤯 🥳 😭 😡 💀 👀 ✅ ❌ ⭐ 💎 🏆 ⚔️ ⛏️ 🧱 🍰 🐷 🤝 💪".split(' ')

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MainActivity.Smiles(close: () -> Unit, pick: (String) -> Unit) = Form(t("Dodaj reakcję", "Add a reaction"), t("Zamknij", "Close"), close, close) {
    FlowRow { for (e in smiles) Text(e, Modifier.clickable(role = Role.Button) { pick(e) }.semantics { contentDescription = e }.padding(10.dp), fontSize = 24.sp) }
}
