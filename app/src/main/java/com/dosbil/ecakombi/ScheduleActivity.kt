package com.dosbil.ecakombi

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/** Haftalık program: gün seç, şeritte sınırları kaydır, saat ekle/düzenle/sil, günlere kopyala. */
class ScheduleActivity : Activity() {
    private val api = CosaApi()
    private val ui = Handler(Looper.getMainLooper())
    private val days = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    private val dayShort = listOf("Pt", "Sa", "Ça", "Pe", "Cu", "Ct", "Pz")
    private val dayLong = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")

    private val sched = mutableMapOf<String, MutableList<Pair<Int, String>>>()
    private var temps = JSONObject()
    private var endpointId = ""
    private var day = 0
    private var dirty = false

    private lateinit var dayRow: LinearLayout
    private lateinit var timeline: TimelineView
    private lateinit var list: LinearLayout
    private lateinit var btnSave: TextView
    private lateinit var tvInfo: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun tv(s: String, size: Float, color: Int = Ui.FG, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.load(this)
        window.navigationBarColor = Ui.BG
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (Ui.light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0
        window.statusBarColor = Ui.BG
        api.token = intent.getStringExtra("token")
        endpointId = intent.getStringExtra("endpoint") ?: ""
        temps = runCatching { JSONObject(intent.getStringExtra("temps") ?: "{}") }.getOrDefault(JSONObject())
        val js = runCatching { JSONObject(intent.getStringExtra("schedule") ?: "{}") }.getOrDefault(JSONObject())
        for (d in days) {
            val o = js.optJSONObject(d)
            val l = mutableListOf<Pair<Int, String>>()
            o?.keys()?.forEach { k -> k.toIntOrNull()?.let { l += it to o.optString(k) } }
            l.sortBy { it.first }
            if (l.isEmpty() || l[0].first != 0) l.add(0, 0 to (l.lastOrNull()?.second ?: "home"))
            sched[d] = l
        }
        day = (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) + 5) % 7   // Pazartesi = 0

        val scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(20), dp(18), dp(24)) }
        scroll.addView(root)

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(tv("‹ Kombi", 16f, Ui.BLUE).apply { setOnClickListener { onBackPressed() } }, LinearLayout.LayoutParams(0, -2, 1f))
        btnSave = tv("Kaydet", 16f, Ui.GRAY, true).apply { setOnClickListener { save() } }
        top.addView(btnSave)
        root.addView(top)
        root.addView(tv("Haftalık program", 28f, bold = true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        dayRow = LinearLayout(this)
        root.addView(dayRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        val tlCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Ui.round(Ui.CARD, dp(18).toFloat()); setPadding(dp(4), dp(6), dp(4), dp(4))
        }
        timeline = TimelineView(this).apply { onChanged = { dirty = true; refreshList(); updateSave() } }
        tlCard.addView(timeline)
        root.addView(tlCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        tvInfo = tv("Beyaz çizgileri tutup kaydırarak saatleri değiştir", 12f, Ui.GRAY).apply { gravity = Gravity.CENTER }
        root.addView(tvInfo, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.round(Ui.CARD, dp(18).toFloat()) }
        root.addView(list, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        val btns = LinearLayout(this)
        fun pill(s: String, f: () -> Unit) = tv(s, 15f, Ui.BLUE).apply {
            gravity = Gravity.CENTER; background = Ui.round(Ui.CARD, dp(14).toFloat()); setPadding(0, dp(13), 0, dp(13)); setOnClickListener { f() }
        }
        btns.addView(pill("＋ Saat ekle") { editEntry(-1) }, LinearLayout.LayoutParams(0, -2, 1f))
        btns.addView(pill("⧉ Günlere kopyala") { copyDays() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        root.addView(btns, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        setContentView(scroll)
        selectDay(day)
    }

    private fun updateSave() { btnSave.setTextColor(if (dirty) Ui.BLUE else Ui.GRAY) }

    private fun selectDay(i: Int) {
        day = i
        dayRow.removeAllViews()
        for (k in 0..6) {
            val sel = k == day
            val c = tv(dayShort[k], 13f, if (sel) Color.BLACK else Ui.FG, sel).apply {
                gravity = Gravity.CENTER; background = Ui.circle(if (sel) Ui.ORANGE else Ui.CARD)
                setOnClickListener { selectDay(k) }
            }
            dayRow.addView(c, LinearLayout.LayoutParams(0, dp(40), 1f).apply { if (k > 0) leftMargin = dp(6) })
        }
        timeline.items = sched[days[day]]!!
        refreshList()
    }

    private fun refreshList() {
        list.removeAllViews()
        val l = sched[days[day]]!!
        l.forEachIndexed { idx, (m, o) ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(13), dp(14), dp(13))
                setOnClickListener { editEntry(idx) }
            }
            row.addView(tv(TimelineView.hhmm(m), 17f), LinearLayout.LayoutParams(dp(64), -2))
            row.addView(tv(Ui.OPTION_ICONS[o] ?: "•", 16f).apply {
                gravity = Gravity.CENTER; background = Ui.circle(Ui.tint(Ui.optionColor(o)))
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
            row.addView(tv(Ui.OPTION_NAMES[o] ?: o, 16f).apply { setPadding(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            val t = temps.optDouble(o)
            row.addView(tv(if (t.isNaN()) "" else String.format(Locale("tr"), "%.1f°", t), 15f, Ui.GRAY))
            list.addView(row)
            if (idx < l.size - 1) list.addView(View(this).apply { setBackgroundColor(Ui.SEP) }, LinearLayout.LayoutParams(-1, 1).apply { leftMargin = dp(14) })
        }
        timeline.invalidate()
    }

    /** idx = -1: yeni ekle. */
    private fun editEntry(idx: Int) {
        val l = sched[days[day]]!!
        val cur = if (idx >= 0) l[idx] else ((l.last().first + 60).coerceAtMost(1425) to "home")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        val tp = TimePicker(this).apply {
            setIs24HourView(true); hour = cur.first / 60; minute = cur.first % 60
            isEnabled = idx != 0
        }
        if (idx != 0) box.addView(tp) else box.addView(tv("Gün 00:00'da bu durumla başlar", 14f, Ui.GRAY).apply { setPadding(0, dp(8), 0, dp(8)) })
        val keys = Ui.OPTION_NAMES.keys.filter { it != "frozen" }
        val rg = RadioGroup(this)
        keys.forEachIndexed { i, k ->
            rg.addView(RadioButton(this).apply { id = i + 1; text = "${Ui.OPTION_ICONS[k]}  ${Ui.OPTION_NAMES[k]}"; isChecked = k == cur.second })
        }
        box.addView(rg)
        val b = AlertDialog.Builder(this)
            .setTitle(if (idx >= 0) "Saati düzenle" else "Saat ekle")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Tamam") { _, _ ->
                val o = keys.getOrNull(rg.checkedRadioButtonId - 1) ?: cur.second
                val m = if (idx == 0) 0 else ((tp.hour * 60 + tp.minute) / 5) * 5
                if (idx > 0) l.removeAt(idx)
                if (idx == 0) l[0] = 0 to o
                else {
                    l.removeAll { it.first == m && m != 0 }
                    if (m == 0) l[0] = 0 to o else l += m to o
                }
                l.sortBy { it.first }
                dirty = true; updateSave(); refreshList()
            }
            .setNegativeButton("Vazgeç", null)
        if (idx > 0) b.setNeutralButton("Sil") { _, _ -> l.removeAt(idx); dirty = true; updateSave(); refreshList() }
        b.show()
    }

    private fun copyDays() {
        val checked = BooleanArray(7) { false }
        val names = dayLong.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("${dayLong[day]} programını kopyala")
            .setMultiChoiceItems(names, checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Kopyala") { _, _ ->
                val src = sched[days[day]]!!
                var n = 0
                for (i in 0..6) if (checked[i] && i != day) { sched[days[i]] = src.toMutableList(); n++ }
                if (n > 0) { dirty = true; updateSave(); Toast.makeText(this, "$n güne kopyalandı", Toast.LENGTH_SHORT).show() }
            }
            .setNeutralButton("Hepsi") { _, _ ->
                val src = sched[days[day]]!!
                for (i in 0..6) if (i != day) sched[days[i]] = src.toMutableList()
                dirty = true; updateSave(); Toast.makeText(this, "Tüm günlere kopyalandı", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun save() {
        if (!dirty) return
        val js = JSONObject()
        for (d in days) {
            val o = JSONObject()
            sched[d]!!.forEach { (m, opt) -> o.put(m.toString(), opt) }
            js.put(d, o)
        }
        btnSave.text = "Kaydediliyor…"
        Thread {
            try {
                api.setSchedule(endpointId, js)
                ui.post { dirty = false; btnSave.text = "Kaydet"; updateSave(); Toast.makeText(this, "Program kaydedildi", Toast.LENGTH_SHORT).show() }
            } catch (e: Exception) {
                ui.post { btnSave.text = "Kaydet"; AlertDialog.Builder(this).setMessage("Kaydedilemedi: ${e.message}").setPositiveButton("Tamam", null).show() }
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!dirty) { super.onBackPressed(); return }
        AlertDialog.Builder(this).setMessage("Değişiklikler kaydedilsin mi?")
            .setPositiveButton("Kaydet") { _, _ -> save() }
            .setNegativeButton("Kaydetme") { _, _ -> dirty = false; finish() }
            .setNeutralButton("Vazgeç", null).show()
    }
}
