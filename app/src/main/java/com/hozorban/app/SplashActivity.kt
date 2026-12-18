package com.hozorban.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.animation.AccelerateDecelerateInterpolator
import android.animation.ObjectAnimator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

class SplashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(10, 10, 10)
        window.navigationBarColor = Color.rgb(10, 10, 10)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(10, 10, 10)) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(Ui.dp(this@SplashActivity, 28), 0, Ui.dp(this@SplashActivity, 28), 0)
        }

        val halo = TextView(this).apply {
            gravity = Gravity.CENTER
            text = "ح"
            textSize = 48f
            setTextColor(Color.rgb(15, 15, 15))
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFFFD34D.toInt())
                setStroke(Ui.dp(this@SplashActivity, 5), 0xFF8F6A12.toInt())
            }
            elevation = Ui.dp(this@SplashActivity, 12).toFloat()
        }
        content.addView(halo, LinearLayout.LayoutParams(Ui.dp(this, 112), Ui.dp(this, 112)).apply {
            bottomMargin = Ui.dp(this@SplashActivity, 22)
        })

        content.addView(TextView(this).apply {
            text = "حضوربان"
            textSize = 29f
            setTextColor(0xFFFFD34D.toInt())
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))

        content.addView(TextView(this).apply {
            text = "مدیریت هوشمند حضور و تردد"
            textSize = 14f
            setTextColor(0xFFB8B4A8.toInt())
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@SplashActivity, 9), 0, Ui.dp(this@SplashActivity, 34))
        }, LinearLayout.LayoutParams(-1, -2))

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFFFFD34D.toInt())
        }
        content.addView(progress, LinearLayout.LayoutParams(Ui.dp(this, 150), Ui.dp(this, 4)).apply {
            bottomMargin = Ui.dp(this@SplashActivity, 14)
        })
        content.addView(TextView(this).apply {
            text = "در حال آماده‌سازی فضای کاری…"
            textSize = 12f
            setTextColor(0xFF88847A.toInt())
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))

        root.addView(content, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        root.addView(TextView(this).apply {
            text = "HOZORBAN  •  SECURE ATTENDANCE"
            textSize = 9f
            letterSpacing = 0.16f
            setTextColor(0xFF68645B.toInt())
            gravity = Gravity.CENTER
        }, FrameLayout.LayoutParams(-1, Ui.dp(this, 44), Gravity.BOTTOM))

        setContentView(root)
        ObjectAnimator.ofFloat(halo, "scaleX", 0.92f, 1.06f, 0.98f, 1f).apply {
            duration = 1800
            repeatCount = ObjectAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
        ObjectAnimator.ofFloat(halo, "scaleY", 0.92f, 1.06f, 0.98f, 1f).apply {
            duration = 1800
            repeatCount = ObjectAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
        ObjectAnimator.ofFloat(halo, "alpha", 0.82f, 1f).apply {
            duration = 1100
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.REVERSE
            start()
        }

        Handler(Looper.getMainLooper()).postDelayed({
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }, 1900)
    }
}
