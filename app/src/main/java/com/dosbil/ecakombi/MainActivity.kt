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
    private val bg = Color.parseColor("#0F1115")
    private val card = Color.parseColor("#1A1D24")
    private val accent = Color.parseColor("#FF6A2B")
    private val txt = Color.WHITE
    private val dim = Color.parseColor("#8A8F98")

    // Ana ekran görünümleri
    private lateinit var tvName: TextView
    private lateinit var tvTemp: TextView
    private lateinit var tvInfo: TextView
    private lateinit var tvTarget: TextView
    private lateinit var tvFlame: TextView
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
        window.statusBarColor = bg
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

    // ---------- ana ekran ----------
    private fun showMain() {
        val scroll = ScrollView(this).apply { setBackgroundColor(bg) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(28), dp(20), dp(28))
        }
        scroll.addView(root)

        // Üst satır
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        tvName = text(current?.name ?: "", 22f, bold = true).apply {
            setOnLongClickListener { showRaw(); true }   // uzun bas: ham veri
        }
        top.addView(tvName, lp(0, weight = 1f))
        if (endpoints.size > 1) top.addView(button("Cihaz") { pickDevice() }, lp(LinearLayout.LayoutParams.WRAP_CONTENT))
        top.addView(button("⟳") { refresh() }, lp(dp(52)).apply { leftMargin = dp(8) })
        top.addView(button("Çıkış") { confirmLogout() }, lp(LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) })
        root.addView(top)
        val u = userInfo?.optJSONObject("user") ?: userInfo
        tvUser = text("Hesap: " + (u?.optString("email") ?: "?") + "  •  " + (u?.optString("id")?.take(8) ?: "?"), 12f, dim)
        root.addView(tvUser, lp(top = 4))

        // Sıcaklık kartı
        val big = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = bgShape(card, 24); setPadding(dp(16), dp(24), dp(16), dp(24))
        }
        big.addView(text("Oda sıcaklığı", 14f, dim))
        tvTemp = text("--", 64f, bold = true)
        big.addView(tvTemp)
        tvInfo = text("", 14f, dim)
        big.addView(tvInfo)
        tvFlame = text("", 16f, bold = true).apply { setPadding(0, dp(10), 0, 0) }
        big.addView(tvFlame)
        root.addView(big, lp(top = 20))

        // Hedef sıcaklık
        val tgt = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; background = bgShape(card, 24)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val minus = button("−") { changeTarget(-0.1) }.apply { textSize = 28f }
        val plus = button("+") { changeTarget(+0.1) }.apply { textSize = 28f; background = bgShape(accent, 12) }
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        mid.addView(text("Hedef", 13f, dim))
        tvTarget = text("--", 36f, accent, true)
        mid.addView(tvTarget)
        tgt.addView(minus, lp(dp(64), dp(64)))
        tgt.addView(mid, lp(0, weight = 1f))
        tgt.addView(plus, lp(dp(64), dp(64)))
        root.addView(tgt, lp(top = 14))

        // Durum ve Mod ayrı menülerden (yanlışlıkla değişmesin), Grafik ayrı ekranda
        val menuRow = LinearLayout(this)
        btnOption = button("Durum") { pickOption() }.apply { textSize = 14f }
        btnMode = button("Mod") { pickMode() }.apply { textSize = 14f }
        val btnChart = button("📈 Grafik") { openReport() }.apply { textSize = 14f }
        menuRow.addView(btnOption, lp(0, dp(52), 1f))
        menuRow.addView(btnMode, lp(0, dp(52), 1f).apply { leftMargin = dp(8) })
        menuRow.addView(btnChart, lp(0, dp(52), 1f).apply { leftMargin = dp(8) })
        root.addView(menuRow, lp(top = 14))

        tvMsg = text("", 13f, dim).apply { gravity = Gravity.CENTER }
        root.addView(tvMsg, lp(top = 20))

        setContentView(scroll)
        status?.let { render(it) }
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

    private fun pickMode() {
        val keys = modeNames.keys.toList()
        val cur = live.optString("mode", "").ifEmpty { status?.mode ?: "" }
        AlertDialog.Builder(this)
            .setTitle("Mod seç")
            .setSingleChoiceItems(modeNames.values.toTypedArray(), keys.indexOf(cur)) { d, i ->
                d.dismiss()
                if (keys[i] != cur) setMode(keys[i])
            }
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
        tvName.text = s.name
        val temp = liveNum("temperature") ?: s.temperature
        val hum = liveNum("humidity") ?: s.humidity
        val combi = live.optString("combiState", "").ifEmpty { s.raw.optJSONObject("endpoint")?.optString("combiState") ?: "" }
        val devConn = live.optJSONObject("device")?.opt("isConnected")?.toString()
        tvTemp.text = fmt(temp)
        val parts = mutableListOf<String>()
        hum?.let { parts += "Nem %${it.toInt()}" }
        when {
            devConn == "true" || (temp != null && combi != "connectionLost") -> parts += "Bağlı"
            combi == "connectionLost" -> parts += "⚠ Termostat bağlantısı yok"
        }
        if (socket?.connected != true) parts += "canlı bağlantı bekleniyor"
        tvInfo.text = parts.joinToString("  •  ")
        tvFlame.text = when (combi) { "on" -> "🔥 Kombi yanıyor"; "off" -> "Kombi beklemede"; else -> "" }
        tvFlame.setTextColor(if (combi == "on") accent else dim)
        if (pendingTarget == null) tvTarget.text = if (curOpt(s) == "frozen") "Kapalı" else fmt(currentTargetOf(s))

        val opt = live.optString("option", "").ifEmpty { s.option }
        val mod = live.optString("mode", "").ifEmpty { s.mode }
        btnOption?.text = "Durum: " + (optionNames[opt] ?: opt)
        btnMode?.text = "Mod: " + (modeNames[mod] ?: mod)
        tvMsg.text = "Güncellendi: " + java.text.SimpleDateFormat("HH:mm:ss", Locale("tr")).format(java.util.Date())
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
        }, { m -> pendingTarget = null; showMsg(m); refresh() })
    }

    private fun setOption(option: String) {
        val ep = current ?: return
        showMsg("Gönderiliyor…")
        bgTask({
            if (status?.mode != "manual") api.setMode(ep.id, "manual")
            api.setOption(ep.id, option); ui.post { refresh() }
        })
    }

    private fun setMode(mode: String) {
        val ep = current ?: return
        showMsg("Gönderiliyor…")
        bgTask({
            api.setMode(ep.id, mode)
            ui.post { refresh() }
        })
    }
}
