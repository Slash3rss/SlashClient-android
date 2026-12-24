package pl.slashclient.launcher

import android.content.Context
import android.provider.Settings.Global
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

// The look of the launcher on a PC (its style.css): the same colours, glass panels, glows and sky.
/** What everything is drawn on and written with: dark, or light with dark text. */
class Paper(
    val back: Color, val panel: Color, val light: Boolean = false, val ink: Color = Color(0xFFF3F4F6), val muted: Color = Color(0xFF9CA3AF), val faint: Color = Color(0xFF808896),
    val bad: Color = Color(0xFFFCA5A5), val gold: Color = Color(0xFFFACC15), val glass: Color = Color.White.copy(alpha = .03f), val edge: Color = Color.White.copy(alpha = .07f),
    val well: Color = Color.Black.copy(alpha = .2f), val track: Color = Color.White.copy(alpha = .1f), val shine: Color = Color.White,
) {
    companion object {
        val DARK = Paper(Color(0xFF0A0D14), Color(0xFF111622))
        fun light(back: Color, panel: Color) = Paper(
            back, panel, true, Color(0xFF0F172A), Color(0xFF475569), Color(0xFF64748B), Color(0xFFB91C1C), Color(0xFF92400E),
            Color.White.copy(alpha = .7f), Color(0xFF0F172A).copy(alpha = .12f), Color(0xFF0F172A).copy(alpha = .05f), Color(0xFF0F172A).copy(alpha = .25f), Color(0xFF0F172A),
        )
    }
}

/** The one in use; a change draws the whole screen anew. */
internal var paper by mutableStateOf(Paper.DARK)
val Back get() = paper.back
val Panel get() = paper.panel
val Ink get() = paper.ink
val Muted get() = paper.muted
val Faint get() = paper.faint
val Bad get() = paper.bad
val Gold get() = paper.gold
val Glass get() = paper.glass
val GlassEdge get() = paper.edge
val Well get() = paper.well
/** The empty part of a slider and a switch that is off. */
val Track get() = paper.track
/** A touch of light on the dark page, or of shadow on the light one. */
val Shine get() = paper.shine
val Outfit = FontFamily(Font(R.font.outfit_medium, FontWeight.Medium), Font(R.font.outfit_bold, FontWeight.Bold))
private val IconFont = FontFamily(Font(R.font.icons))
// only the two logos used, cut out of Font Awesome Brands
private val BrandFont = FontFamily(Font(R.font.brands))

/** Font Awesome's signs, the same as on a PC. */
object Icon {
    const val PLAY = "\uf04b"
    const val WORLDS = "\uf7a2"
    const val CONTROLS = "\uf11b"
    const val FRIENDS = "\uf500"
    const val SETTINGS = "\uf013"
    const val USER = "\uf007"
    const val BACK = "\uf053"
    const val DOWN = "\uf078"
    const val IMPORT = "\uf56f"
    const val EXPORT = "\uf56e"
    const val SHARE = "\uf1e0"
    const val LICENCES = "\uf24e"
    const val SIGN_OUT = "\uf2f5"
    const val FPS = "\uf0e4"
    const val SCREEN = "\ue163"
    const val MEMORY = "\uf538"
    const val LOOK = "\uf245"
    const val SHADER = "\uf185"
    const val MODPACK = "\uf466"
    const val DATAPACK = "\uf1b3"
    const val PALETTE = "\uf53f"
    const val PROFILES = "\uf5fd"
    const val MODS = "\uf12e"
    const val SKIN = "\uf553"
    const val DELETE = "\uf1f8"
    const val ADD = "\uf067"
    const val SEARCH = "\uf002"
    const val UNDO = "\uf2ea"
    const val EDIT = "\uf304"
    const val DONE = "\uf00c"
    const val UPDATE = "\uf0aa"
    const val BACKUP = "\uf187"
    const val GALLERY = "\uf302"
    const val STATS = "\ue473"
    const val CONSOLE = "\uf120"
    const val STORAGE = "\uf0a0"
    const val IMAGE = "\uf03e"
    const val COPY = "\uf0c5"
    const val CAPE = "\uf024"
    const val SERVERS = "\uf233"
    const val NEWS = "\uf1ea"
    const val READ = "\uf518"
    const val STAR = "\uf005"
    const val VOTE = "\uf164"
    const val WEB = "\uf0ac"
    const val CHAT = "\uf086"
    const val LIST = "\uf03a"
    const val INVITE = "\uf234"
    const val GROUP = "\uf0c0"
    const val CLAN = "\uf3ed"
    const val CLOSE = "\uf00d"
    const val BLOCK = "\uf05e"
    const val MUTED = "\uf1f6"
    const val MORE = "\uf142"
    const val SEND = "\uf1d8"
    const val PICTURE = "\uf03e"
    const val KEY = "\uf084"
    const val SHOP = "\uf54e"
    const val TROPHY = "\uf091"
    const val CLOUD = "\uf0c2"
    const val GIFT = "\uf06b"
    const val LOCK = "\uf023"
    const val HEART = "\uf004"
    const val PARTY = "\ue533"
    const val LIVE = "\uf519"
    const val BUG = "\uf188"
    const val GIF = "\uf118"
    const val PIN = "\uf08d"
    const val REPLY = "\uf3e5"
    const val NOTICE = "\uf0a1"
    const val LINK = "\uf0c1"
    const val UP = "\uf077"
    const val CROWN = "\uf521"
    const val POLL = "\uf681"
    const val CUT = "\uf0c4"
    const val FILE = "\uf15c"
    const val KEYBOARD = "\uf11c"
    const val PASTE = "\uf0ea"
    const val CHANNEL = "#"
    const val REFRESH = "\uf2f1"
    const val RISE = "\uf062"
    const val BENCHMARK = "\uf625"
    const val FAST = "\uf0e7"
    const val MOVE = "\uf362"
    const val VERSIONS = "\uf126"
    const val KICK = "\uf503"
    const val CODE = "\uf145"
    const val CONFIGS = "\uf31c"
    const val CLONE = "\uf24d"
    const val LANGUAGE = "\uf1ab"
    const val OFFLINE = "\uf21b"
    const val GUIDE = "\ue2ca"
    const val HEAT = "\uf2c9"
    const val ERASER = "\uf12d"
    const val FILL = "\uf575"
    const val DROPPER = "\uf1fb"
    const val REDO = "\uf2f9"
    const val RECEIPT = "\uf543"
    const val DOWNLOAD = "\uf019"
    const val MICROSOFT = "\uf3ca"
    const val DISCORD = "\uf392"
}

@Composable
fun Icon(sign: String, color: Color = Faint, size: TextUnit = 16.sp, modifier: Modifier = Modifier) =
    Text(sign, modifier.clearAndSetSemantics {}, color = color, fontFamily = if (sign == Icon.MICROSOFT || sign == Icon.DISCORD) BrandFont else IconFont, fontSize = size)

/** The colours in use: of a theme (Themes) or of the time of year; those days are the same as in season.ts on a PC. */
class Look(
    val logo: Int, val accent: Color, val light: Color, val dark: Color, val button: List<Color>, val brand: List<Color>,
    val orbs: List<Color>, val stars: Color, val paper: Paper = Paper.DARK,
) {
    companion object {
        val USUAL = Look(
            R.drawable.logo, Color(0xFF3B82F6), Color(0xFF60A5FA), Color(0xFF1D4ED8), listOf(Color(0xFF1E6FF5), Color(0xFF1D4ED8)),
            listOf(Color(0xFF60A5FA), Color(0xFF3B82F6), Color(0xFF1D4ED8)),
            listOf(Color(0xFF2563EB).copy(alpha = .15f), Color(0xFF7C3AED).copy(alpha = .15f), Color(0xFF60A5FA).copy(alpha = .15f)), Color.White,
        )
        val HALLOWEEN = Look(
            R.drawable.logo_halloween, Color(0xFFF97316), Color(0xFFFB923C), Color(0xFFC2410C), listOf(Color(0xFFF97316), Color(0xFF9333EA)),
            listOf(Color(0xFFFB923C), Color(0xFFF97316), Color(0xFF9333EA)),
            listOf(Color(0xFFEA580C).copy(alpha = .15f), Color(0xFF7E22CE).copy(alpha = .22f), Color(0xFFF59E0B).copy(alpha = .15f)), Color(0xFFFDBA74),
        )
        val INDEPENDENCE = Look(
            R.drawable.logo_independence, Color(0xFFDC2626), Color(0xFFF87171), Color(0xFFB91C1C), listOf(Color(0xFFEF4444), Color(0xFFB91C1C)),
            listOf(Color(0xFFF8FAFC), Color(0xFFF8FAFC), Color(0xFFDC2626)),
            listOf(Color(0xFFDC2626).copy(alpha = .15f), Color(0xFFF8FAFC).copy(alpha = .12f), Color(0xFFEF4444).copy(alpha = .15f)), Color(0xFFFECACA),
        )
        val CHRISTMAS = Look(
            R.drawable.logo_christmas, Color(0xFFDC2626), Color(0xFFF87171), Color(0xFF991B1B), listOf(Color(0xFFC81E1E), Color(0xFF166534)),
            listOf(Color(0xFFF87171), Color(0xFFDC2626), Color(0xFF22C55E)),
            listOf(Color(0xFFDC2626).copy(alpha = .15f), Color(0xFF15803D).copy(alpha = .26f), Color(0xFFEAB308).copy(alpha = .18f)), Color(0xFFF1F5F9),
        )
        val NEW_YEAR = Look(
            R.drawable.logo_newyear, Color(0xFFEAB308), Color(0xFFFDE047), Color(0xFFA16207), listOf(Color(0xFFA16207), Color(0xFF854D0E)),
            listOf(Color(0xFFFEF9C3), Color(0xFFFACC15), Color(0xFFCA8A04)),
            listOf(Color(0xFF1E3A8A).copy(alpha = .5f), Color(0xFFEAB308).copy(alpha = .16f), Color(0xFF6D28D9).copy(alpha = .22f)), Color(0xFFFEF08A),
        )
        /** By the names they have on a PC. */
        val seasons = mapOf("halloween" to HALLOWEEN, "independence" to INDEPENDENCE, "christmas" to CHRISTMAS, "newyear" to NEW_YEAR)

        fun of(day: LocalDate): Look? = when (day.monthValue * 100 + day.dayOfMonth) {
            in 1025..1102 -> HALLOWEEN
            in 1108..1112 -> INDEPENDENCE
            in 1206..1226 -> CHRISTMAS
            in 1230..1231, in 101..102 -> NEW_YEAR
            else -> null
        }
    }
}

fun Modifier.glass(radius: Dp = 16.dp, fill: Color = Glass, edge: Color = GlassEdge): Modifier =
    RoundedCornerShape(radius).let { clip(it).background(fill).border(1.dp, edge, it) }

private class Star(val x: Float, val y: Float, val size: Float, val phase: Float, val speed: Float)

/** The page's background: three soft glows and stars, or at Christmas falling snow and coloured lights. */
@Composable
fun Sky(look: Look) {
    val stars = remember { Random(7).let { r -> List(70) { Star(r.nextFloat(), r.nextFloat(), .5f + r.nextFloat() * 1.3f, r.nextFloat(), .3f + r.nextFloat() * .7f) } } }
    var time by remember { mutableFloatStateOf(0f) }
    val still = calm || LocalContext.current.let { remember { noAnimations(it) } }
    // stops by itself while the launcher is not on screen
    if (!still) LaunchedEffect(Unit) { while (true) withFrameNanos { time = it / 1_000_000 % 3_600_000 / 1000f } }
    Canvas(Modifier.fillMaxSize().background(Back)) {
        glow(look.orbs[0], Offset(size.width * .05f, 0f), 380.dp.toPx())
        glow(look.orbs[1], Offset(size.width, size.height), 460.dp.toPx())
        glow(look.orbs[2], Offset(size.width * .7f, size.height * .45f), 270.dp.toPx())
        for (s in stars) {
            if (look == Look.CHRISTMAS) {
                val y = (s.y + time * .03f * (.5f + s.speed)) % 1f
                val x = s.x + sin(time * s.speed + s.phase * 6) * .012f
                drawCircle(look.stars.copy(alpha = .75f), s.size * 1.5f * density, Offset(x * size.width, y * size.height))
            } else {
                val shine = .25f + .55f * (.5f + .5f * sin(time * s.speed * 2 + s.phase * 2 * PI.toFloat()))
                drawCircle(look.stars.copy(alpha = shine), s.size * density, Offset(s.x * size.width, s.y * size.height))
            }
        }
    }
}

private fun DrawScope.glow(color: Color, at: Offset, radius: Float) =
    drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = color.alpha * .55f), Color.Transparent), at, radius), radius, at)

private val bulbs = listOf(Color(0xFFEF4444), Color(0xFFFACC15), Color(0xFF22C55E), Color(0xFF3B82F6), Color(0xFFF97316), Color(0xFFE879F9))

/** Coloured lights on a cord across the top. */
@Composable
fun Lights(modifier: Modifier) {
    var time by remember { mutableFloatStateOf(0f) }
    val still = calm || LocalContext.current.let { remember { noAnimations(it) } }
    if (!still) LaunchedEffect(Unit) { while (true) withFrameNanos { time = it / 1_000_000 % 3_600_000 / 1000f } }
    Canvas(modifier) {
        val swags = (size.width / 190.dp.toPx()).toInt().coerceAtLeast(2)
        val wide = size.width / swags
        val deep = 15.dp.toPx()
        val cord = Path().apply {
            moveTo(0f, 0f)
            for (i in 0 until swags) quadraticTo(wide * (i + .5f), deep * 2, wide * (i + 1), 0f)
        }
        drawPath(cord, Color(0xFF334155), style = Stroke(1.2f * density))
        val step = wide / 9
        for (i in 0 until swags * 9) {
            val x = step * (i + .5f)
            val s = x % wide / wide
            val shine = if (still) 1f else .35f + .65f * (.5f + .5f * sin((time + i * .37f) * 2.6f))
            drawOval(bulbs[i % bulbs.size].copy(alpha = shine), Offset(x - 2.5f * density, 4 * deep * s * (1 - s) + 2 * density), Size(5 * density, 8 * density))
        }
    }
}

/** "Ogranicz animacje" in the settings: nothing in the launcher moves by itself. */
internal var calm by mutableStateOf(false)

/** The player turned animations off in Android's settings. */
private fun noAnimations(context: Context) = Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
