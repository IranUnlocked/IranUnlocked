package com.iranunlocked.vpn.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.iranunlocked.vpn.R

/** Minimal QR scanner built on the framework camera API (no extra libraries). */
@Suppress("DEPRECATION")
class ScanActivity : Activity(), SurfaceHolder.Callback {

    private var camera: android.hardware.Camera? = null
    private lateinit var surface: SurfaceView
    private var surfaceReady = false
    private var worker: HandlerThread? = null
    private var workerHandler: Handler? = null
    @Volatile private var decoding = false
    @Volatile private var done = false
    private var previewW = 0
    private var previewH = 0

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        surface = SurfaceView(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))

        val side = (resources.displayMetrics.widthPixels * 0.7).toInt()
        val frame = View(this)
        frame.setBackgroundResource(R.drawable.scan_frame)
        root.addView(frame, FrameLayout.LayoutParams(side, side, Gravity.CENTER))

        val hint = TextView(this)
        hint.setText(R.string.scan_hint)
        hint.setTextColor(0xFFFFFFFF.toInt())
        hint.textSize = 15f
        hint.setShadowLayer(4f, 0f, 0f, 0xFF000000.toInt())
        val lp = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = (64 * resources.displayMetrics.density).toInt()
        root.addView(hint, lp)

        setContentView(root)
        surface.holder.addCallback(this)
    }

    override fun onResume() {
        super.onResume()
        worker = HandlerThread("qr").also { it.start(); workerHandler = Handler(it.looper) }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        } else if (surfaceReady) {
            openCamera()
        }
    }

    override fun onPause() {
        releaseCamera()
        worker?.quitSafely()
        worker = null
        workerHandler = null
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (surfaceReady) openCamera()
        } else {
            Toast.makeText(this, R.string.camera_permission, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) openCamera()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        releaseCamera()
    }

    private fun openCamera() {
        if (camera != null) return
        try {
            val cam = android.hardware.Camera.open() ?: android.hardware.Camera.open(0)
            val params = cam.parameters
            val best = params.supportedPreviewSizes
                .filter { it.width <= 1920 }
                .minByOrNull { Math.abs(it.width * it.height - 1280 * 720) }
            if (best != null) params.setPreviewSize(best.width, best.height)
            val modes = params.supportedFocusModes
            when {
                modes.contains(android.hardware.Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE) ->
                    params.focusMode = android.hardware.Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
                modes.contains(android.hardware.Camera.Parameters.FOCUS_MODE_AUTO) ->
                    params.focusMode = android.hardware.Camera.Parameters.FOCUS_MODE_AUTO
            }
            cam.parameters = params
            cam.parameters.previewSize.let { previewW = it.width; previewH = it.height }
            cam.setDisplayOrientation(90)
            cam.setPreviewDisplay(surface.holder)
            cam.setPreviewCallback { data, c -> onFrame(data, c) }
            cam.startPreview()
            camera = cam
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "camera error", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun onFrame(data: ByteArray?, @Suppress("UNUSED_PARAMETER") cam: android.hardware.Camera?) {
        if (data == null || decoding || done) return
        val w = previewW
        val h = previewH
        if (w == 0 || h == 0 || data.size < w * h) return
        val copy = data.copyOf()
        decoding = true
        workerHandler?.post {
            val text = QrUtil.decodeYuv(copy, w, h)
            decoding = false
            if (text != null && !done) {
                done = true
                runOnUiThread {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT, text))
                    finish()
                }
            }
        } ?: run { decoding = false }
    }

    private fun releaseCamera() {
        camera?.let {
            try {
                it.setPreviewCallback(null)
                it.stopPreview()
                it.release()
            } catch (_: Exception) { }
        }
        camera = null
    }

    companion object {
        const val EXTRA_RESULT = "result"
    }
}
