package pl.slashclient.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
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
        )

        fun load(json: String?): MutableList<Button> = try {
            JSONArray(json!!).let { a ->
                MutableList(a.length()) { i ->
                    a.getJSONObject(i).run { Button(getInt("code"), getString("label"), getDouble("x").toFloat(), getDouble("y").toFloat(), getDouble("size").toFloat(), getBoolean("toggle")) }
                }
            }
        } catch (e: Exception) {
            defaults().toMutableList()
        }

        fun save(buttons: List<Button>) = JSONArray(buttons.map { it.json() }).toString()
    }
}

/** Draws the buttons; the game and the editor share it, so the editor shows exactly what the game will. */
open class ButtonsView(context: Context) : View(context) {
    protected val dp = resources.displayMetrics.density
    protected val settings = Settings(context)
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = ResourcesCompat.getFont(context, R.font.outfit_medium)
    }

    protected fun hit(b: Button, x: Float, y: Float) = hypot(x - b.x * width, y - b.y * height) <= b.size * dp / 2

    protected fun draw(canvas: Canvas, x: Float, y: Float, size: Float, label: String, on: Boolean, marked: Boolean = false) {
        val r = size * dp / 2
        val alpha = settings.opacity * 255 / 100
        paint.style = Paint.Style.FILL
        paint.color = if (on) 0x3B82F6 else 0x0A0D14
        paint.alpha = alpha * 3 / 4
        canvas.drawCircle(x, y, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (marked) 3 * dp else 1.2f * dp
        paint.color = if (marked) 0xFACC15 else 0xFFFFFF
        paint.alpha = if (marked) 255 else alpha / 2
        canvas.drawCircle(x, y, r - paint.strokeWidth / 2, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFFF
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
 */
@SuppressLint("ViewConstructor")
class TouchControls(context: Context, private val scale: Float) : ButtonsView(context) {
    private enum class Role { WALK, LOOK, BUTTON, MENU, NONE }

    private inner class Finger(var role: Role, var x: Float, var y: Float) {
        val startX = x
        val startY = y
        val start = SystemClock.uptimeMillis()
        var moved = false
        var holding = false
        var scrolling = false
        var button: Button? = null
        val hold = Runnable { startHold(this) }
    }

    private val buttons = Button.load(settings.buttons)
    private val look = settings.look / 100f
    private val slop = 10 * dp
    private val fingers = HashMap<Int, Finger>()
    private val walkKeys = intArrayOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_D)
    private val walking = BooleanArray(4)
    private val toggled = HashSet<Button>()
    private val hotbar = RectF()
    private var mouse = 0
    private var world = false
    private var shiftClick = false
    private var rightClick = false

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
            if (now) measureHotbar() else chatMayOpen = SystemClock.uptimeMillis() + 1500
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = measureHotbar()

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
        for (b in buttons) if (b.code > 0 && (b in toggled || b in held)) key(b.code, false)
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
            Role.MENU -> menuMove(f, dy)
            Role.NONE -> {}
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
            Role.MENU -> menuUp(f, click)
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
            at(f.startX, f.startY)
            mouse(menuButton(), true)
            at(f.x, f.y)
        }
    }

    private fun press(b: Button) {
        buzz()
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

    private val menuKeys = listOf("⌨", t("Prawy\nklik", "Right\nclick"), "Shift")
    private fun menuKeyAt(x: Float, y: Float) = menuKeys.indices.firstOrNull { hypot(x - 20 * dp, y - menuKeyY(it)) < 24 * dp }
    // two above and one below the middle of the edge, where phones held sideways have their front camera
    private fun menuKeyY(i: Int) = height / 2f + (if (i < 2) i * 48 - 88 else 40) * dp
    private fun menuButton() = if (rightClick) MotionEvent.BUTTON_SECONDARY else MotionEvent.BUTTON_PRIMARY

    private fun menuDown(f: Finger) {
        val k = menuKeyAt(f.x, f.y)
        if (k != null) {
            buzz()
            when (k) {
                0 -> keyboard(true)
                1 -> rightClick = !rightClick
                2 -> {
                    shiftClick = !shiftClick
                    key(KeyEvent.KEYCODE_SHIFT_LEFT, shiftClick)
                }
            }
            invalidate()
            return
        }
        val first = fingers.values.firstOrNull { it !== f && it.role == Role.MENU }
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
        at(f.x, f.y)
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
            menuKeys.forEachIndexed { i, label -> draw(canvas, 20 * dp, menuKeyY(i), 38f, label, i == 1 && rightClick || i == 2 && shiftClick) }
            return
        }
        for (b in buttons) draw(canvas, b.x * width, b.y * height, b.size, b.label, b in held || b in toggled)
        fingers.values.firstOrNull { it.role == Role.WALK }?.let {
            draw(canvas, it.startX, it.startY, 110f, "", false)
            val far = hypot(it.x - it.startX, it.y - it.startY).coerceAtLeast(1f)
            val k = min(1f, 40 * dp / far)
            draw(canvas, it.startX + (it.x - it.startX) * k, it.startY + (it.y - it.startY) * k, 44f, "", true)
        }
    }

    private companion object {
        const val HOLD = 300L
    }
}
