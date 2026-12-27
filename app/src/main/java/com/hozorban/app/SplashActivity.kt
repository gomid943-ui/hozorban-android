package com.hozorban.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable

class SplashActivity : Activity() {
    private var animation: LottieAnimationView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(Ui.dp(this@SplashActivity, 28), Ui.dp(this@SplashActivity, 24),
                Ui.dp(this@SplashActivity, 28), Ui.dp(this@SplashActivity, 24))
            setBackgroundColor(Ui.BLACK)
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
        }

        animation = LottieAnimationView(this).apply {
            setAnimation(R.raw.hozorban_loading)
            repeatCount = LottieDrawable.INFINITE
            repeatMode = LottieDrawable.RESTART
            playAnimation()
        }
        root.addView(animation, LinearLayout.LayoutParams(Ui.dp(this, 250), Ui.dp(this, 250)))

        root.addView(TextView(this).apply {
            text = "شرکت برج ایمن رو اختر"
            textSize = 27f
            setTextColor(Ui.GOLD_BRIGHT)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@SplashActivity, 8), 0, 0)
        })

        root.addView(TextView(this).apply {
            text = "سامانه هوشمند حضور و تردد"
            textSize = 14f
            setTextColor(android.graphics.Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@SplashActivity, 7), 0, Ui.dp(this@SplashActivity, 20))
        })

        root.addView(TextView(this).apply {
            text = "در حال آماده‌سازی..."
            textSize = 12f
            setTextColor(Ui.GOLD)
            gravity = Gravity.CENTER
        })

        setContentView(root)
        Handler(Looper.getMainLooper()).postDelayed({
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }, 1900)
    }

    override fun onDestroy() {
        animation?.cancelAnimation()
        animation = null
        super.onDestroy()
    }
}
