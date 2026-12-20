package com.dosbil.ecakombi

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View

/** iOS tarzı ortak renkler ve yardımcılar. */
object Ui {
    // Tema: Siyah (varsayılan) / Beyaz — prefs "tema" ile saklanır
    var light = false; private set
    var BG = Color.BLACK; private set
    var FG = Color.WHITE; private set
    var CARD = Color.parseColor("#1C1C1E"); private set
    var CARD2 = Color.parseColor("#2C2C2E"); private set
    var SEP = Color.parseColor("#3A3A3C"); private set
    var GRAY = Color.parseColor("#8E8E93"); private set

    fun load(ctx: android.content.Context) = apply(ctx.getSharedPreferences("kombi", 0).getString("tema", "siyah") == "beyaz")

    fun apply(isLight: Boolean) {
        light = isLight
        if (isLight) {
            BG = Color.parseColor("#F2F2F7"); FG = Color.BLACK; CARD = Color.WHITE
            CARD2 = Color.parseColor("#E5E5EA"); SEP = Color.parseColor("#D1D1D6"); GRAY = Color.parseColor("#6E6E73")
        } else {
            BG = Color.BLACK; FG = Color.WHITE; CARD = Color.parseColor("#1C1C1E")
            CARD2 = Color.parseColor("#2C2C2E"); SEP = Color.parseColor("#3A3A3C"); GRAY = Color.parseColor("#8E8E93")
        }
    }

    /** Durum ikonu için soluk arka plan (temaya göre). */
    fun tint(color: Int) = if (light) Color.argb(46, Color.red(color), Color.green(color), Color.blue(color)) else dark(color)
    val ORANGE = Color.parseColor("#FF9F0A")
    val ORANGE_DARK = Color.parseColor("#3A1F00")
    val BLUE = Color.parseColor("#0A84FF")
    val PURPLE = Color.parseColor("#BF5AF2")
    val GREEN = Color.parseColor("#30D158")
    val RED = Color.parseColor("#FF453A")

    val OPTION_NAMES = linkedMapOf("home" to "Evde", "away" to "Dışarıda", "sleep" to "Uyku", "custom" to "Özel", "frozen" to "Kapalı")
    val OPTION_ICONS = mapOf("home" to "🏠", "away" to "🚶", "sleep" to "🌙", "custom" to "⭐", "frozen" to "❄️")
    val MODE_NAMES = linkedMapOf("manual" to "Manuel", "schedule" to "Haftalık Program", "auto" to "Otomatik")
    val MODE_ICONS = mapOf("manual" to "✋", "schedule" to "📅", "auto" to "🧭")

    fun optionColor(o: String) = when (o) {
        "home" -> ORANGE; "away" -> BLUE; "sleep" -> PURPLE; "custom" -> GREEN; else -> GRAY
    }

    fun round(color: Int, radiusPx: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radiusPx }
    fun circle(color: Int) = GradientDrawable().apply { setColor(color); shape = GradientDrawable.OVAL }

    /** Rengi koyulaştırır (ikon arka planı için). */
    fun dark(color: Int, f: Float = 0.25f) =
        Color.rgb((Color.red(color) * f).toInt(), (Color.green(color) * f).toInt(), (Color.blue(color) * f).toInt())
}

/**
 * Dikey ayar paneli. Değeri parmağın konumu değil, kaydırma miktarı belirler:
 * her kısa kaydırma (yaklaşık 18 dp) 0,1° artırır/azaltır ve tık diye titreşir.
 */
class VSlider(ctx: Context) : View(ctx) {
    var min = 15.0
    var max = 28.0
    var value = 21.0
        set(v) { field = (Math.round(v.coerceIn(min, max) * 10) / 10.0); invalidate() }
    var onChange: ((Double) -> Unit)? = null
    var onRelease: ((Double) -> Unit)? = null
    var enabledLook = true
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.CARD2 }
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ORANGE }
    private val pTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 20 * d; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val pHint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15 * d; textAlign = Paint.Align.CENTER }
    private val clip = Path()
    private val stepPx get() = 18 * d
    private var lastY = 0f
    private var acc = 0f
    private var moved = 0

    private val vib: android.os.Vibrator? by lazy {
        if (android.os.Build.VERSION.SDK_INT >= 31)
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator)
    }

    private fun tick() {
        val v = vib ?: return
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 29)
                v.vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_TICK))
            else v.vibrate(android.os.VibrationEffect.createOneShot(12, 80))
        }
    }

    override fun onDraw(c: Canvas) {
        val r = 26 * d
        val w = width.toFloat(); val h = height.toFloat()
        clip.reset(); clip.addRoundRect(RectF(0f, 0f, w, h), r, r, Path.Direction.CW)
        c.save(); c.clipPath(clip)
        pBg.color = Ui.CARD2
        c.drawRect(0f, 0f, w, h, pBg)
        val frac = ((value - min) / (max - min)).toFloat()
        pFill.color = if (enabledLook) Ui.ORANGE else Ui.GRAY
        c.drawRect(0f, h * (1 - frac), w, h, pFill)
        c.restore()
        // Üstte ok ipuçları, altta °C
        val fillTop = h * (1 - frac)
        pHint.color = if (fillTop < 30 * d) Color.WHITE else Ui.GRAY
        c.drawText("▲", w / 2, 24 * d, pHint)
        pTxt.color = if (frac > 0.12f) Color.WHITE else Ui.GRAY
        c.drawText("°C", w / 2, h - 16 * d, pTxt)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastY = e.y; acc = 0f; moved = 0
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                acc += lastY - e.y; lastY = e.y
                while (Math.abs(acc) >= stepPx) {
                    val dir = if (acc > 0) 1 else -1
                    acc -= dir * stepPx
                    step(dir)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // Kısa bir hızlı kaydırma da en az bir adım sayılır
                if (moved == 0 && Math.abs(acc) > 6 * d) step(if (acc > 0) 1 else -1)
                parent?.requestDisallowInterceptTouchEvent(false)
                if (moved != 0) onRelease?.invoke(value)
            }
        }
        return true
    }

    private fun step(dir: Int) {
        if (!enabledLook) { moved++; return }
        val old = value
        value = value + 0.1 * dir
        if (value != old) { moved++; tick(); onChange?.invoke(value) }
    }
}

/**
 * Günlük program şeridi. Geçişler (dakika -> durum) renkli bloklar olarak çizilir;
 * iki renk arasındaki sınır parmakla sağa/sola çekilir (15 dk adım).
 */
class TimelineView(ctx: Context) : View(ctx) {
    /** Sıralı geçişler: dakika (0..1439) -> durum. İlk eleman her zaman 0. */
    var items = mutableListOf<Pair<Int, String>>()
        set(v) { field = v; invalidate() }
    var onChanged: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private val pBlock = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pHandle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.FG }
    private val pTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.GRAY; textSize = 11 * d }
    private val pTip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.FG; textSize = 14 * d; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val pTipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.CARD2 }
    private val clip = Path()
    private var drag = -1

    private val padX get() = 10 * d
    private val barTop get() = 30 * d
    private val barH get() = 34 * d
    private fun x(min: Int) = padX + (width - 2 * padX) * (min / 1440f)
    private fun minAt(px: Float) = (((px - padX) / (width - 2 * padX)) * 1440).toInt()

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), (84 * d).toInt())
    }

    override fun onDraw(c: Canvas) {
        val top = barTop; val bot = barTop + barH
        clip.reset(); clip.addRoundRect(RectF(padX, top, width - padX, bot), 10 * d, 10 * d, Path.Direction.CW)
        c.save(); c.clipPath(clip)
        for (i in items.indices) {
            val a = items[i].first
            val b = if (i + 1 < items.size) items[i + 1].first else 1440
            pBlock.color = Ui.optionColor(items[i].second)
            c.drawRect(x(a), top, x(b), bot, pBlock)
        }
        c.restore()
        for (i in 1 until items.size) {
            val xx = x(items[i].first)
            c.drawRoundRect(RectF(xx - 3 * d, top - 4 * d, xx + 3 * d, bot + 4 * d), 3 * d, 3 * d, pHandle)
        }
        for (h in 0..24 step 6) {
            pTxt.textAlign = when (h) { 0 -> Paint.Align.LEFT; 24 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            c.drawText(String.format("%02d", h), x(h * 60), bot + 18 * d, pTxt)
        }
        if (drag > 0) {
            val m = items[drag].first; val xx = x(m).coerceIn(34 * d, width - 34 * d)
            c.drawRoundRect(RectF(xx - 30 * d, 0f, xx + 30 * d, 24 * d), 8 * d, 8 * d, pTipBg)
            c.drawText(hhmm(m), xx, 17 * d, pTip)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                drag = -1; var best = 24 * d
                for (i in 1 until items.size) {
                    val dist = Math.abs(x(items[i].first) - e.x)
                    if (dist < best) { best = dist; drag = i }
                }
                if (drag > 0) { parent?.requestDisallowInterceptTouchEvent(true); invalidate(); return true }
                return false
            }
            MotionEvent.ACTION_MOVE -> if (drag > 0) {
                val lo = items[drag - 1].first + 15
                val hi = (if (drag + 1 < items.size) items[drag + 1].first else 1440) - 15
                val m = (Math.round(minAt(e.x) / 15f) * 15).coerceIn(lo, hi)
                if (m != items[drag].first) { items[drag] = m to items[drag].second; onChanged?.invoke() }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                drag = -1; parent?.requestDisallowInterceptTouchEvent(false); invalidate()
            }
        }
        return true
    }

    companion object {
        fun hhmm(m: Int) = String.format("%02d:%02d", m / 60, m % 60)
    }
}
