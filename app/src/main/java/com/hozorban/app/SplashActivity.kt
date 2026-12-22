package com.hozorban.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.animation.AlphaAnimation
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.graphics.PorterDuff

class SplashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BLACK)
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            startAnimation(AlphaAnimation(0f, 1f).apply { duration = 900; fillAfter = true })
        }
        root.addView(logo, FrameLayout.LayoutParams(-1, -1).apply {
            val m = Ui.dp(this@SplashActivity, 40); setMargins(m, m * 2, m, m * 2)
        })
        val bar = ProgressBar(this).apply { indeterminateDrawable.setColorFilter(Ui.GOLD, PorterDuff.Mode.SRC_IN) }
        root.addView(bar, FrameLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = Ui.dp(this@SplashActivity, 48)
        })
        setContentView(root)
        Handler(Looper.getMainLooper()).postDelayed({
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }, 1600)
    }
}
