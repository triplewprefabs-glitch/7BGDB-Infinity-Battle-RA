package com.energyops.arcore

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class EnergyOpsMenuActivity : Activity() {
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun panelBackground(): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.rgb(5, 39, 65), Color.rgb(3, 19, 36))
        ).apply {
            cornerRadius = dp(22).toFloat()
            setStroke(dp(1), Color.rgb(66, 195, 235))
        }

    private fun actionBackground(): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.rgb(5, 104, 145), Color.rgb(12, 174, 211))
        ).apply {
            cornerRadius = dp(13).toFloat()
            setStroke(dp(1), Color.rgb(116, 229, 255))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(3, 20, 37)
        window.navigationBarColor = Color.rgb(3, 20, 37)
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(24), dp(22), dp(24))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(2, 17, 32), Color.rgb(4, 49, 78), Color.rgb(2, 15, 29))
            )
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(30), dp(22), dp(26))
            background = panelBackground()
        }
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
        }
        root.addView(card, params)

        val eyebrow = TextView(this).apply {
            text = "SISTEMA DE COMBATE AR"
            textSize = 11f
            letterSpacing = 0.22f
            setTextColor(Color.rgb(112, 224, 255))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        card.addView(eyebrow, LinearLayout.LayoutParams(-1, -2))

        val title = TextView(this).apply {
            text = "ENERGY OPS"
            textSize = 30f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(105, 221, 255))
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(4))
        }
        card.addView(title, LinearLayout.LayoutParams(-1, -2))

        val subtitle = TextView(this).apply {
            text = "PROTÓTIPO ANDROID · ARCORE"
            textSize = 12f
            letterSpacing = 0.08f
            setTextColor(Color.rgb(194, 229, 244))
            gravity = Gravity.CENTER
        }
        card.addView(subtitle, LinearLayout.LayoutParams(-1, -2))

        val shield = TextView(this).apply {
            text = "⬡"
            textSize = 68f
            setTextColor(Color.rgb(67, 210, 246))
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        }
        card.addView(shield, LinearLayout.LayoutParams(-1, -2))

        val description = TextView(this).apply {
            text = "Rastreamento espacial nativo em desenvolvimento. Esta versão permite testar a câmera e a estabilidade de pose do ARCore."
            textSize = 13f
            setTextColor(Color.rgb(194, 219, 233))
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(4), 0, dp(4), dp(18))
        }
        card.addView(description, LinearLayout.LayoutParams(-1, -2))

        val start = Button(this).apply {
            text = "INICIAR TESTE ARCORE"
            isAllCaps = true
            textSize = 13f
            letterSpacing = 0.05f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = actionBackground()
            setPadding(dp(12), dp(13), dp(12), dp(13))
            setOnClickListener { startActivity(Intent(this@EnergyOpsMenuActivity, ArCoreDiagnosticActivity::class.java)) }
        }
        card.addView(start, LinearLayout.LayoutParams(-1, dp(54)))

        val diagnostic = Button(this).apply {
            text = "ABRIR DIAGNÓSTICO"
            isAllCaps = true
            textSize = 12f
            letterSpacing = 0.04f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(205, 242, 255))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.rgb(5, 39, 60))
                setStroke(dp(1), Color.rgb(54, 156, 190))
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { startActivity(Intent(this@EnergyOpsMenuActivity, ArCoreDiagnosticActivity::class.java)) }
        }
        card.addView(diagnostic, LinearLayout.LayoutParams(-1, dp(50)).apply {
            topMargin = dp(10)
        })

        val footer = TextView(this).apply {
            text = "ENERGY OPS  •  VERSÃO DE TESTE"
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(Color.rgb(105, 173, 199))
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, 0)
        }
        root.addView(footer, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }
}
