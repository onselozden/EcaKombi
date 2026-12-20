package com.dosbil.ecakombi

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.util.Locale

class MainActivity : Activity() {

    private val api = CosaApi()
    private val ui = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("kombi", Context.MODE_PRIVATE) }

    private var endpoints = listOf<CosaApi.Endpoint>()
    private var current: CosaApi.Endpoint? = null
    private var status: CosaApi.Status? = null
    private var pendingTarget: Double? = null

    // Socket'ten gelen canlı veri (sıcaklık, nem, kombi durumu)
    private var socket: CosaSocket? = null
    private val live = JSONObject()
    private val sockLog = ArrayDeque<String>()
    private var userInfo: JSONObject? = null
    private var tvUser: TextView? = null

    // Renkler
    private val bg get() = Ui.BG
    private val card get() = Ui.CARD
    private val accent = Color.parseColor("#FF9F0A")
    private val txt get() = Ui.FG
    private val dim get() = Ui.GRAY

    // Ana ekran görünümleri
    private lateinit var tvName: TextView
    private lateinit var tvTemp: TextView
    private lateinit var tvTarget: TextView
    private lateinit var tvMsg: TextView
    private val optionButtons = mutableMapOf<String, Button>()
    private val modeButtons = mutableMapOf<String, Button>()
    private var tvMode: TextView? = null
    private var btnOption: Button? = null
    private var btnMode: Button? = null
    private val optionNames = linkedMapOf("home" to "Evde", "away" to "Dışarıda", "sleep" to "Uyku", "custom" to "Özel", "frozen" to "Kapalı")
    private val modeNames = linkedMapOf("manual" to "Manuel", "schedule" to "Haftalık Program", "auto" to "Otomatik")

    private val refreshLoop = object : Runnable {
        override fun run() { refresh(); ui.postDelayed(this, 30_000) }
    }
    private val sendTarget = Runnable { applyTarget() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.load(this)
        applyBars()
        window.statusBarColor = Ui.BG
        api.token = prefs.getString("token", null)
        api.logger = { m -> log("istek: $m") }
        if (api.token == null) showLogin() else loadEndpoints()
    }

    override fun onResume() { super.onResume(); if (current != null) ui.post(refreshLoop) }
    override fun onPause() { super.onPause(); ui.removeCallbacks(refreshLoop) }
    override fun onDestroy() { super.onDestroy(); socket?.disconnect() }

    // ---------- socket ----------
    private fun log(m: String) {
        val t = java.text.SimpleDateFormat("HH:mm:ss", Locale("tr")).format(java.util.Date())
        synchronized(sockLog) { sockLog.addLast("$t $m"); while (sockLog.size > 40) sockLog.removeFirst() }
    }

    private fun startSocket() {
        val t = api.token ?: return
        if (socket == null) {
            prefs.getString("live_" + current?.id, null)?.let { runCatching { merge(JSONObject(it)) } }
            socket = CosaSocket(t, { id, data ->
                if (id == current?.id) ui.post {
                    merge(data)
                    prefs.edit().putString("live_$id", live.toString()).apply()
                    status?.let { render(it) }
                }
            }, { m -> log(m) })
        }
        socket!!.endpointId = current?.id
        try { socket!!.connect() } catch (e: Exception) { log("socket açılamadı: $e") }
    }

    private fun merge(d: JSONObject) {
        d.keys().forEach { k ->
            val v = d.get(k)
            val old = live.optJSONObject(k)
            if (v is JSONObject && old != null) v.keys().forEach { kk -> old.put(kk, v.get(kk)) }
            else live.put(k, v)
        }
    }

    private fun liveNum(k: String): Double? =
        live.opt(k)?.let { (it as? Number)?.toDouble() ?: it.toString().toDoubleOrNull() }

    // ---------- yardımcılar ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun bgShape(color: Int, radius: Int = 16) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    private fun text(s: String, size: Float, color: Int = txt, bold: Boolean = false) =
        TextView(this).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun button(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 15f; setTextColor(txt)
        background = bgShape(card, 12)
        setOnClickListener { onClick() }
    }

    private fun lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT,
                   h: Int = LinearLayout.LayoutParams.WRAP_CONTENT,
                   weight: Float = 0f, top: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { topMargin = dp(top) }

    private fun bgTask(work: () -> Unit, onError: (String) -> Unit = { showMsg(it) }) {
        Thread {
            try { work() } catch (e: CosaApi.ApiException) {
                if (e.message?.contains("Oturum") == true) {
                    // Oturum düşerse kayıtlı bilgilerle sessizce yeniden gir, tekrar dene
                    val ok = relogin() && runCatching { work() }.isSuccess
                    if (!ok) ui.post { logout() }
                } else ui.post { onError(e.message ?: "Hata") }
            } catch (e: Exception) {
                ui.post { onError("Bağlantı hatası: ${e.javaClass.simpleName} ${e.message ?: ""}") }
            }
        }.start()
    }

    /** Hata kaybolmasın: pencere olarak göster, ham veriye de yaz. */
    private fun showError(title: String, m: String) {
        log("HATA $title: $m")
        if (isFinishing) return
        AlertDialog.Builder(this).setTitle(title).setMessage(m)
            .setPositiveButton("Tamam", null)
            .setNeutralButton("Ham veri") { _, _ -> showRaw() }.show()
        refresh()
    }

    private fun showMsg(m: String) {
        if (::tvMsg.isInitialized) tvMsg.text = m
        else Toast.makeText(this, m, Toast.LENGTH_LONG).show()
    }

    private fun fmt(d: Double?) = d?.let { String.format(Locale("tr"), "%.1f°", it) } ?: "--"

    // ---------- giriş ----------
    private fun showLogin() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg); setPadding(dp(28), dp(80), dp(28), dp(28))
        }
        root.addView(text("Kombi", 34f, bold = true))
        root.addView(text("E.C.A. Smart hesabınla giriş yap", 15f, dim), lp(top = 6))

        fun field(hint: String, pass: Boolean) = EditText(this).apply {
            this.hint = hint; setHintTextColor(dim); setTextColor(txt)
            background = bgShape(card, 12); setPadding(dp(16), dp(14), dp(16), dp(14))
            inputType = if (pass) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val email = field("E-posta", false).apply { setText(prefs.getString("email", "")) }
        val pass = field("Şifre", true)
        root.addView(email, lp(top = 32))
        root.addView(pass, lp(top = 12))

        val err = text("", 14f, Color.parseColor("#FF5C5C"))
        val btn = button("Giriş") {}.apply { background = bgShape(accent, 12) }
        btn.setOnClickListener {
            btn.isEnabled = false; err.text = "Giriş yapılıyor…"
            val e = email.text.toString().trim().lowercase(Locale.ROOT); val p = pass.text.toString()
            bgTask({
                val t = api.login(e, p)
                prefs.edit().putString("token", t).putString("email", e).putString("pw", p).apply()
                ui.post { loadEndpoints() }
            }, { m -> err.text = m; btn.isEnabled = true })
        }
        root.addView(btn, lp(h = dp(52), top = 24))
        root.addView(err, lp(top = 16))
        setContentView(root)
    }

    @Synchronized private fun relogin(): Boolean {
        val e = prefs.getString("email", null) ?: return false
        val p = prefs.getString("pw", null) ?: return false
        return runCatching {
            val t = api.login(e, p)
            prefs.edit().putString("token", t).apply()
            socket?.disconnect(); socket = null
            ui.post { startSocket() }
        }.isSuccess
    }

    private fun confirmLogout() {
        AlertDialog.Builder(this).setMessage("Hesaptan çıkılsın mı?")
            .setPositiveButton("Çıkış") { _, _ -> prefs.edit().remove("pw").apply(); logout() }
            .setNegativeButton("Vazgeç", null).show()
    }

    private fun logout() {
        prefs.edit().remove("token").apply()
        api.token = null; current = null
        ui.removeCallbacks(refreshLoop)
        showLogin()
    }

    // ---------- cihazlar ----------
    private fun loadEndpoints() {
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(bg)
            addView(ProgressBar(this@MainActivity),
                FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
        })
        bgTask({
            userInfo = runCatching { api.getInfo() }.getOrNull()
            runCatching { api.acceptInvitations() }
            val list = api.getEndpoints()
            ui.post {
                endpoints = list
                if (list.isEmpty()) { Toast.makeText(this, "Hesapta cihaz yok", Toast.LENGTH_LONG).show(); showLogin(); return@post }
                val saved = prefs.getString("endpoint", null)
                current = list.firstOrNull { it.id == saved && it.connected } ?: list.firstOrNull { it.connected } ?: list.firstOrNull { it.id == saved } ?: list[0]
                showMain()
                startSocket()
                ui.post(refreshLoop)
            }
        }, { m -> Toast.makeText(this, m, Toast.LENGTH_LONG).show(); showLogin() })
    }

    // ---------- ana ekran (iOS tarzı) ----------
    private lateinit var tvHeader: TextView
    private lateinit var tvHum: TextView
    private lateinit var tvPill: TextView
    private lateinit var slider: VSlider
    private lateinit var tvOptIcon: TextView
    private lateinit var tvOptVal: TextView
    private lateinit var tvModeIcon: TextView
    private lateinit var tvModeVal: TextView
    private lateinit var tvTodaySum: TextView
    private lateinit var miniChart: ChartView
    private var lastReportLoad = 0L

    private fun iosCard() = LinearLayout(this).apply { background = Ui.round(Ui.CARD, dp(20).toFloat()) }

    private fun tile(label: String, onClick: () -> Unit, iconOut: (TextView) -> Unit, valOut: (TextView) -> Unit) =
        iosCard().apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12))
            val ic = text("", 17f).apply { gravity = Gravity.CENTER }
            addView(ic, LinearLayout.LayoutParams(dp(36), dp(36)))
            val col = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
            col.addView(text(label, 12f, Ui.GRAY))
            val v = text("--", 15f, bold = true)
            col.addView(v)
            addView(col)
            iconOut(ic); valOut(v)
            setOnClickListener { onClick() }
        }

    private fun showMain() {
        applyBars()
        val scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(22), dp(18), dp(24))
        }
        scroll.addView(root)

        // Başlık
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val hcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tvHeader = text("Bağlanıyor…", 13f, Ui.GRAY)
        hcol.addView(tvHeader)
        tvName = text(current?.name ?: "Kombi", 28f, bold = true).apply {
            setOnLongClickListener { showRaw(); true }
        }
        hcol.addView(tvName)
        head.addView(hcol, lp(0, weight = 1f))
        val more = text("⋯", 22f, Ui.GRAY).apply {
            gravity = Gravity.CENTER; background = Ui.circle(Ui.CARD)
            setOnClickListener { showMenu() }
        }
        head.addView(more, LinearLayout.LayoutParams(dp(38), dp(38)))
        root.addView(head)

        // Sıcaklık kartı + dikey sürgü
        val row = LinearLayout(this)
        val left = iosCard().apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        left.addView(text("Oda", 13f, Ui.GRAY))
        tvTemp = text("--", 50f).apply { typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
        left.addView(tvTemp)
        tvHum = text("", 13f, Ui.GRAY)
        left.addView(tvHum)
        left.addView(View(this).apply { setBackgroundColor(Ui.SEP) }, lp(h = 1, top = 14))
        left.addView(text("Hedef", 13f, Ui.GRAY), lp(top = 12))
        tvTarget = text("--", 30f, Ui.ORANGE, true)
        left.addView(tvTarget)
        tvPill = text("", 12f, Ui.ORANGE).apply { setPadding(dp(10), dp(4), dp(10), dp(4)) }
        left.addView(tvPill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        row.addView(left, lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))

        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        fun stepBtn(s: String, d: Double) = text(s, 22f).apply {
            gravity = Gravity.CENTER; background = Ui.round(Ui.CARD, dp(12).toFloat())
            setOnClickListener { changeTarget(d) }
        }
        right.addView(stepBtn("+", +0.1), LinearLayout.LayoutParams(dp(56), dp(40)))
        slider = VSlider(this).apply {
            onChange = { v -> if (canAdjust()) { pendingTarget = v; tvTarget.text = fmt(v); ui.removeCallbacks(sendTarget) } }
            onRelease = { if (canAdjust()) ui.postDelayed(sendTarget, 600) else showMsg("Önce Evde / Dışarıda / Uyku / Özel seç") }
        }
        right.addView(slider, LinearLayout.LayoutParams(dp(92), dp(210)).apply { topMargin = dp(8); bottomMargin = dp(8) })
        right.addView(stepBtn("−", -0.1), LinearLayout.LayoutParams(dp(56), dp(40)))
        row.addView(right, LinearLayout.LayoutParams(dp(92), LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(12) })
        root.addView(row, lp(top = 14))

        // Durum / Mod kartları
        val tiles = LinearLayout(this)
        tiles.addView(tile("Durum", { pickOption() }, { tvOptIcon = it }, { tvOptVal = it }), lp(0, weight = 1f))
        tiles.addView(tile("Mod", { pickMode() }, { tvModeIcon = it }, { tvModeVal = it }), lp(0, weight = 1f).apply { leftMargin = dp(10) })
        root.addView(tiles, lp(top = 12))

        // Bugün kartı (mini grafik)
        val today = iosCard().apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnClickListener { openReport() }
        }
        val trow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        trow.addView(text("Bugün", 15f, bold = true), lp(0, weight = 1f))
        tvTodaySum = text("›", 13f, Ui.GRAY)
        trow.addView(tvTodaySum)
        today.addView(trow)
        miniChart = ChartView(this).apply { compact = true; isClickable = false }
        today.addView(miniChart, lp(h = dp(70), top = 8))
        root.addView(today, lp(top = 10))

        tvMsg = text("", 12f, Ui.GRAY).apply { gravity = Gravity.CENTER }
        root.addView(tvMsg, lp(top = 14))

        setContentView(scroll)
        status?.let { render(it) }
        loadToday(force = true)
    }

    private fun canAdjust() = status?.let { curOpt(it) in listOf("home", "away", "sleep", "custom") } ?: false

    private fun loadToday(force: Boolean = false) {
        val ep = current ?: return
        if (!::miniChart.isInitialized) return
        if (!force && System.currentTimeMillis() - lastReportLoad < 5 * 60_000) return
        lastReportLoad = System.currentTimeMillis()
        Thread {
            runCatching {
                val pts = ReportActivity.parse(api.getReport(ep.id, null))
                val to = System.currentTimeMillis(); val from = to - 24 * 3600_000L
                ui.post {
                    miniChart.set(pts, from, to)
                    val on = miniChart.onMillis
                    tvTodaySum.text = "${on / 3600_000} sa ${(on / 60_000) % 60} dk çalıştı  ›"
                }
            }
        }.start()
    }

    private fun applyBars() {
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        val flags = if (Ui.light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or (if (android.os.Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0) else 0
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = flags
    }

    private fun pickTheme() {
        val names = arrayOf("Siyah", "Beyaz")
        AlertDialog.Builder(this).setTitle("Tema")
            .setSingleChoiceItems(names, if (Ui.light) 1 else 0) { d, i ->
                d.dismiss()
                prefs.edit().putString("tema", if (i == 1) "beyaz" else "siyah").apply()
                Ui.apply(i == 1); applyBars(); showMain()
            }.show()
    }

    private fun showAbout() {
        val v = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: ""
        AlertDialog.Builder(this).setTitle("Hakkında")
            .setMessage("ECA Kombi $v\n\nE.C.A. kombi termostatı için kumanda uygulaması.\n\nHazırlayan: Önsel Özden")
            .setPositiveButton("Tamam", null).show()
    }

    private fun showMenu() {
        val items = mutableListOf("Yenile", "Tema: " + (if (Ui.light) "Beyaz" else "Siyah"), "Hakkında", "Ham veri")
        if (endpoints.size > 1) items.add(0, "Cihaz seç")
        items += "Çıkış"
        AlertDialog.Builder(this).setItems(items.toTypedArray()) { _, i ->
            when (items[i]) {
                "Cihaz seç" -> pickDevice()
                "Yenile" -> { refresh(); loadToday(force = true) }
                "Ham veri" -> showRaw()
                "Hakkında" -> showAbout()
                "Çıkış" -> confirmLogout()
                else -> if (items[i].startsWith("Tema")) pickTheme()
            }
        }.show()
    }

    private fun showRaw() {
        val logs = synchronized(sockLog) { sockLog.joinToString("\n") }
        val raw = "SOCKET (${if (socket?.connected == true) "bağlı" else "bağlı değil"})\n" + logs +
            "\n\nCANLI VERİ\n" + live.toString(2) +
            "\n\nKULLANICI\n" + (userInfo?.toString(2) ?: "-") +
            "\n\nREST\n" + (status?.raw?.toString(2) ?: "Veri yok")
        val tv = TextView(this).apply {
            text = raw; textSize = 11f; setTextIsSelectable(true)
            typeface = Typeface.MONOSPACE; setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        AlertDialog.Builder(this)
            .setTitle("Ham veri")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Kopyala") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("kombi", raw))
                Toast.makeText(this, "Kopyalandı", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun pickOption() {
        val keys = optionNames.keys.toList()
        val cur = live.optString("option", "").ifEmpty { status?.option ?: "" }
        AlertDialog.Builder(this)
            .setTitle("Durum seç")
            .setSingleChoiceItems(optionNames.values.toTypedArray(), keys.indexOf(cur)) { d, i ->
                d.dismiss()
                if (keys[i] != cur) setOption(keys[i])
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun openReport() {
        val ep = current ?: return
        startActivity(android.content.Intent(this, ReportActivity::class.java)
            .putExtra("token", api.token).putExtra("endpoint", ep.id))
    }

    private fun openSchedule() {
        val ep = current ?: return
        val e = status?.raw?.optJSONObject("endpoint")
        val sched = live.optJSONObject("schedule") ?: e?.optJSONObject("schedule") ?: JSONObject()
        val temps = JSONObject()
        listOf("home", "away", "sleep", "custom").forEach { k ->
            (liveNum(k + "Temperature") ?: e?.optDouble(k + "Temperature")?.takeIf { !it.isNaN() })?.let { temps.put(k, it) }
        }
        startActivity(android.content.Intent(this, ScheduleActivity::class.java)
            .putExtra("token", api.token).putExtra("endpoint", ep.id)
            .putExtra("schedule", sched.toString()).putExtra("temps", temps.toString()))
    }

    private fun pickMode() {
        val keys = modeNames.keys.toList()
        val cur = live.optString("mode", "").ifEmpty { status?.mode ?: "" }
        AlertDialog.Builder(this)
            .setTitle("Mod seç")
            .setSingleChoiceItems(modeNames.values.toTypedArray(), keys.indexOf(cur)) { d, i ->
                d.dismiss()
                if (keys[i] != cur) setMode(keys[i])
            }
            .setNeutralButton("Programı düzenle") { _, _ -> openSchedule() }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun pickDevice() {
        AlertDialog.Builder(this)
            .setTitle("Cihaz seç")
            .setItems(endpoints.map { it.name + (if (it.connected) "  (bağlı)" else "") }.toTypedArray()) { _, i ->
                current = endpoints[i]
                prefs.edit().putString("endpoint", current!!.id).apply()
                tvName.text = current!!.name
                status = null
                synchronized(live) { live.keys().asSequence().toList().forEach { live.remove(it) } }
                socket?.endpointId = current!!.id
                socket?.getEndpoint(current!!.id)
                refresh()
            }.show()
    }

    private fun refresh() {
        val ep = current ?: return
        if (pendingTarget != null) return
        socket?.let { if (it.connected) it.getEndpoint(ep.id) else try { it.connect() } catch (_: Exception) {} }
        bgTask({
            val s = api.getStatus(ep.id)
            ui.post { status = s; render(s) }
        })
    }

    private fun curOpt(s: CosaApi.Status) = live.optString("option", "").ifEmpty { s.option }

    private fun currentTargetOf(s: CosaApi.Status): Double? {
        val o = curOpt(s)
        liveNum(o + "Temperature")?.let { return it }
        return if (o in listOf("home", "away", "sleep", "custom") && s.targets.has(o))
            s.targets.optDouble(o) else (liveNum("targetTemperature") ?: s.targetTemperature)
    }

    private fun render(s: CosaApi.Status) {
        if (!::slider.isInitialized) return
        tvName.text = s.name
        val temp = liveNum("temperature") ?: s.temperature
        val hum = liveNum("humidity") ?: s.humidity
        val combi = live.optString("combiState", "").ifEmpty { s.raw.optJSONObject("endpoint")?.optString("combiState") ?: "" }
        val devConn = live.optJSONObject("device")?.opt("isConnected")?.toString()
            ?: s.raw.optJSONObject("endpoint")?.optJSONObject("device")?.opt("isConnected")?.toString()
        val connected = devConn == "true" || (temp != null && combi != "connectionLost")
        tvHeader.text = "Ev · " + when { combi == "connectionLost" -> "Bağlantı yok"; connected -> "Bağlı"; else -> "…" }
        tvTemp.text = fmt(temp)
        tvHum.text = hum?.let { "Nem %${String.format(Locale("tr"), "%.0f", it)}" } ?: ""
        val on = combi == "on"
        tvPill.text = if (on) "🔥 Yanıyor" else "Beklemede"
        tvPill.setTextColor(if (on) Ui.ORANGE else Ui.GRAY)
        tvPill.background = Ui.round(if (on) Ui.tint(Ui.ORANGE) else Ui.CARD2, dp(99).toFloat())

        val opt = curOpt(s)
        val mod = live.optString("mode", "").ifEmpty { s.mode }
        if (pendingTarget == null) {
            val t = currentTargetOf(s)
            tvTarget.text = if (opt == "frozen") "Kapalı" else fmt(t)
            t?.let { slider.value = it }
        }
        slider.enabledLook = opt in listOf("home", "away", "sleep", "custom")
        tvOptIcon.text = Ui.OPTION_ICONS[opt] ?: "•"
        tvOptIcon.background = Ui.circle(Ui.tint(Ui.optionColor(opt)))
        tvOptVal.text = Ui.OPTION_NAMES[opt] ?: opt
        tvModeIcon.text = Ui.MODE_ICONS[mod] ?: "•"
        tvModeIcon.background = Ui.circle(Ui.tint(Ui.BLUE))
        tvModeVal.text = Ui.MODE_NAMES[mod] ?: mod
        tvMsg.text = "Güncellendi " + java.text.SimpleDateFormat("HH:mm", Locale("tr")).format(java.util.Date())
        loadToday()
    }

    private fun changeTarget(delta: Double) {
        val s = status ?: return
        if (curOpt(s) !in listOf("home", "away", "sleep", "custom")) {
            showMsg("Önce Evde / Dışarıda / Uyku / Özel seç"); return
        }
        val base = pendingTarget ?: currentTargetOf(s) ?: 20.0
        val v = (Math.round((base + delta) * 10) / 10.0).coerceIn(5.0, 32.0)
        pendingTarget = v
        tvTarget.text = fmt(v)
        slider.value = v
        ui.removeCallbacks(sendTarget)
        ui.postDelayed(sendTarget, 1200)   // art arda basışları tek istekte gönder
    }

    private fun applyTarget() {
        val s = status ?: return; val ep = current ?: return
        val v = pendingTarget ?: return
        val targets = JSONObject()
        listOf("home", "away", "sleep", "custom").forEach { k ->
            targets.put(k, liveNum(k + "Temperature") ?: s.targets.optDouble(k).takeIf { !it.isNaN() } ?: 20.0)
        }
        targets.put(curOpt(s), v)
        showMsg("Gönderiliyor…")
        bgTask({
            api.setTargetTemperatures(ep.id, targets)
            ui.post { pendingTarget = null; showMsg("Hedef ${fmt(v)} yapıldı"); refresh() }
        }, { m -> pendingTarget = null; showError("Hedef ayarlanamadı", m) })
    }

    private fun setOption(option: String) {
        val ep = current ?: return
        showMsg("Gönderiliyor…")
        // Sunucu durum değişince modu kendisi Manuel'e çeviriyor (kayıtlarda tek olayda option+mode geliyor)
        bgTask({
            api.setOption(ep.id, option); ui.post { showMsg(""); refresh() }
        }, { m -> showError("Durum değiştirilemedi", m) })
    }

    private fun setMode(mode: String) {
        val ep = current ?: return
        showMsg("Gönderiliyor…")
        bgTask({
            val opt = if (mode == "manual") {
                val o = live.optString("option", "").ifEmpty { status?.option ?: "" }
                if (o in listOf("home", "away", "sleep", "custom")) o else "home"
            } else null
            api.setMode(ep.id, mode, opt)
            ui.post { showMsg(""); refresh() }
        }, { m -> showError("Mod değiştirilemedi", m) })
    }
}
