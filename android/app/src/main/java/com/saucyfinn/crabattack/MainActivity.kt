package com.saucyfinn.crabattack

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.content.Intent
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.google.ar.core.ArCoreApk
import com.saucyfinn.crabattack.ar.CrabArActivity

/** Shows the bundled web game full-screen. The page handles its own touch input, sound and saved progress. */
class MainActivity : Activity() {
    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this).apply {
            setBackgroundColor(Color.rgb(16, 44, 56))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true // localStorage keeps the best score, stars and mute setting
            settings.mediaPlaybackRequiresUserGesture = false
            overScrollMode = View.OVER_SCROLL_NEVER
            // Keep long-press menus and text selection from interrupting towel swipes.
            isLongClickable = false
            setOnLongClickListener { true }
        }
        // Keep the HUD clear of camera cutouts; Android 15 draws apps edge-to-edge.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            webView.setOnApplyWindowInsetsListener { view, insets ->
                val cutout = insets.getInsets(WindowInsets.Type.displayCutout())
                view.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom)
                insets
            }
        }
        // Crab Attack AR: the start screen shows "Play in AR" when this phone can run ARCore, and opens it here.
        webView.addJavascriptInterface(ArBridge(), "crabARNative")
        // Full game, like the iPhone app: the page plays every round when window.crabFullGame is set. Only the web
        // version stops after round 1. Added before the page loads, so it's there when the game starts.
        webView.addJavascriptInterface(FullGame(), "crabFullGame")
        setContentView(webView)
        hideSystemBars()
        webView.loadUrl("file:///android_asset/index.html")
    }

    /** Marks the app as the full game (see index.html's fullGame()); it has nothing to call. */
    private class FullGame {
        @JavascriptInterface
        override fun toString() = "full"
    }

    private inner class ArBridge {
        @JavascriptInterface
        fun available(): Boolean = try {
            val a = ArCoreApk.getInstance().checkAvailability(this@MainActivity)
            a.isSupported || a.isTransient
        } catch (_: Exception) { false }

        @JavascriptInterface
        fun start() = startWith(1, 0)

        /** Opens the AR game with the difficulty and towel picked on the start screen (indexes into its modes and towels). */
        @JavascriptInterface
        fun startWith(mode: Int, towel: Int) {
            runOnUiThread {
                startActivity(Intent(this@MainActivity, CrabArActivity::class.java)
                    .putExtra(CrabArActivity.EXTRA_MODE, mode).putExtra(CrabArActivity.EXTRA_TOWEL, towel))
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }
}
