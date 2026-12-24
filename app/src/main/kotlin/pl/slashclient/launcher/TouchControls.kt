package pl.slashclient.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject
import org.libsdl.app.MouseMode
import org.libsdl.app.SDLActivity

/** A button over the game. `code` is an Android key, or a mouse button when negative. x, y: its middle, as parts of the screen. */
class Button(var code: Int, var label: String, var x: Float, var y: Float, var size: Float, var toggle: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("code", code).put("label", label).put("x", x.toDouble()).put("y", y.toDouble()).put("size", size.toDouble()).put("toggle", toggle)

    companion object {
        const val ATTACK = -MotionEvent.BUTTON_PRIMARY
        const val USE = -MotionEvent.BUTTON_SECONDARY
        const val PICK = -MotionEvent.BUTTON_TERTIARY
        /** Opens the panel with everything that has no button of its own. */
        const val MORE = KeyEvent.KEYCODE_UNKNOWN

        /** Everything the game and our mod do with a key, as they are set at first: the key, a short name, what it does. */
        val actions = listOf(
            Triple(ATTACK, t("Atak", "Attack"), t("Atak / kopanie", "Attack / break")), Triple(USE, t("Użyj", "Use"), t("Użyj / postaw", "Use / place")),
            Triple(PICK, t("Weź", "Pick"), t("Weź blok", "Pick block")), Triple(KeyEvent.KEYCODE_SPACE, t("Skok", "Jump"), t("Skok", "Jump")),
            Triple(KeyEvent.KEYCODE_SHIFT_LEFT, t("Kucaj", "Sneak"), t("Kucanie", "Sneak")), Triple(KeyEvent.KEYCODE_CTRL_LEFT, t("Bieg", "Run"), t("Bieg", "Sprint")),
            Triple(KeyEvent.KEYCODE_E, t("Plecak", "Bag"), t("Ekwipunek", "Inventory")), Triple(KeyEvent.KEYCODE_ESCAPE, "II", t("Pauza", "Pause")),
            Triple(KeyEvent.KEYCODE_T, t("Czat", "Chat"), t("Czat", "Chat")), Triple(KeyEvent.KEYCODE_Q, t("Wyrzuć", "Drop"), t("Wyrzuć przedmiot", "Drop item")),
            Triple(KeyEvent.KEYCODE_F, t("Zamień", "Swap"), t("Zamień rękę", "Swap hands")), Triple(KeyEvent.KEYCODE_TAB, t("Gracze", "Players"), t("Lista graczy", "Player list")),
            Triple(KeyEvent.KEYCODE_SLASH, "/", t("Komenda", "Command")), Triple(KeyEvent.KEYCODE_F5, t("Widok", "View"), t("Zmiana widoku", "Change view")),
            Triple(KeyEvent.KEYCODE_L, t("Postęp", "Goals"), t("Postępy", "Advancements")), Triple(KeyEvent.KEYCODE_P, t("Lista", "Social"), t("Interakcje z graczami", "Social interactions")),
            Triple(KeyEvent.KEYCODE_G, t("Szybkie", "Quick"), t("Szybkie akcje", "Quick actions")), Triple(KeyEvent.KEYCODE_F1, t("Ukryj", "Hide"), t("Ukryj interfejs", "Hide the interface")),
            Triple(KeyEvent.KEYCODE_F2, t("Zrzut", "Shot"), t("Zrzut ekranu", "Screenshot")), Triple(KeyEvent.KEYCODE_F3, "F3", t("Informacje F3", "F3 info")),
            Triple(KeyEvent.KEYCODE_SHIFT_RIGHT, "SC", t("Menu SlashClient", "SlashClient menu")), Triple(KeyEvent.KEYCODE_C, "Zoom", t("Przybliżenie", "Zoom")),
            Triple(KeyEvent.KEYCODE_ALT_LEFT, t("Rozejrzyj", "Freelook"), t("Rozglądanie (freelook)", "Freelook")), Triple(KeyEvent.KEYCODE_V, t("Kamera", "Camera"), t("Odległość kamery", "Camera distance")),
            Triple(KeyEvent.KEYCODE_O, t("Znajomi", "Friends"), t("Znajomi i czat", "Friends and chat")), Triple(KeyEvent.KEYCODE_N, t("Emotki", "Emotes"), t("Emotki", "Emotes")),
            Triple(KeyEvent.KEYCODE_M, t("Mapa", "Map"), t("Duża mapa", "Big map")), Triple(KeyEvent.KEYCODE_B, t("Punkty", "Points"), t("Waypointy", "Waypoints")),
            Triple(KeyEvent.KEYCODE_H, t("Styl", "Style"), t("Styl mapy dungeonu", "Dungeon map style")), Triple(KeyEvent.KEYCODE_EQUALS, "+", t("Mapa: przybliż", "Map: zoom in")),
            Triple(KeyEvent.KEYCODE_MINUS, "−", t("Mapa: oddal", "Map: zoom out")), Triple(KeyEvent.KEYCODE_F8, t("Klip", "Clip"), t("Zapisz klip", "Save a clip")),
            Triple(KeyEvent.KEYCODE_F6, t("Powtórka", "Replay"), t("Powtórka", "Replay")), Triple(KeyEvent.KEYCODE_F9, t("Światło", "Light"), t("Poziom światła", "Light level")),
            Triple(KeyEvent.KEYCODE_K, t("Blokada", "Lock"), t("Zablokuj slot paska", "Lock hotbar slot")),
        )

        /** Work only while held, so from the panel they stay on until tapped again. */
        val lasting = setOf(KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_ALT_LEFT)

        private fun more() = Button(MORE, t("Więcej", "More"), .945f, .27f, 46f)

        /** What the "More" panel offers next to these buttons. */
        fun rest(buttons: List<Button>) = actions.filter { a -> buttons.none { it.code == a.first } }
            .map { Button(it.first, it.third, 0f, 0f, 0f, it.first in lasting) }

        /** Only our mod knows these two; without it the panel still offers C, which other mods take for zooming. */
        fun inGame(buttons: List<Button>, hud: Boolean) = if (hud) buttons else buttons.filter { (it.code to it.label) !in setOf(KeyEvent.KEYCODE_SHIFT_RIGHT to "SC", KeyEvent.KEYCODE_C to "Zoom") }

        fun defaults() = listOf(
            Button(KeyEvent.KEYCODE_SPACE, t("Skok", "Jump"), .925f, .76f, 68f),
            Button(ATTACK, t("Atak", "Attack"), .925f, .50f, 58f),
            Button(USE, t("Użyj", "Use"), .835f, .62f, 58f),
            Button(KeyEvent.KEYCODE_SHIFT_LEFT, t("Kucaj", "Sneak"), .835f, .86f, 50f, true),
            Button(KeyEvent.KEYCODE_CTRL_LEFT, t("Bieg", "Run"), .055f, .36f, 50f, true),
            Button(KeyEvent.KEYCODE_E, t("Plecak", "Bag"), .945f, .10f, 46f),
            Button(KeyEvent.KEYCODE_ESCAPE, "II", .885f, .10f, 46f),
            Button(KeyEvent.KEYCODE_T, t("Czat", "Chat"), .825f, .10f, 46f),
            Button(KeyEvent.KEYCODE_F5, t("Widok", "View"), .765f, .10f, 46f),
            Button(KeyEvent.KEYCODE_Q, t("Wyrzuć", "Drop"), .705f, .10f, 46f),
            Button(KeyEvent.KEYCODE_SHIFT_RIGHT, "SC", .645f, .10f, 46f),
            more(),
            Button(KeyEvent.KEYCODE_F, t("Zamień", "Swap"), .885f, .27f, 46f),
            Button(PICK, t("Weź", "Pick"), .825f, .27f, 46f),
            Button(KeyEvent.KEYCODE_C, "Zoom", .765f, .27f, 46f),
            Button(KeyEvent.KEYCODE_TAB, t("Gracze", "Players"), .705f, .27f, 46f),
            Button(KeyEvent.KEYCODE_SLASH, "/", .645f, .27f, 46f),
        )

        fun load(json: String?): MutableList<Button> = try {
            JSONArray(json!!).let { a ->
                MutableList(a.length()) { i ->
                    a.getJSONObject(i).run { Button(getInt("code"), getString("label"), getDouble("x").toFloat(), getDouble("y").toFloat(), getDouble("size").toFloat(), getBoolean("toggle")) }
                }
            // a layout from before there was "More"
            }.also { if (it.none { b -> b.code == MORE }) it.add(more()) }
        } catch (e: Exception) {
            defaults().toMutableList()
        }

        fun save(buttons: List<Button>) = JSONArray(buttons.map { it.json() }).toString()
    }
}

enum class ButtonShape(private val pl: String, private val en: String) {
    ROUND("Okrągłe", "Round"), ROUNDED("Zaokrąglone", "Rounded"), SQUARE("Kwadratowe", "Square");

    val label get() = t(pl, en)
}

enum class ButtonStyle(private val pl: String, private val en: String) {
    DARK("Ciemne", "Dark"), LIGHT("Jasne", "Light"), OUTLINE("Sam obrys", "Outline only"), COLOUR("Kolorowe", "Coloured");

    val label get() = t(pl, en)
}

/** The colour of a pressed button; the outline and coloured styles wear it all the time. */
enum class ButtonColour(val rgb: Int, private val pl: String, private val en: String) {
    BLUE(0x3B82F6, "Niebieski", "Blue"), RED(0xDC2626, "Czerwony", "Red"), GREEN(0x16A34A, "Zielony", "Green"),
    PURPLE(0x9333EA, "Fioletowy", "Purple"), ORANGE(0xEA580C, "Pomarańczowy", "Orange"), PINK(0xDB2777, "Różowy", "Pink");

    val label get() = t(pl, en)
}

/** Draws the buttons; the game and the editor share it, so the editor shows exactly what the game will. */
open class ButtonsView(context: Context) : View(context) {
    protected val dp = resources.displayMetrics.density
    protected val settings = Settings(context)
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = ResourcesCompat.getFont(context, R.font.outfit_medium)
    }

    protected fun hit(b: Button, x: Float, y: Float): Boolean {
        val dx = x - b.x * width
        val dy = y - b.y * height
        // the corners of a square button work too
        return (if (settings.shape == ButtonShape.ROUND) hypot(dx, dy) else maxOf(abs(dx), abs(dy))) <= b.size * dp / 2
    }

    private fun shape(canvas: Canvas, x: Float, y: Float, r: Float) = when (settings.shape) {
        ButtonShape.ROUND -> canvas.drawCircle(x, y, r, paint)
        ButtonShape.ROUNDED -> canvas.drawRoundRect(x - r, y - r, x + r, y + r, r * .4f, r * .4f, paint)
        ButtonShape.SQUARE -> canvas.drawRect(x - r, y - r, x + r, y + r, paint)
    }

    protected fun draw(canvas: Canvas, x: Float, y: Float, size: Float, label: String, on: Boolean, marked: Boolean = false) {
        val r = size * dp / 2
        val alpha = settings.opacity * 255 / 100
        val style = settings.style
        val colour = settings.colour.rgb
        paint.style = Paint.Style.FILL
        paint.color = if (on) colour else if (style == ButtonStyle.LIGHT) 0xFFFFFF else if (style == ButtonStyle.COLOUR) colour else 0x0A0D14
        // a pressed coloured button has nothing left to change but how solid it is
        paint.alpha = if (on && style == ButtonStyle.COLOUR) min(255, alpha + 80) else if (!on && style == ButtonStyle.OUTLINE) 0 else alpha * 3 / 4
        shape(canvas, x, y, r)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (marked) 3 * dp else if (style == ButtonStyle.OUTLINE) 2 * dp else 1.2f * dp
        paint.color = if (marked) 0xFACC15 else if (style == ButtonStyle.OUTLINE) colour else 0xFFFFFF
        paint.alpha = if (marked) 255 else if (style == ButtonStyle.OUTLINE) alpha else alpha / 2
        shape(canvas, x, y, r - paint.strokeWidth / 2)
        paint.style = Paint.Style.FILL
        paint.color = if (style == ButtonStyle.LIGHT && !on) 0x0A0D14 else 0xFFFFFF
        paint.alpha = min(255, alpha + 60)
        val lines = label.split('\n')
        paint.textSize = r * .62f
        val wide = lines.maxOf { paint.measureText(it) }
        val room = r * if (lines.size > 1) 1.5f else 1.65f
        if (wide > room) paint.textSize *= room / wide
        lines.forEachIndexed { i, line ->
            canvas.drawText(line, x, y - (paint.ascent() + paint.descent()) / 2 + (i - (lines.size - 1) / 2f) * paint.textSize, paint)
        }
    }
}

/**
 * Turns fingers into the game's mouse and keys.
 * In a world: the left side walks, the right side looks around, a short tap there uses or places, holding breaks.
 * In menus: a tap clicks, a swipe scrolls, holding for a moment and then moving drags.
 * In menus with the touchpad on: a swipe moves the arrow and a tap anywhere clicks where the arrow is, holding drags,
 * two fingers scroll, and a tap with a second finger is the right button.
 */
@SuppressLint("ViewConstructor")
class TouchControls(context: Context, private val scale: Float) : ButtonsView(context) {
    private enum class Role { WALK, LOOK, BUTTON, MENU, SECOND, NONE }

    private inner class Finger(var role: Role, var x: Float, var y: Float) {
        var startX = x
        var startY = y
        val start = SystemClock.uptimeMillis()
        var moved = false
        var holding = false
        var scrolling = false
        /** On the touchpad: another finger is down next to this one. */
        var two = false
        var button: Button? = null
        val hold = Runnable { startHold(this) }
    }

    private val hud = Install.withHud(context, Profiles.current(context))
    private val buttons = Button.inGame(Button.load(settings.buttons), hud)
    private val look = settings.look / 100f
    private val slop = 10 * dp
    private val fingers = HashMap<Int, Finger>()
    private val walkKeys = intArrayOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D)
    private val walking = BooleanArray(4)
    private val toggled = HashSet<Button>()
    private val hotbar = RectF()
    private var mouse = 0
    private var touchpad = settings.touchpad
    private var arrowX = 0f
    private var arrowY = 0f
    /** When the touch being handled happened, and the one before it: the arrow's speed comes from them. */
    private var touched = 0L
    private var touchedBefore = 0L
    private var world = false
    private var shiftClick = false
    private var rightClick = false
    private var more = false
    private val rest = Button.rest(buttons).filter { hud || it.code != KeyEvent.KEYCODE_SHIFT_RIGHT }

    /** A real keyboard or mouse is in use: the buttons step aside until the next touch. */
    var away = false
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    init {
        watch()
    }

    private fun watch() {
        val now = MouseMode.inGame()
        if (now != world) {
            world = now
            letGo()
            if (now) measureHotbar() else {
                chatMayOpen = SystemClock.uptimeMillis() + 1500
                centreArrow()
            }
            invalidate()
        }
        val field = if (now) -1 else Game.textField()
        if (field < 0) {
            if (typing) keyboard(false)
        } else if (SystemClock.uptimeMillis() < chatMayOpen && field ushr 16 > height * scale * .8f) {
            // the chat's field, at the bottom; other screens that open from a world have theirs higher and wait for a tap
            chatMayOpen = 0
            keyboard(true, field)
        }
        postDelayed(::watch, 50)
    }

    private var chatMayOpen = 0L
    private var typing = false

    /** Android moves the picture up when the keyboard would cover the field. */
    private fun keyboard(show: Boolean, field: Int = Game.textField()) {
        typing = show
        if (!show) {
            context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
            requestFocus()
        } else {
            val top = if (field < 0) height - 1 else ((field ushr 16) / scale).toInt()
            SDLActivity.showTextInput(1, 0, top, width, if (field < 0) 1 else ((field and 0xffff) / scale).toInt().coerceAtLeast(1))
        }
    }

    /** After a tap: the keyboard comes when the tap landed in the text field that is waiting. */
    private fun keyboardAfterTap(y: Float) = postDelayed({
        val field = if (world) -1 else Game.textField()
        val top = (field ushr 16) / scale
        if (field >= 0 && y > top - 14 * dp && y < top + (field and 0xffff) / scale + 14 * dp) keyboard(true, field)
    }, 150)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        measureHotbar()
        centreArrow()
    }

    /** Where the game itself puts the mouse when a menu opens. */
    private fun centreArrow() {
        arrowX = width / 2f
        arrowY = height / 2f
    }

    /** Where the game draws its nine slots, from its own GUI scale rule. */
    private fun measureHotbar() {
        val w = (width * scale).toInt()
        val h = (height * scale).toInt()
        val wanted = Options.read(settings.optionsFile())["guiScale"]?.toIntOrNull() ?: 0
        var gui = 1
        while (gui != wanted && gui < w && gui < h && w / (gui + 1) >= 320 && h / (gui + 1) >= 240) gui++
        val px = gui / scale
        hotbar.set(width / 2f - 91 * px, height - 23 * px, width / 2f + 91 * px, height.toFloat())
    }

    /** Releases everything held, so nothing stays pressed when a menu opens or the player leaves. */
    fun letGo() {
        for (f in fingers.values) {
            removeCallbacks(f.hold)
            f.role = Role.NONE
        }
        walk(false, false, false, false)
        for (b in toggled + held) if (b.code > 0) key(b.code, false)
        more = false
        toggled.clear()
        held.clear()
        if (shiftClick) key(KeyEvent.KEYCODE_SHIFT_LEFT, false)
        shiftClick = false
        rightClick = false
        if (mouse != 0) {
            mouse = 0
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_UP, lastX, lastY, MouseMode.inGame())
        }
        invalidate()
    }

    private val held = HashSet<Button>()

    fun touch(e: MotionEvent) {
        away = false
        touchedBefore = touched
        touched = e.eventTime
        val i = e.actionIndex
        val id = e.getPointerId(i)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> down(id, e.getX(i), e.getY(i))
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) fingers[e.getPointerId(p)]?.let { move(it, e.getX(p), e.getY(p)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> fingers.remove(id)?.let { up(it, true) }
            MotionEvent.ACTION_CANCEL -> {
                fingers.values.toList().also { fingers.clear() }.forEach { up(it, false) }
            }
        }
    }

    private fun down(id: Int, x: Float, y: Float) {
        val f = Finger(Role.NONE, x, y)
        fingers[id] = f
        if (!world) return menuDown(f)
        if (more) return moreDown(x, y)
        val b = buttons.lastOrNull { hit(it, x, y) }
        when {
            b != null -> {
                f.role = Role.BUTTON
                f.button = b
                press(b)
            }
            hotbar.contains(x, y) -> {
                val slot = ((x - hotbar.left) / hotbar.width() * 9).toInt().coerceIn(0, 8)
                tap(KeyEvent.KEYCODE_1 + slot)
                buzz()
            }
            x < width * .45f && fingers.values.none { it.role == Role.WALK } -> f.role = Role.WALK
            fingers.values.none { it.role == Role.LOOK } -> {
                f.role = Role.LOOK
                postDelayed(f.hold, HOLD)
            }
        }
        invalidate()
    }

    private fun move(f: Finger, x: Float, y: Float) {
        val dx = x - f.x
        val dy = y - f.y
        if (!f.moved && hypot(x - f.startX, y - f.startY) > slop) {
            f.moved = true
            if (f.role != Role.MENU) removeCallbacks(f.hold)
        }
        f.x = x
        f.y = y
        when (f.role) {
            Role.WALK -> {
                val dead = 14 * dp
                walk(y < f.startY - dead, y > f.startY + dead, x < f.startX - dead, x > f.startX + dead)
                invalidate()
            }
            Role.LOOK -> turn(dx, dy)
            // the finger on "attack" or "use" can aim at the same time
            Role.BUTTON -> if (f.button!!.code < 0 && f.moved) turn(dx, dy)
            Role.MENU -> if (touchpad) padMove(f, dx, dy) else menuMove(f, dy)
            Role.SECOND, Role.NONE -> {}
        }
    }

    private fun turn(dx: Float, dy: Float) = SDLActivity.onNativeMouse(mouse, MotionEvent.ACTION_MOVE, dx * look, dy * look, true)

    private fun up(f: Finger, click: Boolean) {
        removeCallbacks(f.hold)
        when (f.role) {
            Role.WALK -> walk(false, false, false, false)
            Role.BUTTON -> release(f.button!!)
            Role.LOOK -> if (f.holding) {
                mouse(MotionEvent.BUTTON_PRIMARY, false)
            } else if (click && !f.moved && SystemClock.uptimeMillis() - f.start < HOLD) {
                mouse(MotionEvent.BUTTON_SECONDARY, true)
                // long enough for the game to see it as a press
                postDelayed({ if (mouse and MotionEvent.BUTTON_SECONDARY != 0) mouse(MotionEvent.BUTTON_SECONDARY, false) }, 60)
            }
            Role.MENU -> if (touchpad) padUp(f, click) else menuUp(f, click)
            Role.SECOND -> fingers.values.firstOrNull { it.two }?.let { padSecondUp(it, click) }
            Role.NONE -> {}
        }
        invalidate()
    }

    private fun startHold(f: Finger) {
        if (f.role == Role.LOOK) {
            f.holding = true
            buzz()
            mouse(MotionEvent.BUTTON_PRIMARY, true)
        } else if (f.role == Role.MENU && !f.scrolling) {
            f.holding = true
            buzz()
            if (touchpad) return clickAtArrow { mouse(menuButton(), true) }
            at(f.startX, f.startY)
            mouse(menuButton(), true)
            at(f.x, f.y)
        }
    }

    // ---- the "More" panel

    private val columns = 5
    private fun moreCell(i: Int): RectF {
        val w = min(150 * dp, (width - 40 * dp) / columns)
        val h = 44 * dp
        val rows = (rest.size + columns - 1) / columns
        val left = width / 2f - w * columns / 2 + i % columns * w
        val top = height / 2f - h * rows / 2 + i / columns * h
        return RectF(left + 3 * dp, top + 3 * dp, left + w - 3 * dp, top + h - 3 * dp)
    }

    private fun moreDown(x: Float, y: Float) {
        val b = rest.indices.firstOrNull { moreCell(it).contains(x, y) }?.let { rest[it] }
        more = false
        if (b != null) {
            press(b)
            // long enough for the game to see it as a press
            if (!b.toggle) postDelayed({ release(b); invalidate() }, 60)
        }
        invalidate()
    }

    private fun drawMore(canvas: Canvas) {
        canvas.drawColor(0xB00A0D14.toInt())
        paint.textSize = 13 * dp
        rest.forEachIndexed { i, b ->
            val c = moreCell(i)
            paint.style = Paint.Style.FILL
            paint.color = if (b in toggled) 0xFF000000.toInt() or settings.colour.rgb else 0xFF1B2130.toInt()
            canvas.drawRoundRect(c, 10 * dp, 10 * dp, paint)
            paint.color = 0xFFF3F4F6.toInt()
            canvas.drawText(b.label, c.centerX(), c.centerY() - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }

    private fun press(b: Button) {
        buzz()
        if (b.code == Button.MORE) {
            more = true
            return
        }
        if (b.toggle && b in toggled) {
            toggled.remove(b)
            set(b, false)
        } else {
            if (b.toggle) toggled.add(b) else held.add(b)
            set(b, true)
        }
    }

    private fun release(b: Button) {
        if (!b.toggle && held.remove(b)) set(b, false)
    }

    private fun set(b: Button, down: Boolean) = if (b.code < 0) mouse(-b.code, down) else key(b.code, down)

    // ---- menus

    private val menuKeys = listOf("Esc", "⌨", t("Prawy\nklik", "Right\nclick"), "Shift", "Tab", "↑", t("Kursor", "Cursor"))
    private fun menuKeyAt(x: Float, y: Float) = menuKeys.indices.firstOrNull { hypot(x - menuKeyX(it), y - menuKeyY(it)) < 24 * dp }
    // the edge has room for six: the touchpad's is across from "Right click"
    private fun menuKeyX(i: Int) = if (i == CURSOR) width - 20 * dp else 20 * dp
    // three above and three below the middle of the edge, where phones held sideways have their front camera
    private fun menuKeyY(i: Int) = height / 2f + (if (i == CURSOR) -40 else if (i < 3) i * 48 - 136 else i * 48 - 104) * dp
    private fun menuButton() = if (rightClick) MotionEvent.BUTTON_SECONDARY else MotionEvent.BUTTON_PRIMARY

    private fun menuDown(f: Finger) {
        val k = menuKeyAt(f.x, f.y)
        if (k != null) {
            buzz()
            when (k) {
                0 -> tap(KeyEvent.KEYCODE_ESCAPE)
                1 -> keyboard(true)
                2 -> rightClick = !rightClick
                // finishes a command, and brings back what was written before
                4 -> tap(KeyEvent.KEYCODE_TAB)
                5 -> tap(KeyEvent.KEYCODE_DPAD_UP)
                CURSOR -> {
                    // a finger that is already down goes on as it started, not half in the other way
                    fingers.values.toList().forEach { up(it, false); it.role = Role.NONE }
                    touchpad = !touchpad
                    settings.touchpad = touchpad
                    if (touchpad) at(arrowX, arrowY)
                }
                3 -> {
                    shiftClick = !shiftClick
                    key(KeyEvent.KEYCODE_SHIFT_LEFT, shiftClick)
                }
            }
            invalidate()
            return
        }
        val first = fingers.values.firstOrNull { it !== f && it.role == Role.MENU }
        if (first != null && touchpad) {
            padSecondDown(first, f)
            return
        }
        if (first != null) {
            // a second finger is the right mouse button, where it touches
            if (first.holding) mouse(menuButton(), false)
            removeCallbacks(first.hold)
            first.role = Role.NONE
            at(f.x, f.y)
            click(MotionEvent.BUTTON_SECONDARY)
            return
        }
        f.role = Role.MENU
        if (!touchpad) at(f.x, f.y)
        postDelayed(f.hold, HOLD)
    }

    private var scrolled = 0f

    private fun menuMove(f: Finger, dy: Float) {
        if (f.holding) return at(f.x, f.y)
        if (!f.moved) return
        if (!f.scrolling) {
            f.scrolling = true
            scrolled = 0f
            removeCallbacks(f.hold)
        }
        // the wheel stays over the list the finger started on
        wheel(dy)
    }

    private fun wheel(dy: Float) {
        scrolled += dy / (22 * dp)
        val steps = scrolled.toInt()
        if (steps != 0) {
            scrolled -= steps
            SDLActivity.onNativeMouse(mouse, MotionEvent.ACTION_SCROLL, 0f, steps.toFloat(), false)
        }
    }

    private fun menuUp(f: Finger, click: Boolean) {
        if (f.holding) {
            at(f.x, f.y)
            mouse(menuButton(), false)
        } else if (click && !f.scrolling) {
            at(f.x, f.y)
            click(menuButton())
            keyboardAfterTap(f.y)
        }
    }

    // ---- menus with the touchpad

    private fun padMove(f: Finger, dx: Float, dy: Float) {
        // a finger never lies quite still: until it really moves, the arrow must not slip off a small button
        if (!f.moved && !f.holding) return
        removeCallbacks(f.hold)
        if (f.two) return wheel(dy)
        // a slow finger aims, a quick one crosses the screen
        val speed = hypot(dx, dy) / dp / (touched - touchedBefore).coerceIn(4, 50)
        val gain = (.6f + speed * 1.2f).coerceAtMost(2.4f)
        arrowX = (arrowX + dx * gain).coerceIn(0f, width - 1f)
        arrowY = (arrowY + dy * gain).coerceIn(0f, height - 1f)
        at(arrowX, arrowY)
        invalidate()
    }

    private fun padUp(f: Finger, click: Boolean) {
        if (f.holding) mouse(menuButton(), false)
        else if (click && !f.moved) {
            clickAtArrow { click(if (f.two) MotionEvent.BUTTON_SECONDARY else menuButton()) }
            keyboardAfterTap(arrowY)
        }
    }

    private fun padSecondDown(first: Finger, second: Finger) {
        // while something is dragged, a second finger changes nothing
        if (first.holding || first.two) return
        removeCallbacks(first.hold)
        second.role = Role.SECOND
        first.two = true
        first.moved = false
        first.startX = first.x
        first.startY = first.y
        scrolled = 0f
    }

    private fun padSecondUp(first: Finger, click: Boolean) {
        if (click && !first.moved) clickAtArrow { click(MotionEvent.BUTTON_SECONDARY) }
        // the finger that stays moves the arrow again, and does not click when it goes
        first.two = false
        first.moved = true
    }

    private fun clickAtArrow(press: () -> Unit) {
        at(arrowX, arrowY)
        press()
    }

    private val arrow = Path().apply {
        // the tip is at 0, 0: exactly where the click lands
        moveTo(0f, 0f); lineTo(0f, 17f); lineTo(4f, 13.2f); lineTo(6.6f, 19f); lineTo(9.2f, 17.9f); lineTo(6.7f, 12.2f); lineTo(12f, 12f); close()
    }

    private fun drawArrow(canvas: Canvas) {
        canvas.save()
        canvas.translate(arrowX, arrowY)
        canvas.scale(1.2f * dp, 1.2f * dp)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawPath(arrow, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f
        paint.color = 0xFF0A0D14.toInt()
        canvas.drawPath(arrow, paint)
        canvas.restore()
    }

    // ---- what the game gets

    private var lastX = 0f
    private var lastY = 0f

    private fun at(x: Float, y: Float) {
        lastX = x * scale
        lastY = y * scale
        SDLActivity.onNativeMouse(mouse, MotionEvent.ACTION_MOVE, lastX, lastY, false)
    }

    private fun click(button: Int) {
        mouse(button, true)
        mouse(button, false)
    }

    private fun mouse(button: Int, down: Boolean) {
        mouse = if (down) mouse or button else mouse and button.inv()
        val action = if (down) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP
        if (world) SDLActivity.onNativeMouse(mouse, action, 0f, 0f, true) else SDLActivity.onNativeMouse(mouse, action, lastX, lastY, false)
    }

    private fun key(code: Int, down: Boolean) = if (down) SDLActivity.onNativeKeyDown(code) else SDLActivity.onNativeKeyUp(code)

    private fun tap(code: Int) {
        key(code, true)
        key(code, false)
    }

    private fun walk(vararg now: Boolean) {
        for (i in 0 until 4) if (now[i] != walking[i]) {
            walking[i] = now[i]
            key(walkKeys[i], now[i])
        }
    }

    private fun buzz() {
        if (settings.vibration) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    override fun onDraw(canvas: Canvas) {
        if (away) return
        if (!world) {
            menuKeys.forEachIndexed { i, label -> draw(canvas, menuKeyX(i), menuKeyY(i), 38f, label, i == 2 && rightClick || i == 3 && shiftClick || i == CURSOR && touchpad) }
            if (touchpad) drawArrow(canvas)
            return
        }
        if (more) return drawMore(canvas)
        // "More" is lit while something from its panel stays on
        for (b in buttons) draw(canvas, b.x * width, b.y * height, b.size, b.label, b in held || b in toggled || b.code == Button.MORE && toggled.any { it in rest })
        fingers.values.firstOrNull { it.role == Role.WALK }?.let {
            draw(canvas, it.startX, it.startY, 110f, "", false)
            val far = hypot(it.x - it.startX, it.y - it.startY).coerceAtLeast(1f)
            val k = min(1f, 40 * dp / far)
            draw(canvas, it.startX + (it.x - it.startX) * k, it.startY + (it.y - it.startY) * k, 44f, "", true)
        }
    }

    private companion object {
        const val HOLD = 300L
        const val CURSOR = 6
    }
}
