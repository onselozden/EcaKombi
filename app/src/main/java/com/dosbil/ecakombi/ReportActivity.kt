package com.dosbil.ecakombi

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

/** Günlük rapor: özet kartları, oda sıcaklığı + hedef, kombi çalışma şeridi, dış sıcaklık. */
class ReportActivity : Activity() {
    private val api = CosaApi()
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var chart: DayChart
    private lateinit var tvDay: TextView
    private lateinit var tvRange: TextView
    private lateinit var tvRun: TextView
    private lateinit var tvRunSub: TextView
    private lateinit var tvAvg: TextView
    private lateinit var tvAvgSub: TextView
    private var dayOffset = 0          // 0 = son 24 saat, -1 = dün ...
    private var endpointId = ""

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun tv(s: String, size: Float, color: Int = Ui.FG, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun roundBtn(s: String, f: () -> Unit) = tv(s, 20f).apply {
        gravity = Gravity.CENTER; background = Ui.circle(Ui.CARD); setOnClickListener { f() }
    }
    private fun statCard(title: String, color: Int, out: (TextView, TextView) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = Ui.round(Ui.CARD, dp(14).toFloat()); setPadding(dp(12), dp(10), dp(12), dp(10))
        addView(tv(title, 12f, Ui.GRAY))
        val v = tv("–", 20f, color, true); addView(v)
        val sub = tv("", 11f, Ui.GRAY); addView(sub)
        out(v, sub)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.load(this)
        window.navigationBarColor = Ui.BG
        window.statusBarColor = Ui.BG
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (Ui.light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0
        api.token = intent.getStringExtra("token")
        endpointId = intent.getStringExtra("endpoint") ?: ""

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG); setPadding(dp(16), dp(20), dp(16), dp(14))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(roundBtn("‹") { dayOffset--; load() }, LinearLayout.LayoutParams(dp(40), dp(40)))
        val tcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        tvDay = tv("", 17f, bold = true).apply { gravity = Gravity.CENTER }
        tvRange = tv("", 12f, Ui.GRAY).apply { gravity = Gravity.CENTER }
        tcol.addView(tvDay); tcol.addView(tvRange)
        top.addView(tcol, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(roundBtn("›") { if (dayOffset < 0) { dayOffset++; load() } }, LinearLayout.LayoutParams(dp(40), dp(40)))
        root.addView(top)

        val cards = LinearLayout(this)
        cards.addView(statCard("Kombi çalıştı", Ui.BLUE) { a, b -> tvRun = a; tvRunSub = b }, LinearLayout.LayoutParams(0, -2, 1f))
        cards.addView(statCard("Oda ortalama", Ui.ORANGE) { a, b -> tvAvg = a; tvAvgSub = b }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        root.addView(cards, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        chart = DayChart(this).apply { background = Ui.round(Ui.CARD, dp(18).toFloat()) }
        val gd = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean { chart.tapAt(e.x, e.y); return true }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1?.x ?: e2.x)
                if (Math.abs(dx) < dp(60) || Math.abs(vx) < Math.abs(vy)) return false
                if (dx > 0) { dayOffset--; load() } else if (dayOffset < 0) { dayOffset++; load() }
                return true
            }
        })
        chart.setOnTouchListener { _, ev -> gd.onTouchEvent(ev) }
        root.addView(chart, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })

        val legend = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
        fun chip(c: Int, s: String, dashed: Boolean = false) {
            legend.addView(tv(if (dashed) "┄" else "■", 13f, c).apply { setPadding(dp(8), 0, dp(3), 0) })
            legend.addView(tv(s, 12f, Ui.GRAY))
        }
        chip(Ui.ORANGE, "Oda"); chip(Ui.FG, "Hedef", true); chip(Ui.BLUE, "Kombi"); chip(DayChart.OUT, "Dış")
        root.addView(legend)
        root.addView(tv("Mavi bloklara dokun: başlangıç–bitiş saati", 11f, Ui.GRAY).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })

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

        /** Kombinin yandığı aralıklar (başlangıç, bitiş). */
        fun spans(p: List<ChartView.P>, f: Long, t: Long): List<Pair<Long, Long>> {
            val out = mutableListOf<Pair<Long, Long>>()
            var state = p.lastOrNull { it.t <= f && it.combi != null }?.combi
            var since = f
            for (x in p) {
                if (x.combi == null || x.t < f) continue
                if (x.t > t) break
                if (x.combi != state) {
                    if (state == true) out += since to x.t
                    state = x.combi; since = x.t
                }
            }
            if (state == true) out += since to minOf(t, System.currentTimeMillis())
            return out.filter { it.second > it.first }
        }

        fun dur(ms: Long): String {
            val h = ms / 3600_000; val m = (ms / 60_000) % 60
            return if (h > 0) "$h sa $m dk" else "$m dk"
        }
    }

    private fun load() {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, dayOffset) }
        val start = if (dayOffset == 0) null else SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        val from: Long; val to: Long
        if (dayOffset == 0) { to = System.currentTimeMillis(); from = to - 24 * 3600_000L }
        else {
            val c = cal.clone() as Calendar
            c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
            from = c.timeInMillis; to = from + 24 * 3600_000L
        }
        val f = SimpleDateFormat("d MMM HH:mm", Locale("tr"))
        tvDay.text = if (dayOffset == 0) "Son 24 saat" else SimpleDateFormat("d MMMM, EEEE", Locale("tr")).format(cal.time)
        tvRange.text = f.format(Date(from)) + " – " + f.format(Date(to))
        tvRun.text = "…"; tvAvg.text = "…"; tvRunSub.text = ""; tvAvgSub.text = ""
        Thread {
            try {
                val pts = parse(api.getReport(endpointId, start))
                ui.post {
                    chart.set(pts, from, to)
                    val sp = chart.spans
                    val on = sp.sumOf { it.second - maxOf(it.first, from) }
                    tvRun.text = dur(on)
                    tvRunSub.text = "%${if (to > from) on * 100 / (to - from) else 0} · ${sp.size} kez yandı"
                    val temps = pts.filter { it.t in from..to }.mapNotNull { it.temp }
                    if (temps.isEmpty()) { tvAvg.text = "–"; tvAvgSub.text = "veri yok" }
                    else {
                        tvAvg.text = String.format(Locale("tr"), "%.1f°", temps.average())
                        tvAvgSub.text = String.format(Locale("tr"), "en düşük %.1f° · en yüksek %.1f°", temps.minOrNull(), temps.maxOrNull())
                    }
                }
            } catch (e: Exception) {
                ui.post { tvRun.text = "Hata"; tvRunSub.text = e.message ?: "" }
            }
        }.start()
    }
}

/** Üç bölümlü günlük grafik: oda (+hedef, mavi gölge), kombi şeridi, dış sıcaklık. */
class DayChart(ctx: Context) : View(ctx) {
    companion object { val OUT = Color.parseColor("#64D2FF") }

    private var pts = listOf<ChartView.P>()
    private var from = 0L
    private var to = 1L
    var spans = listOf<Pair<Long, Long>>(); private set
    private var sel = -1

    private val d = resources.displayMetrics.density
    private val pShade = Paint().apply { color = Ui.BLUE; alpha = 46 }
    private val pBar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.BLUE }
    private val pTrack = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.CARD2 }
    private val pIn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ORANGE; strokeWidth = 2.5f * d; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val pFillIn = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pOut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = OUT; strokeWidth = 2f * d; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val pTgt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.FG; alpha = 180; strokeWidth = 1.5f * d; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f)
    }
    private val pGrid = Paint().apply { color = Ui.CARD2; strokeWidth = 1f * d }
    private val pTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.GRAY; textSize = 10f * d }
    private val pLbl = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.GRAY; textSize = 12f * d }
    private val pTipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.FG }
    private val pTip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.BG; textSize = 13f * d; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val pSelLine = Paint().apply { color = Ui.FG; strokeWidth = 1.5f * d }
    private val hm = SimpleDateFormat("HH:mm", Locale("tr"))

    fun set(p: List<ChartView.P>, f: Long, t: Long) {
        pts = p; from = f; to = t; sel = -1
        spans = ReportActivity.spans(p, f, t)
        invalidate()
    }

    // Bölgeler
    private val L get() = 30 * d
    private val R get() = width - 12 * d
    private val inTop get() = 30 * d
    private val inBot get() = height * 0.56f
    private val barTop get() = inBot + 26 * d
    private val barBot get() = barTop + 16 * d
    private val outTop get() = barBot + 30 * d
    private val outBot get() = height - 26 * d
    private fun x(t: Long) = L + (R - L) * ((t - from).toFloat() / (to - from))

    fun tapAt(px: Float, py: Float) {
        if (spans.isEmpty()) return
        // En yakın çalışma aralığı (dar bloklar için ±10 dp tolerans)
        var best = -1; var bd = 12 * d
        spans.forEachIndexed { i, (a, b) ->
            val xa = x(maxOf(a, from)); val xb = x(minOf(b, to))
            val dist = if (px in xa..xb) 0f else minOf(Math.abs(px - xa), Math.abs(px - xb))
            if (dist < bd) { bd = dist; best = i }
        }
        sel = if (best == sel) -1 else best
        if (sel >= 0) runCatching {
            (context.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator)
                ?.vibrate(android.os.VibrationEffect.createOneShot(10, 60))
        }
        invalidate()
    }

    private fun linePath(sel: (ChartView.P) -> Double?, y: (Double) -> Float, step: Boolean): Path? {
        val path = Path(); var started = false; var lastY = 0f
        val before = pts.lastOrNull { it.t < from && sel(it) != null }
        if (before != null) { lastY = y(sel(before)!!); path.moveTo(L, lastY); started = true }
        for (q in pts) {
            if (q.t < from || q.t > to) continue
            val v = sel(q)
            if (v == null) { if (step && q.target != null && q.target < 10) started = false; continue }
            val xx = x(q.t); val yy = y(v)
            if (!started) { path.moveTo(xx, yy); started = true }
            else { if (step) path.lineTo(xx, lastY); path.lineTo(xx, yy) }
            lastY = yy
        }
        if (!started) return null
        if (step) path.lineTo(x(minOf(to, System.currentTimeMillis())), lastY)
        return path
    }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        val win = pts.filter { it.t in from..to }

        // ---- Oda sıcaklığı ----
        c.drawText("Oda sıcaklığı", L, 18 * d, pLbl)
        val inVals = win.flatMap { listOfNotNull(it.temp, it.target?.takeIf { t -> t >= 10 }) }
        var lo = Math.floor(((inVals.minOrNull() ?: 21.0) - 0.3) * 2) / 2
        var hi = Math.ceil(((inVals.maxOrNull() ?: 24.0) + 0.3) * 2) / 2
        if (hi - lo < 1.5) { val m = (hi + lo) / 2; lo = m - 0.75; hi = m + 0.75 }
        fun yi(v: Double) = (inBot - (inBot - inTop) * ((v - lo) / (hi - lo))).toFloat()
        val stepI = if (hi - lo > 6) 2.0 else if (hi - lo > 3) 1.0 else 0.5
        var v = Math.ceil(lo / stepI) * stepI
        while (v <= hi) {
            c.drawLine(L, yi(v), R, yi(v), pGrid)
            c.drawText(if (stepI < 1) String.format(Locale("tr"), "%.1f", v) else "${v.toInt()}°", 2 * d, yi(v) + 4 * d, pTxt)
            v += stepI
        }
        for ((a, b) in spans) c.drawRect(x(maxOf(a, from)), inTop, x(minOf(b, to)), inBot, pShade)
        linePath({ it.temp }, ::yi, false)?.let { p ->
            val fill = Path(p); fill.lineTo(x(win.lastOrNull { it.temp != null }?.t ?: to), inBot)
            fill.lineTo(x(win.firstOrNull { it.temp != null }?.t ?: from), inBot); fill.close()
            pFillIn.shader = LinearGradient(0f, inTop, 0f, inBot,
                Color.argb(90, Color.red(Ui.ORANGE), Color.green(Ui.ORANGE), Color.blue(Ui.ORANGE)), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawPath(fill, pFillIn)
            linePath({ it.target?.takeIf { t -> t >= 10 } }, ::yi, true)?.let { c.drawPath(it, pTgt) }
            c.drawPath(p, pIn)
        }

        // ---- Kombi şeridi ----
        c.drawText("Kombi", L, barTop - 8 * d, pLbl)
        val r = 8 * d
        c.drawRoundRect(RectF(L, barTop, R, barBot), r, r, pTrack)
        spans.forEachIndexed { i, (a, b) ->
            val xa = x(maxOf(a, from)); val xb = maxOf(x(minOf(b, to)), xa + 3 * d)
            pBar.alpha = if (sel == -1 || sel == i) 255 else 110
            c.drawRoundRect(RectF(xa, barTop, xb, barBot), 3 * d, 3 * d, pBar)
        }

        // ---- Dış sıcaklık ----
        c.drawText("Dış sıcaklık", L, outTop - 10 * d, pLbl)
        val outVals = win.mapNotNull { it.out }
        if (outVals.isNotEmpty()) {
            var olo = Math.floor(outVals.minOrNull()!! - 0.5); var ohi = Math.ceil(outVals.maxOrNull()!! + 0.5)
            if (ohi - olo < 3) { val m = (ohi + olo) / 2; olo = m - 1.5; ohi = m + 1.5 }
            fun yo(v: Double) = (outBot - (outBot - outTop) * ((v - olo) / (ohi - olo))).toFloat()
            c.drawText("${ohi.toInt()}°", 2 * d, yo(ohi) + 4 * d, pTxt)
            c.drawText("${olo.toInt()}°", 2 * d, yo(olo) + 4 * d, pTxt)
            c.drawLine(L, yo(ohi), R, yo(ohi), pGrid); c.drawLine(L, yo(olo), R, yo(olo), pGrid)
            linePath({ it.out }, ::yo, false)?.let { c.drawPath(it, pOut) }
        } else c.drawText("veri yok", L, outTop + 20 * d, pTxt)

        // ---- Saat etiketleri ----
        val cal = Calendar.getInstance().apply { timeInMillis = from; set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        pTxt.textAlign = Paint.Align.CENTER
        while (cal.timeInMillis <= to) {
            val h = cal.get(Calendar.HOUR_OF_DAY)
            if (cal.timeInMillis >= from && h % 3 == 0) {
                val xx = x(cal.timeInMillis)
                c.drawLine(xx, inTop, xx, inBot, pGrid)
                c.drawText(String.format("%02d", h), xx, height - 8 * d, pTxt)
            }
            cal.add(Calendar.HOUR_OF_DAY, 1)
        }
        pTxt.textAlign = Paint.Align.LEFT

        // ---- Seçili çalışma: baloncuk ----
        if (sel in spans.indices) {
            val (a, b) = spans[sel]
            val xa = x(maxOf(a, from)); val xb = x(minOf(b, to)); val xm = (xa + xb) / 2
            c.drawLine(xm, inTop, xm, barBot, pSelLine)
            val txt = hm.format(Date(a)) + " – " + hm.format(Date(b)) + "  (" + ReportActivity.dur(b - a) + ")"
            val w = pTip.measureText(txt) + 24 * d
            val cx = xm.coerceIn(w / 2 + 4 * d, width - w / 2 - 4 * d)
            val ty = barBot + 4 * d
            c.drawRoundRect(RectF(cx - w / 2, ty, cx + w / 2, ty + 26 * d), 13 * d, 13 * d, pTipBg)
            c.drawText(txt, cx, ty + 18 * d, pTip)
        }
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
        val vals = pts.filter { it.t in from..to }.flatMap { listOfNotNull(it.temp, it.target?.takeIf { t -> t >= 10 }, if (compact) null else it.out) }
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
        line({ it.target?.takeIf { t -> t >= 10 } }, pTgt, true)
        if (!compact) line({ it.out }, pOut, false)
        line({ it.temp }, pIn, false)
    }
}
