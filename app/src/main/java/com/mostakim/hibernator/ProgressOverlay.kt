package com.mostakim.hibernator

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay
import java.util.Locale

private const val GROUND = 0xFF101A16.toInt()
private const val LINE = 0xFF2B3A33.toInt()
private const val INK = 0xFFEEF5EF.toInt()
private const val MUTED = 0xFFA3B5A9.toInt()
private const val MINT = 0xFFA9E5B4.toInt()

/** The app's words are English, so its numbers should be too, whatever the phone's language. */
fun Context.inEnglish(): Context =
    createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.ENGLISH) })

/**
 * Covers the app info pages while they are worked through. An accessibility overlay needs no extra
 * permission, never takes the focus from the page below, and goes away with the service.
 */
class ProgressOverlay(private val service: AccessibilityService, private val total: Int, onStop: () -> Unit) {
    private val words = service.inEnglish()
    private val windows = service.getSystemService(WindowManager::class.java)
    private val ring = RingView(service)
    private val title = text(24f, INK, bold = true)
    private val count = text(16f, MUTED)
    private val stop = Button(service).apply {
        text = words.getString(R.string.stop)
        isAllCaps = false
        setTextColor(INK)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.DEFAULT_BOLD
        stateListAnimator = null
        background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat()
            setStroke(dp(2), MUTED)
        }
        setOnClickListener {
            isEnabled = false
            text = words.getString(R.string.stopping)
            onStop()
        }
    }
    private val root = object : FrameLayout(service) {
        override fun onConfigurationChanged(newConfig: Configuration?) {
            super.onConfigurationChanged(newConfig)
            if (shown) resize() // The phone was turned.
        }
    }.apply {
        setBackgroundColor(GROUND)
        isClickable = true // Keeps stray touches off the pages below.
        val column = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(32), 0, dp(32), 0)
            addView(ring, LinearLayout.LayoutParams(dp(232), dp(232)))
            addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(32) })
            addView(count, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
            addView(stop, LinearLayout.LayoutParams(dp(168), dp(56)).apply { topMargin = dp(40) })
        }
        addView(column, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
    }
    private var shown = false

    private val params = displaySize().let { size ->
        WindowManager.LayoutParams(
            size.x, size.y,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        )
    }.apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 30) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        } else if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /** The whole display. MATCH_PARENT leaves the navigation bar uncovered on some phones. */
    private fun displaySize(): Point = if (Build.VERSION.SDK_INT >= 30) {
        windows.maximumWindowMetrics.bounds.let { Point(it.width(), it.height()) }
    } else {
        @Suppress("DEPRECATION")
        Point().also { windows.defaultDisplay.getRealSize(it) }
    }

    private fun resize() {
        val size = displaySize()
        params.width = size.x
        params.height = size.y
        try {
            windows.updateViewLayout(root, params)
        } catch (e: RuntimeException) {
            // Already gone with the service.
        }
    }

    fun show() {
        try {
            windows.addView(root, params)
            shown = true
        } catch (e: RuntimeException) {
            // The run goes on without it.
        }
    }

    /** [index] counts from zero. */
    fun working(index: Int, pkg: String, label: String) {
        title.text = label
        count.text = words.getString(R.string.overlay_count, index + 1, total)
        ring.icon = try {
            service.packageManager.getApplicationIcon(pkg).toBitmap(dp(84), dp(84))
        } catch (e: Exception) {
            null
        }
    }

    fun done(count: Int) = ring.moveTo(count.toFloat() / total)

    /** The result for a moment, long enough for the page below to change to the next screen. */
    suspend fun finish(stopped: Int) {
        if (!shown) return
        ring.icon = ContextCompat.getDrawable(service, R.drawable.ic_moon)?.mutate()
            ?.apply { setTint(MINT) }?.toBitmap(dp(84), dp(84))
        title.text = words.resources.getQuantityString(R.plurals.hibernated_n, stopped, stopped)
        count.text = ""
        stop.visibility = View.INVISIBLE
        delay(700)
        root.animate().alpha(0f).setDuration(180).start()
        delay(200)
    }

    fun remove() {
        if (!shown) return
        shown = false
        ring.rest()
        try {
            windows.removeViewImmediate(root)
        } catch (e: RuntimeException) {
            // Already gone with the service.
        }
    }

    private fun dp(value: Int) = (value * service.resources.displayMetrics.density).toInt()

    private fun text(size: Float, color: Int, bold: Boolean = false) = TextView(service).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }
}

/** A progress ring around the app's icon, with sleepy letters rising from it. */
private class RingView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 10 * density
        strokeCap = Paint.Cap.ROUND
    }
    private val letter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MINT
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
    private val box = RectF()
    private var fraction = 0f
    private var phase = 0.55f
    private var move: ValueAnimator? = null
    private var drift: ValueAnimator? = null

    var icon: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Stays still when the user has turned animations off.
        if (!ValueAnimator.areAnimatorsEnabled()) return
        drift = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2_600
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        rest()
        super.onDetachedFromWindow()
    }

    fun rest() {
        move?.cancel()
        drift?.cancel()
    }

    fun moveTo(target: Float) {
        move?.cancel()
        move = ValueAnimator.ofFloat(fraction, target.coerceIn(0f, 1f)).apply {
            duration = 280
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                fraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val inset = line.strokeWidth / 2 + density
        box.set(inset, inset, width - inset, height - inset)
        line.color = LINE
        canvas.drawOval(box, line)
        if (fraction > 0f) {
            line.color = MINT
            canvas.drawArc(box, -90f, 360f * fraction, false, line)
        }
        val centerX = width / 2f
        val centerY = height / 2f + 8 * density
        icon?.let { canvas.drawBitmap(it, centerX - it.width / 2f, centerY - it.height / 2f, picture) }
        // Three letters, one third of the way apart, rising from the icon's corner as they fade.
        for (i in 0..2) {
            val at = (phase + i / 3f) % 1f
            letter.textSize = (13 + 11 * at) * density
            letter.alpha = (255 * minOf(1f, at * 5f, (1f - at) * 2.5f)).toInt().coerceIn(0, 255)
            canvas.drawText("z", centerX + (38 + 24 * at) * density, centerY - (36 + 34 * at) * density, letter)
        }
    }
}
