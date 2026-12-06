package bg.autorec

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    companion object {
        var unlocked = false      // преживява recreate() при смяна на темата
        var lastPause = 0L
        const val GRACE_MS = 30_000L
    }

    private lateinit var content: FrameLayout
    private lateinit var bar: LinearLayout
    private val tabBtns = ArrayList<Button>()
    private var tab = 0
    private var authInFlight = false

    // палитра
    private var dark = false
    private var cText = Color.BLACK
    private var cSub = Color.GRAY
    private var cCard = 0xFFF2F2F2.toInt()
    private var cBar = 0xFFEAEAEA.toInt()
    private var cOk = 0xFF2E7D32.toInt()
    private var cBad = 0xFFC62828.toInt()
    private var cIn = 0xFF1976D2.toInt()
    private var cOut = 0xFFEF6C00.toInt()

    private fun computeDark(): Boolean = when (Cfg.prefs(this).getString("theme", "auto")) {
        "dark" -> true
        "light" -> false
        else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun dp(i: Int) = (i * resources.displayMetrics.density).toInt()
    private fun fmt(p: String, t: Long) = SimpleDateFormat(p, Locale.getDefault()).format(Date(t))
    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }
    private fun tv(t: String, size: Float = 14f, bold: Boolean = false, color: Int = cText) =
        TextView(this).apply {
            text = t; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        dark = computeDark()
        setTheme(if (dark) android.R.style.Theme_Material else android.R.style.Theme_Material_Light)
        super.onCreate(savedInstanceState)
        if (dark) {
            cText = 0xFFEDEDED.toInt(); cSub = 0xFF9E9E9E.toInt(); cCard = 0xFF262626.toInt(); cBar = 0xFF1A1A1A.toInt()
            cOk = 0xFF66BB6A.toInt(); cBad = 0xFFEF5350.toInt(); cIn = 0xFF64B5F6.toInt(); cOut = 0xFFFFB74D.toInt()
        }
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(cBar) }
        listOf("Записи", "Лог", "Настройки").forEachIndexed { i, name ->
            val b = Button(this).apply { text = name; setOnClickListener { show(i) } }
            tabBtns.add(b); bar.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(bar)
        setContentView(root)
        WatchdogJob.schedule(this)
    }

    // ---------------- заключване ----------------
    private fun lockEnabled() = Cfg.prefs(this).getBoolean("lock", false)

    override fun onResume() {
        super.onResume()
        if (lockEnabled()) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val needLock = lockEnabled() && (!unlocked || System.currentTimeMillis() - lastPause > GRACE_MS)
        if (needLock) { unlocked = false; showLock() } else show(tab)
    }

    override fun onPause() { super.onPause(); lastPause = System.currentTimeMillis() }

    private fun showLock() {
        bar.visibility = View.GONE
        content.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(32), dp(32), dp(32), dp(32)) }
        col.addView(tv("🔒", 56f).apply { gravity = Gravity.CENTER })
        col.addView(tv("AutoRecord е заключен", 18f, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(24)) })
        col.addView(Button(this).apply { text = "Отключи"; setOnClickListener { authenticate() } })
        content.addView(col, FrameLayout.LayoutParams(-1, -1))
        authenticate()
    }

    private fun unlockOk() { authInFlight = false; unlocked = true; show(tab) }

    private fun authenticate() {
        if (authInFlight) return
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                authInFlight = true
                val prompt = BiometricPrompt.Builder(this)
                    .setTitle("AutoRecord").setSubtitle("Потвърди кой си")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    .build()
                prompt.authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { unlockOk() }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) { authInFlight = false }
                })
            } else {
                val km = getSystemService(KeyguardManager::class.java)
                @Suppress("DEPRECATION")
                val i = km.createConfirmDeviceCredentialIntent("AutoRecord", "Потвърди кой си")
                if (i != null) { authInFlight = true; startActivityForResult(i, 9) } else unlockOk()
            }
        } catch (_: Throwable) { authInFlight = false }
    }

    // ---------------- екрани ----------------
    private fun show(t: Int) {
        tab = t
        bar.visibility = View.VISIBLE
        content.removeAllViews()
        content.addView(when (t) { 0 -> recordsView(); 1 -> logView(); else -> settingsView() })
        tabBtns.forEachIndexed { i, b -> b.alpha = if (i == t) 1f else 0.5f }
    }

    private fun page(): Pair<ScrollView, LinearLayout> {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        return ScrollView(this).apply { addView(col) } to col
    }

    private fun serviceOn(): Boolean =
        (Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: "").contains(packageName)

    // ---- Записи ----
    private fun recordsView(): View {
        val (sv, col) = page()
        val on = serviceOn()
        col.addView(tv(if (on) "● Услугата работи" else "● Услугата е изключена", 15f, true, if (on) cOk else cBad))
        if (!on) col.addView(Button(this).apply {
            text = "Включи в настройки за достъпност"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        val calls = CallStore.all(this)
        val rec = calls.count { it.has("rec") }
        val failed = calls.count { !it.has("rec") && it.has("alert") }
        col.addView(tv("Обаждания: ${calls.size} · записани: $rec · неуспешни: $failed", 13f).apply { setPadding(0, dp(4), 0, dp(8)) })
        col.addView(Button(this).apply {
            text = "Отвори Google Phone (за аудиото)"
            setOnClickListener {
                val i = packageManager.getLaunchIntentForPackage("com.google.android.dialer")
                    ?: packageManager.getLaunchIntentForPackage("com.android.dialer")
                try {
                    startActivity(i ?: Intent(Intent.ACTION_VIEW).setType(android.provider.CallLog.Calls.CONTENT_TYPE))
                } catch (_: Throwable) {
                    Toast.makeText(context, "Не мога да отворя набирача", Toast.LENGTH_SHORT).show()
                }
            }
        })
        col.addView(tv("Самите аудио файлове се пазят в Google Phone (Скорошни → разговора → Записи) и не са достъпни оттук. Тук е историята кога е тръгнал запис.", 12f, false, cSub))

        var lastDay = ""
        val today = fmt("dd.MM.yyyy", System.currentTimeMillis())
        val yest = fmt("dd.MM.yyyy", System.currentTimeMillis() - 86_400_000L)
        if (calls.isEmpty()) col.addView(tv("\nОще няма обаждания.", 14f))
        if (calls.size > 100) col.addView(tv("Показани са последните 100.", 12f, false, cSub))
        for (c in calls.take(100)) {
            val id = c.optLong("id")
            val day = fmt("dd.MM.yyyy", id)
            if (day != lastDay) {
                lastDay = day
                val pre = when (day) { today -> "Днес · "; yest -> "Вчера · "; else -> "" }
                col.addView(tv(pre + cap(fmt("EEEE, dd.MM.yyyy", id)), 13f, true, cSub).apply { setPadding(0, dp(16), 0, dp(4)) })
            }
            col.addView(callRow(c))
        }
        return sv
    }

    private fun callRow(c: JSONObject): View {
        val id = c.optLong("id"); val end = c.optLong("end", 0L)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(12), dp(10)); setBackgroundColor(cCard)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(6)) }
        }
        val name = c.optString("name", "").ifEmpty { "Неизвестен" }
        box.addView(tv(name, 16f, true))
        val dir = c.optString("dir", "")
        val dirTxt = when (dir) { "in" -> "↙ Входящо"; "out" -> "↗ Изходящо"; else -> "Обаждане" }
        val dirCol = when (dir) { "in" -> cIn; "out" -> cOut; else -> cSub }
        val l2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        l2.addView(tv(dirTxt, 13f, true, dirCol))
        l2.addView(tv("  ·  ${fmt("EEE, dd.MM.yyyy", id)}  ·  ${fmt("HH:mm", id)}", 13f, false, cSub))
        box.addView(l2)
        val sub = c.optString("sub", "")
        val dur = if (end > 0) { val s = (end - id) / 1000; "%d:%02d".format(s / 60, s % 60) + " (с позвъняването)" } else "в ход"
        box.addView(tv(listOf(sub, dur).filter { it.isNotEmpty() }.joinToString(" · "), 12f, false, cSub))
        when {
            c.has("rec") -> box.addView(tv("✓ Записът тръгна в ${fmt("HH:mm:ss", c.optLong("rec"))}", 13f, true, cOk))
            c.has("alert") -> box.addView(tv("✗ Не тръгна: ${c.optString("alert")}", 13f, true, cBad))
            end == 0L -> box.addView(tv("… изчаква се", 13f, false, cSub))
            else -> box.addView(tv("– Без запис (неотговорено или не е засечено)", 13f, false, cSub))
        }
        return box
    }

    // ---- Лог ----
    private fun report(): String {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val p = getSharedPreferences("diag", MODE_PRIVATE)
        val t = p.getLong("time", 0L)
        val last = if (t == 0L) "никога" else fmt("dd.MM HH:mm:ss", t)
        return "AutoRecord v1.5.1 | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE}\n" +
            "Услугата е включена: ${if (serviceOn()) "ДА" else "НЕ"}\n" +
            "Батерия без оптимизация: ${if (pm.isIgnoringBatteryOptimizations(packageName)) "ДА" else "НЕ"}\n" +
            "Събития получени: ${p.getInt("events", 0)}\n" +
            "Последна активност: $last\n\nДействия:\n${p.getString("log", "-")}" +
            (if (Cfg.prefs(this).getBoolean("debug_labels", false))
                "\n\nВидени надписи (може да съдържат имена и номера!):\n${p.getString("labels", "-")}" else "")
    }

    private fun logView(): View {
        val (sv, col) = page()
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply { text = "Обнови"; setOnClickListener { show(1) } }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Button(this).apply {
            text = "Изпрати лог"
            setOnClickListener {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "AutoRecord лог"); putExtra(Intent.EXTRA_TEXT, report())
                }, "Изпрати лог"))
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(row)
        col.addView(tv(report(), 11f).apply { setTextIsSelectable(true); typeface = Typeface.MONOSPACE })
        return sv
    }

    // ---- Настройки ----
    private fun field(hint: String, key: String) = EditText(this).apply {
        this.hint = hint; textSize = 13f; setText(Cfg.prefs(this@MainActivity).getString(key, ""))
        setTextColor(cText); setHintTextColor(cSub)
    }

    private fun settingsView(): View {
        val (sv, col) = page()
        fun btn(t: String, f: () -> Unit) = col.addView(Button(this).apply { text = t; setOnClickListener { f() } })
        fun head(t: String) = col.addView(tv(t, 15f, true).apply { setPadding(0, dp(20), 0, dp(2)) })

        col.addView(tv("Външен вид и сигурност", 15f, true))
        val th = Cfg.prefs(this).getString("theme", "auto")
        btn("Тема: " + when (th) { "dark" -> "тъмна"; "light" -> "светла"; else -> "автоматична (като телефона)" }) {
            val next = when (th) { "auto" -> "light"; "light" -> "dark"; else -> "auto" }
            Cfg.prefs(this).edit().putString("theme", next).apply()
            recreate()
        }
        btn("Заключване с биометрия / ПИН: " + if (lockEnabled()) "ВКЛЮЧЕНО" else "изключено") {
            val km = getSystemService(KeyguardManager::class.java)
            if (!lockEnabled() && !km.isDeviceSecure) {
                Toast.makeText(this, "Първо задай заключване на екрана (ПИН, шаблон или отпечатък) в настройките на телефона", Toast.LENGTH_LONG).show()
            } else {
                Cfg.prefs(this).edit().putBoolean("lock", !lockEnabled()).apply()
                unlocked = true; lastPause = System.currentTimeMillis()
                onResume()
            }
        }
        col.addView(tv("Заключването ползва отпечатъка/лицето или ПИН-а/шаблона на самия телефон. При включено заключване екранът не може да се снима.", 12f, false, cSub))

        head("Лог")
        btn("Подробен лог (надписи от екрана): " + if (Cfg.prefs(this).getBoolean("debug_labels", false)) "ВКЛ" else "изкл") {
            val c = Cfg.prefs(this); c.edit().putBoolean("debug_labels", !c.getBoolean("debug_labels", false)).apply(); show(2)
        }
        col.addView(tv("Включвай го само при проблем: записва всичко, което набирачът показва (вкл. имена и номера от контактите). По подразбиране е изключен.", 12f, false, cSub))

        head("Система")
        btn("Настройки за достъпност") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        btn("Изключи оптимизацията на батерията") { batteryExempt() }

        head("Надписи на бутоните")
        col.addView(tv("Допълнителни думи със запетая – важат веднага.", 12f, false, cSub))
        val etR = field("Запис: напр. запис, record", "w_record"); col.addView(etR)
        val etM = field("Меню Още: напр. още, more", "w_more"); col.addView(etM)
        val etA = field("Записът тече: напр. спри, stop", "w_active"); col.addView(etA)
        btn("Запази надписите") {
            Cfg.prefs(this).edit().putString("w_record", etR.text.toString())
                .putString("w_more", etM.text.toString()).putString("w_active", etA.text.toString()).apply()
            Toast.makeText(this, "Запазено", Toast.LENGTH_SHORT).show()
        }

        head("Чистене на стари файлове")
        col.addView(tv("Само папка в споделеното хранилище. Записите на Google Phone не се виждат оттук.", 12f, false, cSub))
        col.addView(tv("Папка: " + (Cfg.prefs(this).getString("tree_uri", null) ?: "не е избрана"), 12f))
        btn("Избери папка") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 7)
        }
        val etD = EditText(this).apply {
            hint = "Дни (0 = изключено)"; inputType = InputType.TYPE_CLASS_NUMBER
            setText(Cfg.prefs(this@MainActivity).getInt("days", 30).toString())
            setTextColor(cText); setHintTextColor(cSub)
        }
        col.addView(etD)
        btn("Запази дните") {
            Cfg.prefs(this).edit().putInt("days", etD.text.toString().toIntOrNull() ?: 30).apply()
            Toast.makeText(this, "Запазено", Toast.LENGTH_SHORT).show()
        }

        head("История")
        btn("Изчисти историята на обажданията") { CallStore.clear(this); Toast.makeText(this, "Изчистено", Toast.LENGTH_SHORT).show() }
        return sv
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 9) { authInFlight = false; if (res == RESULT_OK) unlockOk(); return }
        if (req == 7 && res == RESULT_OK && data?.data != null) {
            val u: Uri = data.data!!
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Throwable) {}
            Cfg.prefs(this).edit().putString("tree_uri", u.toString()).putLong("last_cleanup", 0L).apply()
            show(2)
        }
    }

    private fun batteryExempt() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        try {
            if (!pm.isIgnoringBatteryOptimizations(packageName))
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            else startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Throwable) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}
