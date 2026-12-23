package pl.slashclient.launcher

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import kotlin.concurrent.thread
import kotlin.math.hypot

/** The on-screen buttons over a landscape from the game: drag to move, tap one to change it, tap elsewhere for the menu. */
class EditorActivity : Activity() {
    private val settings by lazy { Settings(this) }
    private lateinit var buttons: MutableList<Button>
    private lateinit var view: Editor

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        buttons = Button.load(settings.buttons)
        view = Editor()
        setContentView(view)
        thread {
            val picture = Install.landscape(filesDir)?.let { BitmapFactory.decodeFile(it.path) } ?: return@thread
            runOnUiThread { view.landscape = picture; view.invalidate() }
        }
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        @Suppress("DEPRECATION")
        if (android.os.Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
        else window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
    }

    private fun changed() {
        settings.buttons = Button.save(buttons)
        view.invalidate()
    }

    /** What a new button can press: names of keys the way Android knows them. */
    private val keys = Button.actions + (KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z).map { val c = ('A' + (it - KeyEvent.KEYCODE_A)).toString(); Triple(it, c, t("Klawisz $c", "Key $c")) } +
        (KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12).map { val c = "F${it - KeyEvent.KEYCODE_F1 + 1}"; Triple(it, c, t("Klawisz $c", "Key $c")) }

    /** Stays open and leaves the screen bright, so every choice shows at once on the buttons behind it. */
    private fun <T> pick(title: String, all: List<T>, now: T, label: (T) -> String, set: (T) -> Unit) =
        AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(all.map(label).toTypedArray(), all.indexOf(now)) { _, i -> set(all[i]); view.invalidate() }
            .setPositiveButton(t("Gotowe", "Done"), null).show().window!!.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)

    private fun menu(x: Float, y: Float) {
        val items = arrayOf(t("Dodaj przycisk tutaj", "Add a button here"), t("Kształt przycisków", "Button shape"), t("Styl przycisków", "Button style"), t("Kolor przycisków", "Button colour"), t("Przezroczystość", "Opacity"), t("Przywróć układ domyślny", "Back to the default layout"), t("Gotowe", "Done"))
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> AlertDialog.Builder(this).setItems(keys.map { it.third }.toTypedArray()) { _, k ->
                    buttons.add(Button(keys[k].first, keys[k].second, x, y, 50f, keys[k].first == KeyEvent.KEYCODE_SHIFT_LEFT || keys[k].first == KeyEvent.KEYCODE_CTRL_LEFT))
                    changed()
                }.show()
                1 -> pick(t("Kształt przycisków", "Button shape"), ButtonShape.entries, settings.shape, { it.label }) { settings.shape = it }
                2 -> pick(t("Styl przycisków", "Button style"), ButtonStyle.entries, settings.style, { it.label }) { settings.style = it }
                3 -> pick(t("Kolor przycisków", "Button colour"), ButtonColour.entries, settings.colour, { it.label }) { settings.colour = it }
                4 -> pick(t("Przezroczystość", "Opacity"), listOf(20, 40, 60, 80, 100), settings.opacity, { "$it%" }) { settings.opacity = it }
                5 -> AlertDialog.Builder(this).setMessage(t("Przywrócić układ domyślny? Twój zniknie.", "Go back to the default layout? Yours will be gone."))
                    .setPositiveButton(t("Przywróć", "Restore")) { _, _ -> buttons = Button.defaults().toMutableList(); changed() }.setNegativeButton(t("Anuluj", "Cancel"), null).show()
                6 -> finish()
            }
        }.show()
    }

    private fun change(b: Button) {
        val items = arrayOf(t("Większy", "Bigger"), t("Mniejszy", "Smaller"), if (b.toggle) t("Działa tylko, gdy trzymasz", "Works only while held") else t("Włącza się i wyłącza dotknięciem", "A tap turns it on and off"), t("Usuń", "Remove"))
            .let { if (b.code == Button.MORE) it.copyOf(2).requireNoNulls() else it }
        AlertDialog.Builder(this).setTitle(b.label).setItems(items) { _, i ->
            when (i) {
                0 -> b.size = (b.size + 10).coerceAtMost(120f)
                1 -> b.size = (b.size - 10).coerceAtLeast(30f)
                2 -> b.toggle = !b.toggle
                3 -> buttons.remove(b)
            }
            changed()
        }.show()
    }

    private inner class Editor : ButtonsView(this@EditorActivity) {
        var landscape: Bitmap? = null
        private var dragged: Button? = null
        private var startX = 0f
        private var startY = 0f
        private var moved = false
        private val smooth = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

        init {
            setBackgroundColor(0xFF24452F.toInt())
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragged = buttons.lastOrNull { hit(it, e.x, e.y) }
                    startX = e.x
                    startY = e.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (hypot(e.x - startX, e.y - startY) > 10 * dp) moved = true
                    if (moved) dragged?.let {
                        it.x = (e.x / width).coerceIn(.02f, .98f)
                        it.y = (e.y / height).coerceIn(.04f, .96f)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val b = dragged
                    if (moved) { if (b != null) changed() } else if (b != null) change(b) else menu(e.x / width, e.y / height)
                    dragged = null
                    invalidate()
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            landscape?.let { p ->
                // fills the screen, cut where it does not fit
                val k = maxOf(width / p.width.toFloat(), height / p.height.toFloat())
                canvas.save()
                canvas.translate((width - p.width * k) / 2, (height - p.height * k) / 2)
                canvas.scale(k, k)
                canvas.drawBitmap(p, 0f, 0f, smooth)
                canvas.restore()
                canvas.drawColor(0x40000000)
            }
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = 0xCCFFFFFF.toInt()
            paint.textSize = 15 * dp
            canvas.drawText(t("Przeciągnij przycisk, żeby go przesunąć. Dotknij go, żeby zmienić.", "Drag a button to move it. Tap it to change it."), width / 2f, height * .42f, paint)
            canvas.drawText(t("Dotknij pustego miejsca, żeby dodać przycisk albo skończyć.", "Tap an empty place to add a button or to finish."), width / 2f, height * .42f + 24 * dp, paint)
            // one of them drawn as pressed, so its colour can be seen here too
            val pressed = buttons.firstOrNull { it.code == KeyEvent.KEYCODE_SPACE }
            for (b in buttons) draw(canvas, b.x * width, b.y * height, b.size, b.label, b === pressed, b === dragged)
        }
    }
}
