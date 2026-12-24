package pl.slashclient.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

/** The launcher's themes, with the same names and colours as on a PC (its themes.ts). */
class Theme(val id: String, private val pl: String, private val en: String, val look: Look) {
    val name get() = t(pl, en)
}

object Themes {
    const val USUAL = "blue"
    const val CUSTOM = "custom"
    const val ACCENT = "#3b82f6"

    val all = listOf(
        Theme(USUAL, "Niebieski", "Blue", Look.USUAL),
        ready("violet", "Fiolet", "Violet", 0x8B5CF6, listOf(0x7C3AED, 0xDB2777, 0xA78BFA), 0x0C0A14, 0x16111F, 0xDDD6FE),
        ready("emerald", "Szmaragd", "Emerald", 0x10B981, listOf(0x059669, 0x0D9488, 0x34D399), 0x08110E, 0x0F1A16, 0xD1FAE5),
        ready("ocean", "Morski", "Ocean", 0x06B6D4, listOf(0x0891B2, 0x2563EB, 0x22D3EE), 0x071014, 0x0E1A20, 0xCFFAFE),
        ready("red", "Czerwień", "Red", 0xEF4444, listOf(0xDC2626, 0x9F1239, 0xF87171), 0x120A0B, 0x1C1113, 0xFECACA),
        ready("gold", "Złoto", "Gold", 0xF59E0B, listOf(0xD97706, 0xB45309, 0xFBBF24), 0x110E08, 0x1B160E, 0xFDE68A),
        ready("pink", "Róż", "Pink", 0xEC4899, listOf(0xDB2777, 0x7C3AED, 0xF472B6), 0x120A10, 0x1C111A, 0xFBCFE8),
        ready("black", "Czarny", "Black", 0x3B82F6, listOf(0x1E3A8A, 0x3B0764, 0x1E40AF), 0x000000, 0x0A0A0C, 0xCBD5E1),
        ready("light", "Jasny", "Light", 0x2563EB, listOf(0x93C5FD, 0xC4B5FD, 0xBAE6FD), 0xF4F6FB, 0xFFFFFF, 0x94A3B8, light = true),
    )

    private fun c(rgb: Int) = Color(0xFF000000 or rgb.toLong())
    private fun ready(id: String, pl: String, en: String, accent: Int, orbs: List<Int>, back: Int, panel: Int, stars: Int, light: Boolean = false) =
        Theme(id, pl, en, look(c(accent), orbs.map(::c), c(stars), if (light) Paper.light(c(back), c(panel)) else Paper(c(back), c(panel))))

    private fun look(accent: Color, orbs: List<Color>, stars: Color, paper: Paper): Look {
        val (h, s, l) = hsl(accent)
        val dark = shade(h, s, l - .15f)
        // on the light page the pale accent of signs and texts has to be the deep one, or it fades into the white
        val soft = if (paper.light) dark else shade(h, s, l + .1f)
        return Look(R.drawable.logo, accent, soft, dark, listOf(readable(accent), readable(dark)), listOf(shade(h, s, l + .1f), accent, dark), orbs.map { it.copy(alpha = if (paper.light) .35f else .15f) }, stars, paper)
    }

    /** The player's own colour, with a background made for it. */
    fun own(accent: String): Look {
        val color = colour(accent) ?: colour(ACCENT)!!
        val (h, s, l) = hsl(color)
        return look(color, listOf(shade(h, s, l - .1f), shade(h + 40, s, l - .1f), shade(h - 20, s, l + .1f)), shade(h, s, l + .22f), Paper(shade(h, minOf(s, .35f), .05f), shade(h, minOf(s, .3f), .09f)))
    }

    /** A theme from a newer launcher that this one does not know is the usual one. */
    fun of(id: String, accent: String) = if (id == CUSTOM) own(accent) else (all.firstOrNull { it.id == id } ?: all[0]).look

    /** What the launcher wears: a seasonal look put on by hand, that of the day, or the player's theme. `off` is what the admin switched off. */
    fun worn(day: LocalDate, id: String, accent: String, seasonal: Boolean, picked: String, off: Set<String>): Look =
        Look.seasons[picked]?.takeIf { "seasonal" !in off && "seasonalPick" !in off } ?: Look.of(day)?.takeIf { seasonal && "seasonal" !in off } ?: of(id, accent)

    /** "#3b82f6" as a colour; null when it is not one. */
    fun colour(hex: String): Color? = if (Regex("#[0-9a-fA-F]{6}").matches(hex)) c(hex.drop(1).toInt(16)) else null
    fun hex(c: Color) = "#%06x".format(java.util.Locale.ROOT, c.toArgb() and 0xFFFFFF)

    fun hsl(c: Color): Triple<Float, Float, Float> {
        val max = maxOf(c.red, c.green, c.blue)
        val min = minOf(c.red, c.green, c.blue)
        val l = (max + min) / 2
        val d = max - min
        if (d == 0f) return Triple(0f, 0f, l)
        val h = when (max) { c.red -> (c.green - c.blue) / d + if (c.green < c.blue) 6 else 0; c.green -> (c.blue - c.red) / d + 2; else -> (c.red - c.green) / d + 4 }
        return Triple(h * 60, if (l > .5f) d / (2 - max - min) else d / (max + min), l)
    }

    private fun shade(h: Float, s: Float, l: Float) = Color.hsl((h % 360 + 360) % 360, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))

    private fun lum(c: Color) = listOf(c.red, c.green, c.blue).map { if (it <= .03928f) it / 12.92 else Math.pow((it + .055) / 1.055, 2.4) }.let { (r, g, b) -> .2126 * r + .7152 * g + .0722 * b }
    /** How well white is read on it, as WCAG counts it: 1 to 21. */
    fun contrast(c: Color) = 1.05 / (lum(c) + .05)

    /** The accent, darkened until the white text of a button is easy to read on it. */
    private fun readable(accent: Color): Color {
        val (h, s, l) = hsl(accent)
        return generateSequence(l) { it - .02f }.map { shade(h, s, it) }.first { contrast(it) >= 4.5 }
    }
}

/** A colour from three sliders or typed as #rrggbb. */
@Composable
internal fun MainActivity.ColourPick(hex: String, pick: (String) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV((Themes.colour(hex) ?: Color.White).toArgb(), it) } }
    var typed by remember { mutableStateOf(hex) }
    // changed from outside, like by picking a colour from the skin
    if (hex != typed && Themes.colour(typed) != null) { typed = hex; android.graphics.Color.colorToHSV(Themes.colour(hex)!!.toArgb(), hsv) }
    @Composable
    fun Part(name: String, i: Int, to: Float, colours: List<Color>) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(.32f), color = Muted, fontSize = 13.sp)
        Slider(
            hsv[i], { hsv[i] = it; typed = Themes.hex(Color.hsv(hsv[0], hsv[1], hsv[2])); pick(typed) }, Modifier.weight(.68f).clip(CircleShape).background(Brush.horizontalGradient(colours)).semantics { contentDescription = name },
            valueRange = 0f..to, colors = SliderDefaults.colors(Color.White, Color.Transparent, inactiveTrackColor = Color.Transparent),
        )
    }
    Part(t("Barwa", "Hue"), 0, 360f, (0..6).map { Color.hsv(it * 60f, 1f, 1f) })
    Part(t("Nasycenie", "Saturation"), 1, 1f, listOf(Color.hsv(hsv[0], 0f, hsv[2].coerceAtLeast(.3f)), Color.hsv(hsv[0], 1f, hsv[2].coerceAtLeast(.3f))))
    Part(t("Jasność", "Brightness"), 2, 1f, listOf(Color.Black, Color.hsv(hsv[0], hsv[1], 1f)))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).glass(10.dp, Themes.colour(hex) ?: Color.White))
        Field(typed, t("Kolor, np. #3b82f6", "Colour, like #3b82f6")) { new ->
            typed = new.trim().take(7)
            Themes.colour(typed)?.let { android.graphics.Color.colorToHSV(it.toArgb(), hsv); typed = typed.lowercase(); pick(typed) }
        }
    }
}

/** Themes, the looks of holidays and everything else about how the launcher itself looks. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MainActivity.LookCard(s: Settings) = Card {
    var theme by remember { mutableStateOf(s.theme) }
    var accent by remember { mutableStateOf(s.themeAccent) }
    var picked by remember { mutableStateOf(s.season) }
    var seasonal by remember { mutableStateOf(s.seasonal) }
    val off = social?.state?.collectAsState()?.value?.off.orEmpty()
    @Composable
    fun Tile(name: String, l: Look, on: Boolean, pick: () -> Unit) = Row(
        Modifier.glass(24.dp, if (on) look.accent.copy(alpha = .25f) else Glass, if (on) look.accent.copy(alpha = .6f) else GlassEdge)
            .clickable(role = Role.RadioButton, onClick = pick).semantics { selected = on }.padding(horizontal = 12.dp, vertical = 10.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        // the page's colour with the theme's own in the middle
        Box(Modifier.size(22.dp).glass(11.dp, l.paper.back, l.accent.copy(alpha = .5f)), Alignment.Center) { Box(Modifier.size(12.dp).clip(CircleShape).background(Brush.linearGradient(l.brand))) }
        Text(name, color = if (on) Ink else Muted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
    /** A seasonal look put on by hand covers the theme, so picking a theme takes it off. */
    fun wear(id: String) { theme = id; s.theme = id; picked = ""; s.season = ""; dress() }
    Heading(Icon.PALETTE, t("Motyw", "Theme"))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (one in Themes.all) Tile(one.name, one.look, theme == one.id) { wear(one.id) }
        Tile(t("Własny", "Your own"), Themes.own(accent), theme == Themes.CUSTOM) { wear(Themes.CUSTOM) }
    }
    if (theme == Themes.CUSTOM) ColourPick(accent) { accent = it; s.themeAccent = it; dress() }
    val today = Look.of(LocalDate.now()).takeIf { seasonal && "seasonal" !in off }
    if (picked.isEmpty() && today != null) {
        Text(t("Teraz launcher ma wygląd świąteczny, który zasłania motyw.", "The launcher now has its holiday look, which covers the theme."), color = Gold, fontSize = 13.sp)
    }
    if ("seasonal" !in off) Toggle(t("Wygląd sezonowy, np. na święta", "Seasonal look, like at Christmas"), seasonal) { seasonal = it; s.seasonal = it; dress() }
    if ("seasonal" !in off && "seasonalPick" !in off) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(t("Motywy eventowe", "Event themes"), fontWeight = FontWeight.Bold)
        Text(t("Wygląd świąt w dowolny dzień. „Według daty” wraca do zwykłego.", "The look of a holiday on any day. “By the date” goes back to the usual one."), color = Muted, fontSize = 13.sp)
        fun put(id: String) { picked = id; s.season = id; dress() }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile(t("Według daty", "By the date"), today ?: Themes.of(theme, accent), picked.isEmpty()) { put("") }
            for ((id, l) in Look.seasons) Tile(
                when (id) { "halloween" -> "Halloween"; "independence" -> t("Święto Niepodległości", "Independence Day"); "christmas" -> t("Święta", "Christmas"); else -> t("Nowy Rok", "New Year") }, l, picked == id,
            ) { put(id) }
        }
    }
    Animations(s)
}
