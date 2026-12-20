package com.dosbil.ecakombi

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

/** Günlük rapor: kombinin çalıştığı saatler (mavi), iç ve dış sıcaklık çizgileri. */
class ReportActivity : Activity() {
    private val api = CosaApi()
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var chart: ChartView
    private lateinit var tvDay: TextView
    private lateinit var tvSum: TextView
    private var dayOffset = 0          // 0 = son 24 saat, -1 = dün ...
    private var endpointId = ""

    private val bg get() = Ui.BG
    private val card get() = Ui.CARD
    private val dim get() = Ui.GRAY

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun shape(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(12).toFloat() }
    private fun btn(s: String, f: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; setTextColor(Ui.FG); background = shape(card); setOnClickListener { f() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.load(this)
        window.navigationBarColor = Ui.BG
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (Ui.light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0
        window.statusBarColor = bg
        api.token = intent.getStringExtra("token")
        endpointId = intent.getStringExtra("endpoint") ?: ""

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(16), dp(24), dp(16), dp(16))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(btn("‹") { dayOffset--; load() }, LinearLayout.LayoutParams(dp(56), dp(48)))
        tvDay = TextView(this).apply { setTextColor(Ui.FG); textSize = 17f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD }
        top.addView(tvDay, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(btn("›") { if (dayOffset < 0) { dayOffset++; load() } }, LinearLayout.LayoutParams(dp(56), dp(48)))
        root.addView(top)

        tvSum = TextView(this).apply { setTextColor(dim); textSize = 14f; gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(6)) }
        root.addView(tvSum)

        chart = ChartView(this)
        // Sağa/sola kaydırarak gün değiştir
        val gd = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1?.x ?: e2.x)
                if (Math.abs(dx) < dp(60) || Math.abs(vx) < Math.abs(vy)) return false
                if (dx > 0) { dayOffset--; load() } else if (dayOffset < 0) { dayOffset++; load() }
                return true
            }
        })
        chart.setOnTouchListener { _, ev -> gd.onTouchEvent(ev) }
        root.addView(chart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val legend = TextView(this).apply {
            setTextColor(dim); textSize = 13f; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0)
            text = "■ Kombi çalıştı   — İç sıcaklık   — Dış sıcaklık   ┄ Hedef"
        }
        root.addView(legend)
        root.addView(btn("Kapat") { finish() }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(10) })
        setContentView(root)
        load()
    }

    companion object {
        fun parse(r: JSONObject): List<ChartView.P> {
            val data = r.optJSONObject("report")?.optJSONArray("data")
            val pts = mutableListOf<ChartView.P>()
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            if (data != null) for (i in 0 until data.length()) {
                val o = data.optJSONObject(i) ?: continue
                val t = runCatching { iso.parse(o.optString("time"))!!.time }.getOrNull() ?: continue
                fun d(k: String) = if (o.has(k) && !o.isNull(k)) o.optDouble(k).takeIf { !it.isNaN() } else null
                fun b(k: String) = if (o.has(k) && !o.isNull(k)) o.optBoolean(k) else null
                pts += ChartView.P(t, d("temperature"), d("outsideTemperature"), d("targetTemperature"),
                    b("combiStateOn"), b("offline") == true || b("pairLost") == true)
            }
            pts.sortBy { it.t }
            return pts
        }
    }

    private fun load() {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, dayOffset) }
        val start = if (dayOffset == 0) null else SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        tvDay.text = if (dayOffset == 0) "Son 24 saat"
                     else SimpleDateFormat("d MMMM yyyy, EEEE", Locale("tr")).format(cal.time)
        tvSum.text = "Yükleniyor…"
        Thread {
            try {
                val pts = parse(api.getReport(endpointId, start))
                // Gün penceresi
                val from: Long; val to: Long
                if (dayOffset == 0) { to = System.currentTimeMillis(); from = to - 24 * 3600_000L }
                else {
                    val c = cal.clone() as Calendar
                    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
                    from = c.timeInMillis; to = from + 24 * 3600_000L
                }
                ui.post {
                    chart.set(pts, from, to)
                    val on = chart.onMillis
                    val h = on / 3600_000; val m = (on / 60_000) % 60
                    val pct = if (to > from) (on * 100 / (to - from)) else 0
                    tvSum.text = if (pts.isEmpty()) "Bu gün için veri yok"
                                 else "Kombi toplam ${h} sa ${m} dk çalıştı (%$pct)"
                }
            } catch (e: Exception) {
                ui.post { tvSum.text = "Hata: ${e.message}" }
            }
        }.start()
    }
}

class ChartView(ctx: Context) : View(ctx) {
    var compact = false
    data class P(val t: Long, val temp: Double?, val out: Double?, val target: Double?, val combi: Boolean?, val offline: Boolean)

    private var pts = listOf<P>()
    private var from = 0L
    private var to = 1L
    var onMillis = 0L; private set
    private val spans = mutableListOf<Pair<Long, Long>>()

    private val d = resources.displayMetrics.density
    private val pSpan = Paint().apply { color = Color.parseColor("#590A84FF") }
    private val pIn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF9F0A"); strokeWidth = 2.5f * d; style = Paint.Style.STROKE }
    private val pOut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8E8E93"); strokeWidth = 2f * d; style = Paint.Style.STROKE }
    private val pTgt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.FG; strokeWidth = 1.5f * d; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f)
    }
    private val pGrid = Paint().apply { color = Ui.CARD2; strokeWidth = 1f * d }
    private val pTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8E8E93"); textSize = 11f * d }

    fun set(p: List<P>, f: Long, t: Long) {
        pts = p; from = f; to = t
        // Kombi çalışma aralıkları: durum bir sonraki değişikliğe kadar geçerli
        spans.clear(); onMillis = 0
        var state: Boolean? = null; var since = f
        val before = p.lastOrNull { it.t <= f && it.combi != null }
        state = before?.combi
        for (x in p) {
            if (x.combi == null || x.t < f) continue
            if (x.t > t) break
            if (x.combi != state) {
                if (state == true) spans += since to x.t
                state = x.combi; since = x.t
            }
        }
        if (state == true) spans += since to minOf(t, System.currentTimeMillis())
        onMillis = spans.sumOf { (a, b) -> maxOf(0L, b - maxOf(a, f)) }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val L = if (compact) 0f else 34 * d; val R = width - (if (compact) 0f else 8 * d)
        val T = if (compact) 2 * d else 8 * d; val B = height - (if (compact) 2 * d else 22 * d)
        val vals = pts.filter { it.t in from..to }.flatMap { listOfNotNull(it.temp, it.out, it.target) }
        var lo = (vals.minOrNull() ?: 15.0).let { Math.floor(it) - 1 }
        var hi = (vals.maxOrNull() ?: 25.0).let { Math.ceil(it) + 1 }
        if (hi - lo < 4) { val m = (hi + lo) / 2; lo = m - 2; hi = m + 2 }
        fun x(t: Long) = L + (R - L) * ((t - from).toFloat() / (to - from))
        fun y(v: Double) = (B - (B - T) * ((v - lo) / (hi - lo))).toFloat()

        // Izgara ve etiketler
        val stepY = if (hi - lo > 12) 5 else if (hi - lo > 6) 2 else 1
        var v = Math.ceil(lo / stepY) * stepY
        while (!compact && v <= hi) { c.drawLine(L, y(v), R, y(v), pGrid); c.drawText("${v.toInt()}°", 2 * d, y(v) + 4 * d, pTxt); v += stepY }
        val cal = Calendar.getInstance().apply { timeInMillis = from; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        while (cal.timeInMillis <= to) {
            val h = cal.get(Calendar.HOUR_OF_DAY)
            if (!compact && cal.timeInMillis >= from && h % 3 == 0) {
                val xx = x(cal.timeInMillis)
                c.drawLine(xx, T, xx, B, pGrid)
                c.drawText(String.format("%02d", h), xx - 6 * d, height - 6 * d, pTxt)
            }
            cal.add(Calendar.HOUR_OF_DAY, 1)
        }
        // Kombi çalıştı (mavi)
        for ((a, b) in spans) c.drawRect(x(maxOf(a, from)), T, x(minOf(b, to)), B, pSpan)

        fun line(sel: (P) -> Double?, p: Paint, step: Boolean) {
            val path = Path(); var started = false; var lastY = 0f
            val before = pts.lastOrNull { it.t < from && sel(it) != null }
            if (before != null) { lastY = y(sel(before)!!); path.moveTo(L, lastY); started = true }
            for (q in pts) {
                if (q.t < from || q.t > to) continue
                val vv = sel(q) ?: continue
                val xx = x(q.t); val yy = y(vv)
                if (!started) { path.moveTo(xx, yy); started = true }
                else { if (step) path.lineTo(xx, lastY); path.lineTo(xx, yy) }
                lastY = yy
            }
            if (started && step) path.lineTo(x(minOf(to, System.currentTimeMillis())), lastY)
            c.drawPath(path, p)
        }
        line({ it.target }, pTgt, true)
        line({ it.out }, pOut, false)
        line({ it.temp }, pIn, false)
    }
}
