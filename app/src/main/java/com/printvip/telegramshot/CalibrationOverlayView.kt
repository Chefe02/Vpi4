package com.printvip.telegramshot

import android.content.Context
import android.graphics.*
import android.os.Build
import android.util.AttributeSet
import android.view.*
import android.widget.Button
import android.widget.Toast

class CalibrationOverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val prefs = context.getSharedPreferences("cfg", Context.MODE_PRIVATE)
    private val screen = screenSize(context)
    private var topPct = prefs.getFloat("top", 0.23f)
    private var sizePct = prefs.getFloat("height", 0.09f)
    private var lastY = 0f
    private var resizing = false
    private val offset = IntArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(offset)
        val y = topPct * screen.y - offset[1]
        val b = y + sizePct * screen.y
        paint.style = Paint.Style.FILL
        paint.color = 0x3300E676
        canvas.drawRect(0f, y, width.toFloat(), b, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = Color.GREEN
        canvas.drawRect(2f, y, width - 2f, b, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(width / 2f, b, 28f, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                lastY = e.rawY
                // perto da borda inferior: ajusta a altura; senão: move
                resizing = e.rawY > (topPct + sizePct) * screen.y - 50
            }
            MotionEvent.ACTION_MOVE -> {
                val d = (e.rawY - lastY) / screen.y
                lastY = e.rawY
                if (resizing) sizePct = (sizePct + d).coerceIn(0.05f, 1f - topPct)
                else topPct = (topPct + d).coerceIn(0f, 1f - sizePct)
                invalidate()
            }
        }
        return true
    }

    private fun save() = prefs.edit().putFloat("top", topPct).putFloat("height", sizePct).apply()

    companion object {
        var visible = false
            private set

        @Suppress("DEPRECATION")
        fun screenSize(context: Context): Point {
            val p = Point()
            context.getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(p)
            return p
        }

        fun show(context: Context) {
            if (visible) return
            val app = context.applicationContext
            val wm = app.getSystemService(WindowManager::class.java)
            val themed = ContextThemeWrapper(app, android.R.style.Theme_Material)
            val root = LayoutInflater.from(themed).inflate(R.layout.overlay_calibration, null)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                screenSize(app).y,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            params.gravity = Gravity.TOP
            if (Build.VERSION.SDK_INT >= 30) {
                params.fitInsetsTypes = 0
                params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
            fun close() {
                wm.removeView(root)
                visible = false
            }
            root.findViewById<Button>(R.id.cancel).setOnClickListener { close() }
            root.findViewById<Button>(R.id.savePos).setOnClickListener {
                root.findViewById<CalibrationOverlayView>(R.id.area).save()
                Toast.makeText(app, "Posição salva", Toast.LENGTH_SHORT).show()
                close()
            }
            wm.addView(root, params)
            visible = true
        }
    }
}
