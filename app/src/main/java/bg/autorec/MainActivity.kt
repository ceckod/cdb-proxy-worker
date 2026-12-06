package bg.autorec

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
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
    private lateinit var content: FrameLayout
    private val tabBtns = ArrayList<Button>()
    private var tab = 0

    private fun dp(i: Int) = (i * resources.displayMetrics.density).toInt()
    private fun fmt(p: String, t: Long) = SimpleDateFormat(p, Locale.getDefault()).format(Date(t))
    private fun tv(t: String, size: Float = 14f, bold: Boolean = false, color: Int = Color.BLACK) =
        TextView(this).apply {
            text = t; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(0xFFEEEEEE.toInt()) }
        listOf("Записи", "Лог", "Настройки").forEachIndexed { i, name ->
            val b = Button(this).apply { text = name; setOnClickListener { show(i) } }
            tabBtns.add(b); bar.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(bar)
        setContentView(root)
        WatchdogJob.schedule(this)
        show(0)
    }

    override fun onResume() { super.onResume(); show(tab) }

    private fun show(t: Int) {
        tab = t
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

    // ---------------- Таб 1: Записи ----------------
    private fun recordsView(): View {
        val (sv, col) = page()
        val on = serviceOn()
        col.addView(tv(if (on) "● Услугата работи" else "● Услугата е изключена", 15f, true,
            if (on) 0xFF2E7D32.toInt() else 0xFFC62828.toInt()))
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
                    // ако не е намерен по име, отвори списъка с обаждания на системния набирач
                    startActivity(i ?: Intent(Intent.ACTION_VIEW).setType(android.provider.CallLog.Calls.CONTENT_TYPE))
                } catch (_: Throwable) {
                    Toast.makeText(context, "Не мога да отворя набирача", Toast.LENGTH_SHORT).show()
                }
            }
        })
        col.addView(tv("Самите аудио файлове се пазят в Google Phone (Скорошни → разговора → Записи) и не са достъпни оттук. Тук е историята кога е тръгнал запис.", 12f, false, Color.GRAY))

        var lastDay = ""
        val today = fmt("dd.MM.yyyy", System.currentTimeMillis())
        val yest = fmt("dd.MM.yyyy", System.currentTimeMillis() - 86_400_000L)
        if (calls.isEmpty()) col.addView(tv("\nОще няма обаждания.", 14f))
        if (calls.size > 100) col.addView(tv("Показани са последните 100.", 12f, false, Color.GRAY))
        for (c in calls.take(100)) {
            val id = c.optLong("id")
            val day = fmt("dd.MM.yyyy", id)
            if (day != lastDay) {
                lastDay = day
                col.addView(tv(when (day) { today -> "Днес"; yest -> "Вчера"; else -> day }, 13f, true, Color.DKGRAY)
                    .apply { setPadding(0, dp(16), 0, dp(4)) })
            }
            col.addView(callRow(c))
        }
        return sv
    }

    private fun callRow(c: JSONObject): View {
        val id = c.optLong("id"); val end = c.optLong("end", 0L)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)); setBackgroundColor(0xFFF5F5F5.toInt())
        }
        val name = c.optString("name", "").ifEmpty { "Неизвестен" }
        box.addView(tv("${fmt("HH:mm", id)}  $name", 15f, true))
        val sub = c.optString("sub", "")
        val dur = if (end > 0) { val s = (end - id) / 1000; "%d:%02d".format(s / 60, s % 60) + " (с позвъняването)" } else "в ход"
        box.addView(tv(listOf(sub, dur).filter { it.isNotEmpty() }.joinToString(" · "), 12f, false, Color.GRAY))
        when {
            c.has("rec") -> box.addView(tv("✓ Записът тръгна в ${fmt("HH:mm:ss", c.optLong("rec"))}", 13f, true, 0xFF2E7D32.toInt()))
            c.has("alert") -> box.addView(tv("✗ Не тръгна: ${c.optString("alert")}", 13f, true, 0xFFC62828.toInt()))
            end == 0L -> box.addView(tv("… изчаква се", 13f, false, Color.GRAY))
            else -> box.addView(tv("– Без запис (неотговорено или не е засечено)", 13f, false, Color.GRAY))
        }
        val lp = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, dp(6)) }
        box.layoutParams = lp
        return box
    }

    // ---------------- Таб 2: Лог ----------------
    private fun report(): String {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val p = getSharedPreferences("diag", MODE_PRIVATE)
        val t = p.getLong("time", 0L)
        val last = if (t == 0L) "никога" else fmt("dd.MM HH:mm:ss", t)
        return "AutoRecord v1.4 | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE}\n" +
            "Услугата е включена: ${if (serviceOn()) "ДА" else "НЕ"}\n" +
            "Батерия без оптимизация: ${if (pm.isIgnoringBatteryOptimizations(packageName)) "ДА" else "НЕ"}\n" +
            "Събития получени: ${p.getInt("events", 0)}\n" +
            "Последна активност: $last\n\nДействия:\n${p.getString("log", "-")}\n\n" +
            "Видени надписи:\n${p.getString("labels", "-")}"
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

    // ---------------- Таб 3: Настройки ----------------
    private fun field(hint: String, key: String) = EditText(this).apply {
        this.hint = hint; textSize = 13f; setText(Cfg.prefs(this@MainActivity).getString(key, ""))
    }

    private fun settingsView(): View {
        val (sv, col) = page()
        fun btn(t: String, f: () -> Unit) = col.addView(Button(this).apply { text = t; setOnClickListener { f() } })

        col.addView(tv("Система", 15f, true))
        btn("Настройки за достъпност") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        btn("Изключи оптимизацията на батерията") { batteryExempt() }

        col.addView(tv("Надписи на бутоните", 15f, true).apply { setPadding(0, dp(20), 0, 0) })
        col.addView(tv("Допълнителни думи със запетая – важат веднага.", 12f, false, Color.GRAY))
        val etR = field("Запис: напр. запис, record", "w_record"); col.addView(etR)
        val etM = field("Меню Още: напр. още, more", "w_more"); col.addView(etM)
        val etA = field("Записът тече: напр. спри, stop", "w_active"); col.addView(etA)
        btn("Запази надписите") {
            Cfg.prefs(this).edit().putString("w_record", etR.text.toString())
                .putString("w_more", etM.text.toString()).putString("w_active", etA.text.toString()).apply()
            Toast.makeText(this, "Запазено", Toast.LENGTH_SHORT).show()
        }

        col.addView(tv("Чистене на стари файлове", 15f, true).apply { setPadding(0, dp(20), 0, 0) })
        col.addView(tv("Само папка в споделеното хранилище. Записите на Google Phone не се виждат оттук.", 12f, false, Color.GRAY))
        col.addView(tv("Папка: " + (Cfg.prefs(this).getString("tree_uri", null) ?: "не е избрана"), 12f))
        btn("Избери папка") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 7)
        }
        val etD = EditText(this).apply {
            hint = "Дни (0 = изключено)"; inputType = InputType.TYPE_CLASS_NUMBER
            setText(Cfg.prefs(this@MainActivity).getInt("days", 30).toString())
        }
        col.addView(etD)
        btn("Запази дните") {
            Cfg.prefs(this).edit().putInt("days", etD.text.toString().toIntOrNull() ?: 30).apply()
            Toast.makeText(this, "Запазено", Toast.LENGTH_SHORT).show()
        }

        col.addView(tv("История", 15f, true).apply { setPadding(0, dp(20), 0, 0) })
        btn("Изчисти историята на обажданията") { CallStore.clear(this); Toast.makeText(this, "Изчистено", Toast.LENGTH_SHORT).show() }
        return sv
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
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
