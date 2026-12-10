package com.printvip.telegramshot

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.*
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.abs

class FloatingCaptureService : Service() {
    companion object { var running = false }

    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newSingleThreadExecutor()
    private lateinit var wm: WindowManager
    private var bubble: View? = null
    private var projection: MediaProjection? = null
    private var virtual: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var busy = false
    private val timeout = Runnable { finishCapture(); toast("Falha na captura, tente de novo") }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        // O serviço precisa estar em primeiro plano ANTES de obter a MediaProjection
        val channel = NotificationChannel("shot", "Captura", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = Notification.Builder(this, "shot")
            .setContentTitle("TelegramShot ativo")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        projection = getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(intent.getIntExtra("code", 0), data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = stopSelf()
        }, main)
        val size = CalibrationOverlayView.screenSize(this)
        // Criado uma única vez (exigência do Android 14+); a surface entra só na hora do print
        virtual = projection?.createVirtualDisplay(
            "shot", size.x, size.y, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, main
        )
        wm = getSystemService(WindowManager::class.java)
        addBubble()
        running = true
        return START_NOT_STICKY
    }

    private fun addBubble() {
        val view = LayoutInflater.from(this).inflate(R.layout.floating_button, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = 20
        params.y = CalibrationOverlayView.screenSize(this).y / 2

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragged = false
        var held = false
        val longPress = Runnable { held = true; CalibrationOverlayView.show(this) }

        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = params.x; startY = params.y
                    dragged = false; held = false
                    main.postDelayed(longPress, 600)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) dragged = true
                    if (dragged) {
                        main.removeCallbacks(longPress)
                        params.x = startX + dx.toInt()
                        params.y = startY + dy.toInt()
                        wm.updateViewLayout(view, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (!dragged && !held) capture()
                }
                MotionEvent.ACTION_CANCEL -> main.removeCallbacks(longPress)
            }
            true
        }
        wm.addView(view, params)
        bubble = view
    }

    private fun capture() {
        if (busy || CalibrationOverlayView.visible) return
        busy = true
        bubble?.visibility = View.INVISIBLE
        main.postDelayed({
            val vd = virtual ?: return@postDelayed
            val s = CalibrationOverlayView.screenSize(this)
            vd.resize(s.x, s.y, resources.displayMetrics.densityDpi)
            val r = ImageReader.newInstance(s.x, s.y, PixelFormat.RGBA_8888, 2)
            reader = r
            r.setOnImageAvailableListener({ source ->
                if (source !== reader) return@setOnImageAvailableListener
                val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
                val crop = image.use { crop(it) }
                finishCapture()
                send(crop)
            }, main)
            vd.surface = r.surface
            main.postDelayed(timeout, 3000)
        }, 200)
    }

    private fun finishCapture() {
        main.removeCallbacks(timeout)
        virtual?.surface = null
        reader?.close()
        reader = null
        bubble?.visibility = View.VISIBLE
        busy = false
    }

    private fun crop(image: Image): Bitmap {
        val plane = image.planes[0]
        val full = Bitmap.createBitmap(
            plane.rowStride / plane.pixelStride, image.height, Bitmap.Config.ARGB_8888
        )
        full.copyPixelsFromBuffer(plane.buffer)
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val y = (prefs.getFloat("top", 0.23f) * image.height).toInt().coerceIn(0, image.height - 1)
        val h = (prefs.getFloat("height", 0.09f) * image.height).toInt().coerceIn(1, image.height - y)
        return Bitmap.createBitmap(full, 0, y, image.width, h)
    }

    private fun send(bitmap: Bitmap) {
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val token = prefs.getString("token", "").orEmpty()
        val chat = prefs.getString("chat", "").orEmpty()
        network.execute {
            val message = try {
                val png = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, png)
                val boundary = "shot${System.currentTimeMillis()}"
                val c = URL("https://api.telegram.org/bot$token/sendPhoto")
                    .openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.connectTimeout = 15000
                c.readTimeout = 30000
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                c.outputStream.use { out ->
                    out.write(("--$boundary\r\nContent-Disposition: form-data; name=\"chat_id\"\r\n\r\n" +
                        "$chat\r\n--$boundary\r\nContent-Disposition: form-data; name=\"photo\"; " +
                        "filename=\"print.png\"\r\nContent-Type: image/png\r\n\r\n").toByteArray())
                    out.write(png.toByteArray())
                    out.write("\r\n--$boundary--\r\n".toByteArray())
                }
                val code = c.responseCode
                c.disconnect()
                if (code == 200) "Print enviado ao bot!" else "Erro do Telegram: $code"
            } catch (e: Exception) {
                "Falha no envio: verifique a internet"
            }
            main.post { toast(message) }
        }
    }

    private fun toast(s: String) = Toast.makeText(applicationContext, s, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        bubble?.let { wm.removeView(it) }
        virtual?.release()
        reader?.close()
        projection?.stop()
        network.shutdown()
        super.onDestroy()
    }
}
