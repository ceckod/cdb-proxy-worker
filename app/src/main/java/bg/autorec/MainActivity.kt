package bg.autorec

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var info: TextView
    private lateinit var etRecord: EditText
    private lateinit var etMore: EditText
    private lateinit var etActive: EditText
    private lateinit var etDays: EditText
    private lateinit var folderInfo: TextView

    private fun label(t: String) = TextView(this).apply { text = t; textSize = 13f; setPadding(0, 24, 0, 4) }
    private fun field(hint: String, key: String) = EditText(this).apply {
        this.hint = hint; textSize = 13f
        setText(Cfg.prefs(this@MainActivity).getString(key, ""))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        fun btn(t: String, f: () -> Unit) = root.addView(Button(this).apply { text = t; setOnClickListener { f() } })

        btn("Отвори настройки за достъпност") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        btn("Изключи оптимизацията на батерията") { batteryExempt() }
        btn("Обнови") { refresh() }
        btn("Изпрати лог") { shareLog() }

        root.addView(label("Допълнителни надписи на бутоните (със запетая, малки/големи букви без значение)"))
        etRecord = field("Запис: напр. запис, record, call recording", "w_record"); root.addView(etRecord)
        etMore = field("Меню Още: напр. още, more", "w_more"); root.addView(etMore)
        etActive = field("Записът тече: напр. спри, stop, recording", "w_active"); root.addView(etActive)
        btn("Запази надписите") { saveWords() }

        root.addView(label("Чистене на стари записи (само папка в споделеното хранилище; Google Phone пази записите си в частна папка, която не се вижда оттук)"))
        folderInfo = TextView(this).apply { textSize = 12f }; root.addView(folderInfo)
        btn("Избери папка със записи") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 7) }
        etDays = EditText(this).apply {
            hint = "Дни (0 = изключено)"; inputType = InputType.TYPE_CLASS_NUMBER
            setText(Cfg.prefs(this@MainActivity).getInt("days", 30).toString())
        }
        root.addView(etDays)
        btn("Запази дните") { Cfg.prefs(this).edit().putInt("days", etDays.text.toString().toIntOrNull() ?: 30).apply(); refresh() }

        info = TextView(this).apply { textSize = 12f; setTextIsSelectable(true); setPadding(0, 32, 0, 0) }
        root.addView(info)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() { super.onResume(); refresh() }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 7 && res == RESULT_OK && data?.data != null) {
            val u: Uri = data.data!!
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Throwable) {}
            Cfg.prefs(this).edit().putString("tree_uri", u.toString()).putLong("last_cleanup", 0L).apply()
            refresh()
        }
    }

    private fun saveWords() {
        Cfg.prefs(this).edit()
            .putString("w_record", etRecord.text.toString())
            .putString("w_more", etMore.text.toString())
            .putString("w_active", etActive.text.toString()).apply()
    }

    private fun batteryExempt() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        try {
            if (!pm.isIgnoringBatteryOptimizations(packageName))
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            else startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Throwable) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }

    private fun report(): String {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: ""
        val on = enabled.contains(packageName)
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val p = getSharedPreferences("diag", MODE_PRIVATE)
        val t = p.getLong("time", 0L)
        val last = if (t == 0L) "никога" else SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault()).format(Date(t))
        return "AutoRecord v1.2 | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE}\n" +
            "Услугата е включена: ${if (on) "ДА" else "НЕ"}\n" +
            "Батерия без оптимизация: ${if (pm.isIgnoringBatteryOptimizations(packageName)) "ДА" else "НЕ"}\n" +
            "Събития получени: ${p.getInt("events", 0)}\n" +
            "Последна активност: $last\n\nДействия:\n${p.getString("log", "-")}\n\n" +
            "Видени надписи:\n${p.getString("labels", "-")}"
    }

    private fun refresh() {
        val tree = Cfg.prefs(this).getString("tree_uri", null)
        folderInfo.text = "Папка: " + (tree ?: "не е избрана")
        info.text = report()
    }

    private fun shareLog() {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, "AutoRecord лог"); putExtra(Intent.EXTRA_TEXT, report())
        }, "Изпрати лог"))
    }
}
