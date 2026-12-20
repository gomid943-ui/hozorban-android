package com.hozorban.app

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

class SplashActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = Color.rgb(8, 8, 8)
        window.navigationBarColor = Color.rgb(8, 8, 8)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(8, 8, 8))
        }

        // Soft golden aura behind the real app icon.
        val aura = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = Ui.dp(this@SplashActivity, 250).toFloat()
                colors = intArrayOf(0x55FFD34D, 0x22D99A16, 0x00080808)
            }
        }
        root.addView(aura, FrameLayout.LayoutParams(
            Ui.dp(this, 360), Ui.dp(this, 360), Gravity.CENTER
        ))

        // Orbiting outline gives motion while leaving the original logo untouched.
        val orbit = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(Ui.dp(this@SplashActivity, 1), 0x66FFD34D)
            }
            alpha = 0.75f
        }
        root.addView(orbit, FrameLayout.LayoutParams(
            Ui.dp(this, 340), Ui.dp(this, 340), Gravity.CENTER
        ))

        val orbitInner = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(Ui.dp(this@SplashActivity, 1), 0x33FFD34D)
            }
            alpha = 0.55f
        }
        root.addView(orbitInner, FrameLayout.LayoutParams(
            Ui.dp(this, 300), Ui.dp(this, 300), Gravity.CENTER
        ))

        // Use the existing launcher artwork; do not redraw or replace the app icon.
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            setPadding(Ui.dp(this@SplashActivity, 8), Ui.dp(this@SplashActivity, 8),
                Ui.dp(this@SplashActivity, 8), Ui.dp(this@SplashActivity, 8))
            elevation = Ui.dp(this@SplashActivity, 18).toFloat()
        }
        root.addView(logo, FrameLayout.LayoutParams(
            Ui.dp(this, 330), Ui.dp(this, 330), Gravity.CENTER
        ))

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(Ui.dp(this@SplashActivity, 28), 0,
                Ui.dp(this@SplashActivity, 28), Ui.dp(this@SplashActivity, 28))
        }
        footer.addView(TextView(this).apply {
            text = "حضوربان"
            textSize = 23f
            setTextColor(0xFFFFD34D.toInt())
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))

        footer.addView(TextView(this).apply {
            text = "مدیریت هوشمند حضور و تردد"
            textSize = 12f
            setTextColor(0xFFB8B4A8.toInt())
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@SplashActivity, 5), 0, Ui.dp(this@SplashActivity, 17))
        }, LinearLayout.LayoutParams(-1, -2))

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFFFFD34D.toInt())
        }
        footer.addView(progress, LinearLayout.LayoutParams(
            Ui.dp(this, 132), Ui.dp(this, 3)
        ).apply { gravity = Gravity.CENTER })

        root.addView(footer, FrameLayout.LayoutParams(
            -1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ))

        setContentView(root)

        val pulse = ObjectAnimator.ofFloat(logo, View.SCALE_X, 0.91f, 1.035f, 0.98f, 1f).apply {
            duration = 2100
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val pulseY = ObjectAnimator.ofFloat(logo, View.SCALE_Y, 0.91f, 1.035f, 0.98f, 1f).apply {
            duration = 2100
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val auraPulse = ObjectAnimator.ofFloat(aura, View.ALPHA, 0.45f, 1f, 0.65f).apply {
            duration = 1800
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val orbitSpin = ObjectAnimator.ofFloat(orbit, View.ROTATION, 0f, 360f).apply {
            duration = 9000
            repeatCount = ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
        }
        val innerSpin = ObjectAnimator.ofFloat(orbitInner, View.ROTATION, 360f, 0f).apply {
            duration = 12000
            repeatCount = ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
        }
        pulse.start()
        pulseY.start()
        auraPulse.start()
        orbitSpin.start()
        innerSpin.start()

        handler.postDelayed({
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }, 2400)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
