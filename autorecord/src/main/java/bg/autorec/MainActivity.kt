package bg.autorec

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var info: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
        }
        layout.addView(Button(this).apply {
            text = "Отвори настройки за достъпност"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })
        layout.addView(Button(this).apply {
            text = "Обнови"
            setOnClickListener { refresh() }
        })
        info = TextView(this).apply {
            textSize = 15f
            setTextIsSelectable(true)
        }
        layout.addView(info)
        setContentView(ScrollView(this).apply { addView(layout) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val enabled = (Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: "").contains(packageName)
        val p = getSharedPreferences("diag", Context.MODE_PRIVATE)
        val t = p.getLong("time", 0L)
        val time = if (t == 0L) "никога" else
            SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault()).format(Date(t))
        info.text = "Услугата е включена: " + (if (enabled) "ДА" else "НЕ") +
            "\nСъбития получени: " + p.getInt("events", 0) +
            "\nПоследна активност: " + time +
            "\n\nДействия:\n" + p.getString("log", "-") +
            "\n\nВидени надписи:\n" + p.getString("labels", "-")
    }
}
