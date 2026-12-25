package id.nexchat.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val bg = Color.rgb(10, 17, 31)
    private val panel = Color.rgb(20, 30, 47)
    private val accent = Color.rgb(66, 210, 180)
    private val muted = Color.rgb(170, 182, 198)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = Color.BLACK
        showWelcome()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun makeText(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean = false
    ): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
    }

    private fun showWelcome() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(32), dp(28), dp(32))
            setBackgroundColor(bg)
        }
        val logo = makeText("N", 42f, bg, true).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(accent)
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(76)).apply {
                gravity = Gravity.CENTER
                bottomMargin = dp(24)
            }
        }
        val title = makeText("Nexchat", 30f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
        }
        val subtitle = makeText(
            "Tetap terhubung, bahkan tanpa internet.", 15f, muted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(30))
        }
        val status = makeText("FONDASI APLIKASI BERHASIL DIMUAT", 12f, accent).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(18))
        }
        val button = Button(this).apply {
            text = "Mulai"
            isAllCaps = false
            setOnClickListener { showHome() }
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

    private fun showHome() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(18))
        }
        val logo = makeText("N", 22f, bg, true).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(accent)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        brand.addView(makeText("Nexchat", 22f, Color.WHITE, true))
        brand.addView(makeText("Ruang komunikasi kamu", 12f, muted))
        val headerSpacer = View(this)
        header.addView(logo)
        header.addView(brand)
        header.addView(headerSpacer, LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(makeText("⋮", 28f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            setOnClickListener {
                Toast.makeText(this@MainActivity, "Menu lainnya segera hadir", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(header)

        val connection = makeText("●  MODE LOKAL  •  OFFLINE", 12f, accent, true).apply {
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        root.addView(connection)

        val search = EditText(this).apply {
            hint = "Cari percakapan atau kontak"
            setHintTextColor(muted)
            setTextColor(Color.WHITE)
            textSize = 14f
            setSingleLine(true)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundColor(panel)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(20), dp(14), dp(20), dp(18))
            }
        }
        root.addView(search)

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(20))
        }
        content.addView(makeText("Beranda", 26f, Color.WHITE, true))
        content.addView(makeText("Percakapan terbaru", 14f, muted).apply {
            setPadding(0, dp(6), 0, dp(18))
        })

        val emptyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(28), dp(20), dp(28))
            setBackgroundColor(panel)
        }
        emptyCard.addView(makeText("💬", 38f, Color.WHITE).apply {
            gravity = Gravity.CENTER
        })
        emptyCard.addView(makeText("Belum ada percakapan", 18f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        })
        emptyCard.addView(makeText(
            "Mulai chat baru untuk melihat percakapanmu di sini.",
            13f, muted
        ).apply {
            gravity = Gravity.CENTER
        })
        val newChat = Button(this).apply {
            text = "＋  Mulai chat baru"
            isAllCaps = false
            setOnClickListener {
                Toast.makeText(this@MainActivity, "Fitur chat sedang kita bangun", Toast.LENGTH_SHORT).show()
            }
        }
        emptyCard.addView(newChat, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(18) })
        content.addView(emptyCard)

        content.addView(makeText("Yang akan hadir", 18f, Color.WHITE, true).apply {
            setPadding(0, dp(26), 0, dp(12))
        })
        content.addView(makeText(
            "• Kontak dan undangan pribadi\n• Menemukan perangkat di sekitar\n• Chat offline dan enkripsi",
            14f, muted
        ).apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(panel)
        })

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(10), dp(6), dp(10))
            setBackgroundColor(panel)
        }
        val navItems = listOf("Beranda", "Kontak", "Perangkat", "Setelan")
        navItems.forEachIndexed { index, label ->
            val item = makeText(label, 11f, if (index == 0) accent else muted, index == 0).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (index == 0) {
                        showHome()
                    } else {
                        Toast.makeText(this@MainActivity, "$label sedang kita siapkan", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            nav.addView(item)
        }
        root.addView(nav)
        setContentView(root)
    }
}
