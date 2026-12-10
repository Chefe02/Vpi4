package com.printvip.telegramshot

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.Toast

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("cfg", MODE_PRIVATE) }
    private lateinit var token: EditText
    private lateinit var chat: EditText
    private lateinit var toggle: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        token = findViewById(R.id.token)
        chat = findViewById(R.id.chat)
        toggle = findViewById(R.id.toggle)
        token.setText(prefs.getString("token", ""))
        chat.setText(prefs.getString("chat", ""))
        findViewById<Button>(R.id.save).setOnClickListener { save(); toast("Salvo") }
        toggle.setOnClickListener {
            if (FloatingCaptureService.running) {
                stopService(Intent(this, FloatingCaptureService::class.java))
                toggle.text = "Ativar botão flutuante"
            } else activate()
        }
        findViewById<Button>(R.id.calibrate).setOnClickListener {
            if (canOverlay()) {
                CalibrationOverlayView.show(this)
                moveTaskToBack(true)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
    }

    override fun onResume() {
        super.onResume()
        toggle.text = if (FloatingCaptureService.running) "Desativar botão flutuante"
        else "Ativar botão flutuante"
    }

    private fun save() = prefs.edit()
        .putString("token", token.text.toString().trim())
        .putString("chat", chat.text.toString().trim())
        .apply()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun canOverlay(): Boolean {
        if (Settings.canDrawOverlays(this)) return true
        toast("Permita a sobreposição e toque novamente")
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        return false
    }

    private fun activate() {
        save()
        if (token.text.isBlank() || chat.text.isBlank()) return toast("Preencha token e Chat ID")
        if (!canOverlay()) return
        val manager = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else manager.createScreenCaptureIntent()
        startActivityForResult(intent, 1)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1 || resultCode != RESULT_OK || data == null) return
        startForegroundService(
            Intent(this, FloatingCaptureService::class.java)
                .putExtra("code", resultCode)
                .putExtra("data", data)
        )
        moveTaskToBack(true)
    }
}
