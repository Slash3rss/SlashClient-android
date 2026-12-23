package pl.slashclient.launcher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import android.util.TypedValue
import android.widget.TextView
import java.io.IOException
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs

/** How warm the phone is, as far as Android tells an app: the battery, how hard Android slows things down, and the power used. */
class Heat(val battery: Float, val status: Int, val headroom: Float, val watts: Float, val freeMb: Long, val cpu: Float? = null, val gpu: Float? = null) {
    /** 0 all well, 1 warm, 2 Android already slows the game down. */
    val level get() = when {
        status >= PowerManager.THERMAL_STATUS_MODERATE || headroom >= 1f || battery >= 45 -> 2
        status == PowerManager.THERMAL_STATUS_LIGHT || headroom >= .85f || battery >= 40 -> 1
        else -> 0
    }

    fun text(): String = listOfNotNull(
        cpu?.let { "CPU ${it.toInt()} °C" }, gpu?.let { "GPU ${it.toInt()} °C" },
        t("Bateria ", "Battery ") + String.format(Locale.getDefault(), "%.1f °C", battery),
        // 100% is where Android begins to slow the processor and the graphics down
        if (headroom.isNaN() || headroom <= 0) null else t("nagrzanie ", "heat ") + "${(headroom * 100).toInt()}%",
        when (status) {
            PowerManager.THERMAL_STATUS_NONE -> null
            PowerManager.THERMAL_STATUS_LIGHT -> t("lekko zwalnia", "slows a little")
            PowerManager.THERMAL_STATUS_MODERATE -> t("zwalnia", "slows down")
            else -> t("mocno zwalnia", "slows a lot")
        },
        if (watts > 0) String.format(Locale.getDefault(), "%.1f W", watts) else null,
        "RAM ${freeMb} MB " + t("wolne", "free"),
    ).joinToString(" · ")

    companion object {
        fun read(context: Context): Heat {
            val b = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val power = context.getSystemService(PowerManager::class.java)
            // while charging this is what goes into the battery, not what the game uses
            val charging = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            val current = context.getSystemService(BatteryManager::class.java).getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            val (cpu, gpu) = chips(context)
            return Heat(
                (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f, power.currentThermalStatus,
                if (Build.VERSION.SDK_INT >= 30) power.getThermalHeadroom(0) else Float.NaN,
                if (charging) 0f else watts(current, b?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0),
                ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.availMem shr 20,
                cpu, gpu,
            )
        }

        const val PERMISSION = "android.permission.DUMP"

        /**
         * The processor and the graphics. Android keeps them from apps, but tells them in its own report to an app that got
         * the permission from a computer: adb shell pm grant pl.slashclient.launcher android.permission.DUMP
         */
        private fun chips(context: Context): Pair<Float?, Float?> {
            if (context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED) return null to null
            return try {
                val p = ProcessBuilder("/system/bin/dumpsys", "-t", "2", "thermalservice").redirectErrorStream(true).start()
                chips(p.inputStream.bufferedReader().use { it.readText() })
            } catch (e: IOException) {
                null to null
            }
        }

        /** Only the readings of this moment: the report also has older ones and the limits. A Galaxy has one for the whole chip. */
        fun chips(report: String): Pair<Float?, Float?> {
            val now = report.substringAfter("Current temperatures from HAL:", "").substringBefore("Current cooling")
            val all = Regex("mValue=([\\d.]+), mType=([01]),").findAll(now).map { it.groupValues[2] to it.groupValues[1].toFloat() }.filter { it.second > 0 }.toList()
            fun of(type: String) = all.filter { it.first == type }.maxOfOrNull { it.second }
            return of("0") to of("1")
        }

        /** From the current and millivolts. Android says microamperes, but Samsung's phones give milliamperes. */
        fun watts(current: Long, millivolts: Int): Float {
            if (current == Long.MIN_VALUE || current == 0L) return 0f
            val milliamperes = abs(current).let { if (it > 20_000) it / 1000f else it.toFloat() }
            return milliamperes * millivolts / 1_000_000f
        }
    }
}

/** The line at the top of the game, and in the log to look at after playing. */
@SuppressLint("ViewConstructor")
class HeatLine(context: Context) : TextView(context) {
    private var rounds = 0
    private val round = object : Runnable {
        override fun run() {
            // the report on the chips takes a moment, and touches must not wait for it
            thread(isDaemon = true) {
                val h = Heat.read(context)
                if (rounds++ % 6 == 0) Log.i("SlashHeat", "cpu=${h.cpu} gpu=${h.gpu} battery=${h.battery} status=${h.status} headroom=${h.headroom} watts=${h.watts} freeMb=${h.freeMb}")
                post {
                    text = h.text()
                    setTextColor(when (h.level) { 0 -> Color.WHITE; 1 -> 0xFFFACC15.toInt(); else -> 0xFFF87171.toInt() })
                }
            }
            // Android answers about the headroom at most about once a second
            postDelayed(this, 5_000)
        }
    }

    init {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setBackgroundColor(0x99000000.toInt())
        val side = (6 * resources.displayMetrics.density).toInt()
        setPadding(side, side / 3, side, side / 3)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(round) }
    override fun onDetachedFromWindow() { removeCallbacks(round); super.onDetachedFromWindow() }
}
