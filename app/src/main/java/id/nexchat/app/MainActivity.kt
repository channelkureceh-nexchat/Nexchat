package id.nexchat.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bg = Color.rgb(10, 17, 31)
        val accent = Color.rgb(66, 210, 180)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 32, 28, 32)
            setBackgroundColor(bg)
        }
        val logo = TextView(this).apply {
            text = "N"
            textSize = 42f
            setTextColor(bg)
            gravity = Gravity.CENTER
            setBackgroundColor(accent)
            val s = (76 * resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                gravity = Gravity.CENTER
                bottomMargin = 24
            }
        }
        val title = TextView(this).apply {
            text = "Nexchat"
            textSize = 30f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "Tetap terhubung, bahkan tanpa internet."
            textSize = 15f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 30)
        }
        val status = TextView(this).apply {
            text = "FONDASI APLIKASI BERHASIL DIMUAT"
            textSize = 12f
            setTextColor(accent)
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 18)
        }
        val button = Button(this).apply {
            text = "Mulai"
            isAllCaps = false
            setOnClickListener { status.text = "Nexchat siap dikembangkan bersama." }
        }
        root.addView(logo)
        root.addView(title)
        root.addView(subtitle)
        root.addView(status)
        root.addView(button, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        setContentView(root)
    }
}
