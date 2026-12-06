package bg.autorec

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }
        layout.addView(TextView(this).apply {
            text = "1. Натисни бутона и включи „Auto Запис\" в Достъпност.\n" +
                "2. Ако е сиво: Настройки → Приложения → Auto Запис → ⋮ → " +
                "Разреши ограничените настройки.\n" +
                "3. Обади се и виж дали записът тръгва сам."
            textSize = 16f
        })
        layout.addView(Button(this).apply {
            text = "Отвори настройки за достъпност"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })
        setContentView(layout)
    }
}
