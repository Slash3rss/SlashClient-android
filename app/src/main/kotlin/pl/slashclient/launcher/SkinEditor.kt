package pl.slashclient.launcher

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/** One side of a body part in the skin's picture; the same layout as in the launcher on a PC (its skinLayout.ts). */
class Side(val part: Int, val outer: Boolean, val x: Int, val y: Int, val w: Int, val h: Int) {
    fun has(px: Int, py: Int) = px in x until x + w && py in y until y + h
}

/** A skin being drawn: 64x64 colours, what the pen may touch, and the way back. */
class SkinPaint(val pixels: IntArray, var slim: Boolean) {
    enum class Layer { BOTH, INNER, OUTER }

    var layer = Layer.BOTH
    private val start = pixels.copyOf()
    private val undo = ArrayDeque<IntArray>()
    private val redo = ArrayDeque<IntArray>()
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()
    val changed get() = !pixels.contentEquals(start)
    val sides get() = sides(slim)

    private fun open(s: Side?) = s != null && (layer == Layer.BOTH || (layer == Layer.OUTER) == s.outer)
    fun side(x: Int, y: Int) = sides.firstOrNull { it.has(x, y) }?.takeIf(::open)

    /** Before each touch of the pen, so it can be taken back whole. */
    fun begin() {
        undo.addLast(pixels.copyOf())
        if (undo.size > 60) undo.removeFirst()
        redo.clear()
    }

    /** A touch that turned out to be a move of the picture leaves nothing behind. */
    fun drop() { undo.removeLastOrNull()?.copyInto(pixels) }

    fun back() = step(undo, redo)
    fun again() = step(redo, undo)
    private fun step(from: ArrayDeque<IntArray>, to: ArrayDeque<IntArray>) {
        val was = from.removeLastOrNull() ?: return
        to.addLast(pixels.copyOf())
        was.copyInto(pixels)
    }

    fun dot(x: Int, y: Int, colour: Int) { if (side(x, y) != null) pixels[y * 64 + x] = colour }

    /** A quick finger skips dots, so two of its places are joined with a line. */
    fun line(x0: Int, y0: Int, x1: Int, y1: Int, colour: Int) {
        val n = maxOf(abs(x1 - x0), abs(y1 - y0))
        for (i in 0..n) dot(x0 + if (n == 0) 0 else ((x1 - x0) * i / n.toFloat()).roundToInt(), y0 + if (n == 0) 0 else ((y1 - y0) * i / n.toFloat()).roundToInt(), colour)
    }

    /** Fills what has one colour, and never runs over to another side of the body. */
    fun fill(x: Int, y: Int, colour: Int) {
        val side = side(x, y) ?: return
        val old = pixels[y * 64 + x]
        if (old == colour) return
        val todo = ArrayDeque(listOf(x to y))
        while (todo.isNotEmpty()) {
            val (px, py) = todo.removeLast()
            if (!side.has(px, py) || pixels[py * 64 + px] != old) continue
            pixels[py * 64 + px] = colour
            todo += listOf(px + 1 to py, px - 1 to py, px to py + 1, px to py - 1)
        }
    }

    companion object {
        /** Head, body, right arm, left arm, right leg, left leg: where each starts inside and outside, and its size. */
        private fun sides(slim: Boolean): List<Side> = if (slim) thin else classic
        private val classic = all(4)
        private val thin = all(3)
        private fun all(arm: Int) = listOf(
            intArrayOf(0, 0, 32, 0, 8, 8, 8), intArrayOf(16, 16, 16, 32, 8, 12, 4), intArrayOf(40, 16, 40, 32, arm, 12, 4),
            intArrayOf(32, 48, 48, 48, arm, 12, 4), intArrayOf(0, 16, 0, 32, 4, 12, 4), intArrayOf(16, 48, 0, 48, 4, 12, 4),
        ).flatMapIndexed { part, (x0, y0, x1, y1, w, rest) -> listOf(Triple(false, x0, y0), Triple(true, x1, y1)).flatMap { (outer, x, y) -> (if (part == 0) 8 to 8 else rest to 4).let { (h, d) -> box(part, outer, x, y, w, h, d) } } }
        private operator fun IntArray.component6() = this[5]

        private fun box(part: Int, outer: Boolean, x: Int, y: Int, w: Int, h: Int, d: Int) = listOf(
            Side(part, outer, x + d, y, w, d), Side(part, outer, x + d + w, y, w, d), Side(part, outer, x, y + d, d, h),
            Side(part, outer, x + d, y + d, w, h), Side(part, outer, x + d + w, y + d, d, h), Side(part, outer, x + 2 * d + w, y + d, w, h),
        )

        /** Something to begin with: a plain body, as an empty one would be black in the game. */
        fun blank() = SkinPaint(IntArray(64 * 64), false).apply { for (s in sides) if (!s.outer) for (y in s.y until s.y + s.h) for (x in s.x until s.x + s.w) pixels[y * 64 + x] = 0xFFC68863.toInt() }
            .let { SkinPaint(it.pixels, false) }

        fun of(skin: Skin) = SkinPaint(IntArray(64 * 64).also { skin.picture.getPixels(it, 0, 64, 0, 0, 64, 64) }, skin.slim)
    }

    fun bitmap(): Bitmap = Bitmap.createBitmap(pixels, 64, 64, Bitmap.Config.ARGB_8888)
    fun skin() = Skin(ByteArrayOutputStream().also { bitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(), slim)
}

private enum class Pen { DRAW, ERASE, FILL, PICK }

private val colours = listOf("#000000", "#ffffff", "#9ca3af", "#4b5563", "#e53935", "#f97316", "#facc15", "#22c55e", "#0d9488", "#38bdf8", "#2563eb", "#7c3aed", "#ec4899", "#7c2d12", "#c68863", "#f5cba7")

/** Drawing a skin with a finger; two fingers move and enlarge the picture. `done` gets the finished one and its name. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MainActivity.SkinEditor(from: Skin?, name: String, close: () -> Unit, done: (Skin, String) -> Unit) {
    val paint = remember { if (from == null) SkinPaint.blank() else SkinPaint.of(from) }
    // grows with every change, so the picture is drawn again
    var round by remember { mutableIntStateOf(0) }
    var pen by remember { mutableStateOf(Pen.DRAW) }
    var colour by remember { mutableStateOf("#e53935") }
    var layer by remember { mutableStateOf(SkinPaint.Layer.BOTH) }
    var slim by remember { mutableStateOf(paint.slim) }
    var called by remember { mutableStateOf(name) }
    var mixing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    // the piece of the picture on screen: how much bigger than whole, and its top left corner in dots
    var zoom by remember { mutableFloatStateOf(1f) }
    var corner by remember { mutableStateOf(Offset.Zero) }
    fun leave() { if (paint.changed) leaving = true else close() }
    fun hold(at: Offset, z: Float) = (64 - 64 / z).let { most -> Offset(at.x.coerceIn(0f, most), at.y.coerceIn(0f, most)) }
    fun touched(x: Int, y: Int, lastX: Int, lastY: Int) {
        when (pen) {
            Pen.PICK -> if (paint.side(x, y) != null) paint.pixels[y * 64 + x].let { if (it ushr 24 > 0) colour = Themes.hex(Color(it)) }
            Pen.FILL -> if (x == lastX && y == lastY) paint.fill(x, y, Themes.colour(colour)!!.toArgb())
            Pen.DRAW -> paint.line(lastX, lastY, x, y, Themes.colour(colour)!!.toArgb())
            Pen.ERASE -> paint.line(lastX, lastY, x, y, 0)
        }
        round++
    }
    Dialog(::leave, DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Back).safeDrawingPadding().padding(12.dp)) {
            val wide = maxWidth > maxHeight
            @Composable
            fun Paper(modifier: Modifier) = Canvas(
                modifier.aspectRatio(1f).clip(RoundedCornerShape(10.dp)).semantics { contentDescription = t("Skin do rysowania. Dwa palce przesuwają i powiększają.", "The skin to draw on. Two fingers move and enlarge it.") }.pointerInput(Unit) {
                    awaitEachGesture {
                        fun dot(p: Offset) = (corner + p / (size.width * zoom / 64)).let { it.x.toInt().coerceIn(0, 63) to it.y.toInt().coerceIn(0, 63) }
                        val first = awaitFirstDown()
                        first.consume()
                        var last = dot(first.position)
                        paint.begin()
                        val was = colour
                        touched(last.first, last.second, last.first, last.second)
                        var moving = false
                        while (true) {
                            val e = awaitPointerEvent()
                            val down = e.changes.filter { it.pressed }
                            if (down.isEmpty()) break
                            if (down.size > 1) {
                                // the second finger says it was not meant as drawing
                                if (!moving) { moving = true; paint.drop(); colour = was; round++ }
                                val scale = size.width * zoom / 64
                                val under = corner + e.calculateCentroid(false) / scale
                                zoom = (zoom * e.calculateZoom()).coerceIn(1f, 8f)
                                corner = hold(under - (e.calculateCentroid(false) + e.calculatePan()) / (size.width * zoom / 64), zoom)
                            } else if (!moving) dot(down[0].position).let { now -> if (now != last) { touched(now.first, now.second, last.first, last.second); last = now } }
                            e.changes.forEach { it.consume() }
                        }
                        if (pen == Pen.PICK && !moving) { paint.drop(); pen = Pen.DRAW; round++ }
                    }
                },
            ) {
                round
                val dot = size.width * zoom / 64
                fun at(x: Int, y: Int) = Offset((x - corner.x) * dot, (y - corner.y) * dot)
                drawRect(Color(0xFF0D1018))
                val sides = paint.sides
                for (s in sides) drawRect(Color(0xFF2A2F3A), at(s.x, s.y), Size(s.w * dot, s.h * dot))
                drawIntoCanvas { c -> at(0, 0).let { o -> c.nativeCanvas.drawBitmap(paint.bitmap(), Rect(0, 0, 64, 64), RectF(o.x, o.y, o.x + 64 * dot, o.y + 64 * dot), android.graphics.Paint().apply { isFilterBitmap = false }) } }
                for (s in sides) {
                    // what this layer does not let the pen touch
                    if (layer != SkinPaint.Layer.BOTH && s.outer != (layer == SkinPaint.Layer.OUTER)) drawRect(Color(0xB8080A10), at(s.x, s.y), Size(s.w * dot, s.h * dot))
                    drawRect(Color(0x5960A5FA), at(s.x, s.y), Size(s.w * dot, s.h * dot), style = Stroke(1.dp.toPx()))
                }
                if (dot > 10.dp.toPx()) for (i in 0..64) {
                    drawLine(Color(0x1FFFFFFF), at(i, 0), at(i, 64))
                    drawLine(Color(0x1FFFFFFF), at(0, i), at(64, i))
                }
            }
            @Composable
            fun Tools() {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    for ((p, icon, label) in listOf(Triple(Pen.DRAW, Icon.EDIT, t("Ołówek", "Pencil")), Triple(Pen.ERASE, Icon.ERASER, t("Gumka", "Eraser")), Triple(Pen.FILL, Icon.FILL, t("Wypełnianie", "Fill")), Triple(Pen.PICK, Icon.DROPPER, t("Pobierz kolor ze skina", "Pick a colour from the skin"))))
                        Box(Modifier.glass(10.dp, if (pen == p) look.accent.copy(alpha = .25f) else Glass, if (pen == p) look.accent.copy(alpha = .6f) else GlassEdge).semantics { selected = pen == p }) { Tool(icon, label, if (pen == p) Ink else Muted) { pen = p } }
                    round
                    Tool(Icon.UNDO, t("Cofnij", "Undo"), if (paint.canUndo) Ink else Faint) { paint.back(); round++ }
                    Tool(Icon.REDO, t("Ponów", "Redo"), if (paint.canRedo) Ink else Faint) { paint.again(); round++ }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (c in (if (colour in colours) colours else listOf(colour) + colours)) Box(
                        Modifier.size(34.dp).glass(9.dp, Themes.colour(c)!!, if (c == colour) Ink else GlassEdge).clickable(role = Role.RadioButton) { colour = c; if (pen == Pen.ERASE || pen == Pen.PICK) pen = Pen.DRAW }.semantics { contentDescription = c; selected = c == colour },
                        Alignment.Center,
                    ) { if (c == colour) Icon(Icon.DONE, if (Themes.contrast(Themes.colour(c)!!) > 2) Color.White else Color.Black, 13.sp) }
                    Tool(Icon.PALETTE, t("Inny kolor", "Another colour"), look.light) { mixing = !mixing }
                }
                if (mixing) ColourPick(colour) { colour = it }
                Chips(listOf(-1 to t("Całość", "Whole"), 0 to t("Głowa", "Head"), 1 to t("Tułów", "Body"), 2 to t("Prawa ręka", "Right arm"), 3 to t("Lewa ręka", "Left arm"), 4 to t("Prawa noga", "Right leg"), 5 to t("Lewa noga", "Left leg")), -2) { part ->
                    val s = paint.sides.filter { it.part == part && it.outer == (layer == SkinPaint.Layer.OUTER) }
                    if (s.isEmpty()) { zoom = 1f; corner = Offset.Zero } else {
                        zoom = 64f / (s.maxOf { it.x + it.w } - s.minOf { it.x })
                        corner = hold(Offset(s.minOf { it.x }.toFloat(), s.minOf { it.y }.toFloat()), zoom)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val now = remember(round, slim) { paint.skin() }
                    SkinView(now, Modifier.width(110.dp).height(180.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chips(listOf(SkinPaint.Layer.BOTH to t("Obie warstwy", "Both layers"), SkinPaint.Layer.INNER to t("Ciało", "Body"), SkinPaint.Layer.OUTER to t("Ubranie", "Clothes")), layer) { layer = it; paint.layer = it }
                        Chips(listOf(false to t("Zwykłe ręce", "Classic arms"), true to t("Cienkie", "Slim")), slim) { slim = it; paint.slim = it }
                        Note(t("Dwa palce przesuwają i powiększają.", "Two fingers move and enlarge."))
                    }
                }
                Field(called, t("Nazwa skina", "The skin's name")) { called = it.take(40) }
                Primary(t("Zapisz skin", "Save the skin"), Modifier.fillMaxWidth()) { done(paint.skin(), called.trim().ifEmpty { "Skin" }) }
            }
            @Composable
            fun Top() = Row(verticalAlignment = Alignment.CenterVertically) {
                Tool(Icon.BACK, t("Wróć", "Back"), Ink, ::leave)
                Title(t("Edytor skina", "Skin editor"), 22.sp)
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Paper(Modifier.fillMaxHeight())
                Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) { Top(); Tools() }
            } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Top()
                Paper(Modifier.fillMaxWidth())
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) { Tools() }
            }
        }
        if (leaving) Dialog(t("Zamknąć edytor?", "Close the editor?"), t("Niezapisane zmiany przepadną.", "Changes that are not saved will be lost."), t("Zamknij bez zapisu", "Close without saving"), { leaving = false; close() }, t("Rysuj dalej", "Keep drawing"), { leaving = false })
    }
}
