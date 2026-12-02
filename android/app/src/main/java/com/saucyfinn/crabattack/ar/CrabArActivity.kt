package com.saucyfinn.crabattack.ar

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.ar.core.ArCoreApk
import com.google.ar.core.exceptions.UnavailableException
import com.saucyfinn.crabattack.ar.scene.SceneRenderer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Crab Attack AR: the camera view with the game in it, and the on-screen display. Opened from the beach game. */
class CrabArActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("crabAR", MODE_PRIVATE) }
    private lateinit var game: CrabGame
    private lateinit var host: CrabArHost
    private lateinit var surface: GLSurfaceView
    private lateinit var trail: TrailView
    private lateinit var edges: EdgeView
    private var installRequested = false

    // Display
    private lateinit var roundText: TextView
    private lateinit var heartsText: TextView
    private lateinit var scoreText: TextView
    private lateinit var messageText: TextView
    private lateinit var hintText: TextView
    private lateinit var placeButton: Button
    private lateinit var pauseCard: LinearLayout
    private var pausedShown = false
    private lateinit var ammoButton: Button
    private lateinit var moveButton: Button
    private lateinit var card: LinearLayout
    private lateinit var cardTitle: TextView
    private lateinit var crackerView: CrackerView
    private lateinit var wonText: TextView
    private lateinit var trayBox: LinearLayout
    private lateinit var trayLabel: TextView
    private lateinit var trayRow: LinearLayout
    private var trayShown: List<ArPrize> = emptyList()
    private var trayPlacing: ArPrize? = null
    private lateinit var cardDetail: TextView
    private lateinit var cardPrimary: Button
    private lateinit var cardSecondary: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // The difficulty and towel picked on the beach game's start screen.
        val mode = ArMode.entries.getOrElse(intent.getIntExtra(EXTRA_MODE, 1)) { ArMode.BEACH_SPORTS }
        val towel = ArTowel.entries.getOrElse(intent.getIntExtra(EXTRA_TOWEL, 0)) { ArTowel.BEACH }
        game = CrabGame(object : CrabGame.Store {
            override fun getInt(key: String) = prefs.getInt(key, 0)
            override fun putInt(key: String, value: Int) { prefs.edit().putInt(key, value).apply() }
        }, mode, towel)
        game.density = resources.displayMetrics.density
        host = CrabArHost(this, game)
        game.surface = host
        game.onHud = { hud -> runOnUiThread { show(hud) } }
        game.onWarn = { runOnUiThread { surface.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) } }
        setContentView(buildViews())
        hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
            return
        }
        if (host.session == null) {
            try {
                when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                    ArCoreApk.InstallStatus.INSTALL_REQUESTED -> { installRequested = true; return }
                    ArCoreApk.InstallStatus.INSTALLED -> {}
                }
            } catch (e: UnavailableException) {
                Toast.makeText(this, "AR isn't available on this phone.", Toast.LENGTH_LONG).show()
                finish(); return
            }
            if (!host.create()) {
                Toast.makeText(this, "Couldn't start AR.", Toast.LENGTH_LONG).show()
                finish(); return
            }
        }
        host.onResume()
        surface.onResume()
    }

    override fun onPause() {
        super.onPause()
        if (::surface.isInitialized) surface.onPause()
        host.onPause()
    }

    override fun onDestroy() {
        host.onDestroy()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Crab Attack AR needs the camera to put crabs in your room.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // MARK: Views

    private fun dp(v: Number) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun label(size: Float, bold: Boolean = true) = TextView(this).apply {
        setTextColor(CREAM)
        textSize = size
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(6f, 0f, 2f, Color.argb(200, 0, 0, 0))
    }

    private fun pill(text: String, primary: Boolean = false, onTap: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) SEA else CREAM)
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(if (primary) CORAL else Color.argb(200, 16, 44, 56))
            setStroke(dp(1), Color.argb(160, 115, 185, 174))
        }
        setPadding(dp(18), dp(8), dp(18), dp(8))
        minHeight = dp(44)
        stateListAnimator = null
        setOnClickListener { onTap() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildViews(): View {
        val root = FrameLayout(this)
        surface = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            preserveEGLContextOnPause = true
            val renderer = SceneRenderer()
            setRenderer(object : GLSurfaceView.Renderer {
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                    renderer.onSurfaceCreated()
                    host.onSurfaceCreated()
                }
                override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
                    GLES30.glViewport(0, 0, width, height)
                    game.scene.viewWidth = width; game.scene.viewHeight = height
                    host.onSurfaceChanged(width, height)
                }
                override fun onDrawFrame(gl: GL10?) {
                    val drewCamera = host.beforeFrame(renderer)
                    game.frame()
                    if (drewCamera) GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT) else renderer.drawBackground(game.scene)
                    renderer.draw(game.scene)
                }
            })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setOnTouchListener { _, e ->
                val x = e.x; val y = e.y; val at = e.eventTime / 1000.0
                trail.touch(e.actionMasked, x, y, e.eventTime)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> game.send { touchBegan(x, y, at) }
                    MotionEvent.ACTION_MOVE -> game.send { touchMoved(x, y, at) }
                    MotionEvent.ACTION_UP -> game.send { touchEnded(x, y, at) }
                    MotionEvent.ACTION_CANCEL -> game.send { touchCancelled() }
                }
                true
            }
        }
        root.addView(surface)
        trail = TrailView()
        root.addView(trail, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        edges = EdgeView()
        root.addView(edges, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val overlay = FrameLayout(this)
        overlay.fitsSystemWindows = true
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(16), dp(8))
        }
        top.addView(pill("Ⅱ") { game.send { pausePressed() }; showPause(true) })
        roundText = label(15f).apply { setPadding(dp(12), 0, dp(8), 0) }
        top.addView(roundText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heartsText = label(18f).apply { setPadding(0, 0, dp(12), 0) }
        top.addView(heartsText)
        scoreText = label(22f)
        top.addView(scoreText)
        overlay.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        messageText = label(22f).apply { gravity = Gravity.CENTER; setPadding(dp(24), dp(84), dp(24), 0) }
        overlay.addView(messageText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(20))
        }
        hintText = label(14f, bold = false).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(10)) }
        bottom.addView(hintText)

        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.argb(225, 22, 60, 70)) }
            isClickable = true   // so taps on the card don't throw
        }
        cardTitle = label(22f).apply { gravity = Gravity.CENTER; setTextColor(CORAL) }
        cardDetail = label(15f, bold = false).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(14)) }
        cardPrimary = pill("", primary = true) { game.send { primaryPressed() } }
        cardSecondary = pill("") { game.send { secondaryPressed() } }
        crackerView = CrackerView { game.send { pullCracker() } }
        wonText = TextView(this).apply { textSize = 56f; gravity = Gravity.CENTER }
        card.addView(crackerView, LinearLayout.LayoutParams(dp(220), dp(80)))
        card.addView(wonText)
        card.addView(cardTitle); card.addView(cardDetail); card.addView(cardPrimary)
        card.addView(cardSecondary, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        // Prizes won and not yet on the floor: tap one, then tap the floor where it should go.
        trayBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(Color.argb(160, 16, 44, 56)) }
            visibility = View.GONE
        }
        trayLabel = label(12f).apply { gravity = Gravity.CENTER }
        trayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        trayBox.addView(trayLabel)
        trayBox.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(trayRow) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        bottom.addView(trayBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        bottom.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })

        pauseCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.argb(235, 22, 60, 70)) }
            isClickable = true
            visibility = View.GONE
            val lp = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) } }
            addView(label(22f).apply { text = "Paused"; setTextColor(CORAL) })
            addView(pill("Resume", primary = true) { game.send { resumePressed() }; showPause(false) }, lp())
            addView(pill("🏠 Home page") { finish() }, lp())
            addView(pill("Start over") { game.send { restartPressed() }; showPause(false) }, lp())
        }
        bottom.addView(pauseCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
        placeButton = pill("🏰 Build here", primary = true) { game.send { placePressed() } }
        bottom.addView(placeButton)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        moveButton = pill("🏰 Move") { game.send { movePressed() } }
        row.addView(moveButton)
        bottom.addView(row)
        overlay.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        // In the corner, so the middle of the screen, where flicks and swipes start, is free.
        ammoButton = pill("🩴") { game.send { nextAmmo() } }.apply { textSize = 30f; minWidth = dp(76); minHeight = dp(76) }
        overlay.addView(ammoButton, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END).apply { marginEnd = dp(16); bottomMargin = dp(20) })
        return root
    }

    private fun show(h: Hud) {
        val placing = h.phase == CrabGame.Phase.PLACING
        roundText.text = if (placing) "Crab Attack AR" else "Round ${h.round} · ${h.roundName}" +
            (if (h.phase == CrabGame.Phase.PLAYING) "  🦀 ${h.crabsLeft}" else "")
        heartsText.text = if (placing) "" else "❤️".repeat(h.hearts.coerceAtLeast(0)) + "🤍".repeat((CrabRules.hearts - h.hearts).coerceAtLeast(0))
        scoreText.text = if (placing) (if (h.best > 0) "Best ${h.best}" else "") else "${h.score}"
        messageText.text = h.message
        hintText.text = h.hint
        hintText.visibility = if (h.hint.isEmpty()) View.GONE else View.VISIBLE
        placeButton.visibility = if (placing && h.canPlace) View.VISIBLE else View.GONE
        card.visibility = if (h.title.isEmpty() || pausedShown) View.GONE else View.VISIBLE
        cardTitle.text = h.title
        crackerView.visibility = if (h.cracker) View.VISIBLE else View.GONE
        wonText.text = h.won
        wonText.visibility = if (h.won.isEmpty()) View.GONE else View.VISIBLE
        showTray(h)
        cardDetail.text = h.detail
        cardPrimary.text = h.primary
        cardSecondary.text = h.secondary
        cardSecondary.visibility = if (h.secondary.isEmpty()) View.GONE else View.VISIBLE
        val playing = h.phase == CrabGame.Phase.PLAYING
        trail.showing = playing
        ammoButton.visibility = if (playing) View.VISIBLE else View.GONE
        ammoButton.text = h.ammo.emoji
        ammoButton.alpha = 0.4f + 0.6f * h.ammoReady
        ammoButton.isEnabled = h.canSwitchAmmo
        edges.arrows = h.arrows
        edges.invalidate()
        moveButton.visibility = if (h.phase == CrabGame.Phase.READY) View.VISIBLE else View.GONE
    }

    /** The towel's swish: a short trail behind the finger while playing. Doesn't take touches. */
    private inner class TrailView : View(this@CrabArActivity) {
        var showing = false
        private val points = ArrayList<Triple<Float, Float, Long>>()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 255, 189, 132); style = Paint.Style.STROKE
            strokeWidth = dp(14).toFloat(); strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        fun touch(action: Int, x: Float, y: Float, time: Long) {
            when (action) {
                MotionEvent.ACTION_DOWN -> { points.clear(); points.add(Triple(x, y, time)) }
                MotionEvent.ACTION_MOVE -> points.add(Triple(x, y, time))
                else -> points.clear()
            }
            points.removeAll { time - it.third > 150 }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            if (!showing || points.size < 2) return
            path.reset()
            path.moveTo(points[0].first, points[0].second)
            for (p in points.drop(1)) path.lineTo(p.first, p.second)
            canvas.drawPath(path, paint)
        }
    }

    /** Markers at the screen's edge for crabs you can't see, pointing the way to turn. Doesn't take touches. */
    private inner class EdgeView : View(this@CrabArActivity) {
        var arrows: List<EdgeArrow> = emptyList()
        private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(215, 16, 44, 56) }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CORAL; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat() }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CORAL }
        private val emoji = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(24).toFloat(); textAlign = Paint.Align.CENTER }
        private val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = SEA; textSize = dp(12).toFloat(); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
        }
        private val tri = Path()

        override fun onDraw(canvas: Canvas) {
            val r = dp(23).toFloat()
            for (a in arrows) {
                canvas.save()
                canvas.translate(a.x, a.y)
                canvas.save()
                canvas.rotate(Math.toDegrees(a.angle.toDouble()).toFloat())
                tri.reset()
                tri.moveTo(r + dp(16), 0f); tri.lineTo(r + dp(4), -dp(9).toFloat()); tri.lineTo(r + dp(4), dp(9).toFloat()); tri.close()
                canvas.drawPath(tri, fill)
                canvas.restore()
                canvas.drawCircle(0f, 0f, r, disc)
                canvas.drawCircle(0f, 0f, r, ring)
                canvas.drawText(if (a.king) "👑" else "🦀", 0f, dp(8).toFloat(), emoji)
                if (a.count > 1) {
                    canvas.drawCircle(dp(17).toFloat(), -dp(17).toFloat(), dp(10).toFloat(), fill)
                    canvas.drawText("${a.count}", dp(17).toFloat(), -dp(13).toFloat(), badge)
                }
                canvas.restore()
            }
        }
    }

    private fun showTray(h: Hud) {
        trayBox.visibility = if (h.tray.isEmpty() || pausedShown) View.GONE else View.VISIBLE
        trayLabel.text = h.placing?.let { "Tap the floor for the ${it.name.lowercase()}" } ?: "Your prizes: tap one, then tap the floor"
        if (h.tray == trayShown && h.placing == trayPlacing) return
        trayShown = h.tray; trayPlacing = h.placing
        trayRow.removeAllViews()
        var chosen = false
        h.tray.forEachIndexed { i, p ->
            val on = !chosen && p == h.placing
            if (on) chosen = true
            trayRow.addView(Button(this).apply {
                text = p.emoji
                textSize = 26f
                contentDescription = p.name
                stateListAnimator = null
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (on) Color.argb(130, 255, 189, 132) else Color.argb(205, 16, 44, 56))
                    setStroke(dp(2), if (on) CORAL else Color.argb(50, 255, 255, 255))
                }
                setOnClickListener { game.send { selectPrize(i) } }
            }, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginEnd = dp(8) })
        }
    }

    /** A Christmas cracker to pull: drag across it (or tap Pull! below) and it bangs open. */
    private inner class CrackerView(val onPull: () -> Unit) : View(this@CrabArActivity) {
        private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(216, 40, 47) }
        private val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(201, 162, 39) }
        private val band = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(246, 211, 106) }
        private val green = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(47, 125, 74) }
        private val tri = Path()
        private var startX = 0f
        private var stretch = 0f
        private var pulled = false

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            val bw = dp(42) + stretch / 2; val bh = dp(22).toFloat(); val ew = dp(34).toFloat()
            canvas.drawRoundRect(cx - bw, cy - bh, cx + bw, cy + bh, dp(6).toFloat(), dp(6).toFloat(), red)
            for (side in listOf(-1f, 1f)) {
                val x0 = cx + side * bw
                tri.reset(); tri.moveTo(x0, cy); tri.lineTo(x0 + side * ew, cy - bh - dp(2)); tri.lineTo(x0 + side * ew, cy + bh + dp(2)); tri.close()
                canvas.drawPath(tri, gold)
                canvas.drawRect(x0 - side * dp(7) - dp(3.5f), cy - bh - dp(2), x0 - side * dp(7) + dp(3.5f), cy + bh + dp(2), band)
            }
            canvas.drawCircle(cx, cy, dp(9).toFloat(), green)
            canvas.drawCircle(cx, cy, dp(4).toFloat(), band)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX = e.x; pulled = false; parent.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_MOVE -> {
                    stretch = kotlin.math.min(kotlin.math.abs(e.x - startX), dp(80).toFloat())
                    if (!pulled && kotlin.math.abs(e.x - startX) > dp(70)) { pulled = true; onPull() }
                    invalidate()
                }
                else -> { stretch = 0f; invalidate() }
            }
            return true
        }
    }

    private fun showPause(on: Boolean) {
        pausedShown = on
        pauseCard.visibility = if (on) View.VISIBLE else View.GONE
        if (on) card.visibility = View.GONE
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
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        }
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_TOWEL = "towel"
        private val SEA = Color.rgb(16, 44, 56)
        private val CREAM = Color.rgb(255, 245, 217)
        private val CORAL = Color.rgb(255, 189, 132)
    }
}
