package pl.slashclient.launcher

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Canvas
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import kotlin.math.hypot

/** The on-screen buttons over an empty screen: drag to move, tap one to change it, tap elsewhere for the menu. */
class EditorActivity : Activity() {
    private val settings by lazy { Settings(this) }
    private lateinit var buttons: MutableList<Button>
    private lateinit var view: Editor

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        buttons = Button.load(settings.buttons)
        view = Editor()
        setContentView(view)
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
    private val keys = listOf(
        Triple(Button.ATTACK, t("Atak", "Attack"), t("Atak / kopanie", "Attack / break")), Triple(Button.USE, t("Użyj", "Use"), t("Użyj / postaw", "Use / place")),
        Triple(Button.PICK, t("Weź", "Pick"), t("Weź blok", "Pick block")), Triple(KeyEvent.KEYCODE_SPACE, t("Skok", "Jump"), t("Skok", "Jump")),
        Triple(KeyEvent.KEYCODE_SHIFT_LEFT, t("Kucaj", "Sneak"), t("Kucanie", "Sneak")), Triple(KeyEvent.KEYCODE_CTRL_LEFT, t("Bieg", "Run"), t("Bieg", "Sprint")),
        Triple(KeyEvent.KEYCODE_F, t("Zamień", "Swap"), t("Zamień rękę (F)", "Swap hands (F)")), Triple(KeyEvent.KEYCODE_TAB, "Tab", t("Lista graczy (Tab)", "Player list (Tab)")),
        Triple(KeyEvent.KEYCODE_SHIFT_RIGHT, "SC", t("Menu SlashClient", "SlashClient menu")), Triple(KeyEvent.KEYCODE_ESCAPE, "II", t("Pauza", "Pause")),
        Triple(KeyEvent.KEYCODE_SLASH, "/", t("Komenda (/)", "Command (/)")),
    ) + (KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z).map { val c = ('A' + (it - KeyEvent.KEYCODE_A)).toString(); Triple(it, c, t("Klawisz $c", "Key $c")) } +
        (KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12).map { val c = "F${it - KeyEvent.KEYCODE_F1 + 1}"; Triple(it, c, t("Klawisz $c", "Key $c")) }

    private fun menu(x: Float, y: Float) {
        val items = arrayOf(t("Dodaj przycisk tutaj", "Add a button here"), t("Przezroczystość", "Opacity"), t("Przywróć układ domyślny", "Back to the default layout"), t("Gotowe", "Done"))
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> AlertDialog.Builder(this).setItems(keys.map { it.third }.toTypedArray()) { _, k ->
                    buttons.add(Button(keys[k].first, keys[k].second, x, y, 50f, keys[k].first == KeyEvent.KEYCODE_SHIFT_LEFT || keys[k].first == KeyEvent.KEYCODE_CTRL_LEFT))
                    changed()
                }.show()
                1 -> listOf(20, 40, 60, 80, 100).let { all -> AlertDialog.Builder(this).setItems(all.map { "$it%" }.toTypedArray()) { _, k -> settings.opacity = all[k]; view.invalidate() }.show() }
                2 -> AlertDialog.Builder(this).setMessage(t("Przywrócić układ domyślny? Twój zniknie.", "Go back to the default layout? Yours will be gone."))
                    .setPositiveButton(t("Przywróć", "Restore")) { _, _ -> buttons = Button.defaults().toMutableList(); changed() }.setNegativeButton(t("Anuluj", "Cancel"), null).show()
                3 -> finish()
            }
        }.show()
    }

    private fun change(b: Button) {
        val items = arrayOf(t("Większy", "Bigger"), t("Mniejszy", "Smaller"), if (b.toggle) t("Działa tylko, gdy trzymasz", "Works only while held") else t("Włącza się i wyłącza dotknięciem", "A tap turns it on and off"), t("Usuń", "Remove"))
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
        private var dragged: Button? = null
        private var startX = 0f
        private var startY = 0f
        private var moved = false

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
            paint.style = android.graphics.Paint.Style.FILL
            paint.color = 0xCCFFFFFF.toInt()
            paint.textSize = 15 * dp
            canvas.drawText(t("Przeciągnij przycisk, żeby go przesunąć. Dotknij go, żeby zmienić.", "Drag a button to move it. Tap it to change it."), width / 2f, height * .42f, paint)
            canvas.drawText(t("Dotknij pustego miejsca, żeby dodać przycisk albo skończyć.", "Tap an empty place to add a button or to finish."), width / 2f, height * .42f + 24 * dp, paint)
            for (b in buttons) draw(canvas, b.x * width, b.y * height, b.size, b.label, false, b === dragged)
        }
    }
}
