package com.khilesh.camerapro

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.net.Uri
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.PendingRecording
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CameraActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var shutter: TextView
    private lateinit var videoAction: TextView
    private lateinit var flashControl: TextView
    private lateinit var zoomText: TextView
    private lateinit var executor: ExecutorService
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var camera: Camera? = null
    private var lens = CameraSelector.LENS_FACING_BACK
    private var flash = false
    private var videoMode = false
    private var video4k = true
    private lateinit var videoQualityControl: TextView
    private var evStep = 0
    private var hdrEnabled = false
    private var aiAssist = true
    private var currentZoom = 1f
    private lateinit var zoomSlider: SeekBar
    private lateinit var zoomValue: TextView
    private lateinit var scaleDetector: ScaleGestureDetector

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.CAMERA] == true) startCamera()
        else { toast("Camera permission zaroori hai"); finish() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        executor = Executors.newSingleThreadExecutor()
        buildUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(color: Int, radius: Int, stroke: Int = Color.TRANSPARENT) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(2), stroke)
        }

    private fun txt(value: String, size: Float = 14f, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            includeFontPadding = false
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun pill(value: String, action: () -> Unit, active: Boolean = false): TextView =
        txt(value, 16f, if (active) Color.BLACK else Color.WHITE, true).apply {
            background = rounded(if (active) Color.WHITE else Color.rgb(35, 35, 38), 30)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        root.addView(previewView, FrameLayout.LayoutParams(-1, -1))

        // Top controls: flash, HDR/EV, settings.
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = rounded(Color.rgb(8, 8, 9), 0)
        }
        val quick = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.rgb(35, 35, 38), 30)
            setPadding(dp(5), dp(4), dp(5), dp(4))
        }
        flashControl = txt("ϟ OFF", 16f, Color.WHITE, true).apply {
            setPadding(dp(16), dp(13), dp(16), dp(13))
            isClickable = true
            setOnClickListener { toggleFlash() }
        }
        quick.addView(flashControl)
        val hdr = txt("◉ HDR", 15f, Color.WHITE, true).apply {
            setPadding(dp(14), dp(13), dp(14), dp(13))
            isClickable = true
            setOnClickListener {
                hdrEnabled = !hdrEnabled
                text = if (hdrEnabled) "◉ HDR ON" else "◉ HDR OFF"
                setTextColor(if (hdrEnabled) Color.rgb(255, 195, 45) else Color.WHITE)
                toast(if (hdrEnabled) "HDR request enabled only where camera supports it" else "HDR OFF")
            }
        }
        quick.addView(hdr)
        val ev = txt("EV  0.0", 16f, Color.WHITE, true).apply {
            setPadding(dp(10), dp(9), dp(10), dp(9))
            isClickable = true
            setOnClickListener {
                evStep = (evStep + 1) % 5
                val value = (evStep - 2) * 0.5f
                text = String.format(Locale.US, "EV  %.1f", value)
                camera?.cameraControl?.setExposureCompensationIndex(evStep - 2)
            }
        }
        quick.addView(ev)
        videoQualityControl = txt("4K", 15f, Color.WHITE, true).apply {
            setPadding(dp(10), dp(9), dp(10), dp(9))
            isClickable = true
            setOnClickListener {
                if (recording != null) toast("Recording band karne ke baad quality badlein")
                else {
                    video4k = !video4k
                    text = if (video4k) "4K" else "FHD"
                    setTextColor(if (video4k) Color.rgb(255, 195, 45) else Color.WHITE)
                    startCamera()
                    toast(if (video4k) "4K selected; 60 FPS only if camera profile supports it" else "Full HD selected")
                }
            }
        }
        quick.addView(videoQualityControl)
        top.addView(quick, LinearLayout.LayoutParams(0, dp(64), 1f))
        val aiButton = pill("AI", {
            aiAssist = !aiAssist
            toast(if (aiAssist) "Offline AI Scene Detection ON" else "Offline AI OFF")
        }, true)
        top.addView(aiButton, LinearLayout.LayoutParams(dp(56), dp(54)).apply { leftMargin = dp(8) })
        val settings = pill("⠿", { showSettings() })
        top.addView(settings, LinearLayout.LayoutParams(dp(48), dp(46)).apply { leftMargin = dp(8) })
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // Lens/zoom selector floats just above the shutter tray.
        val lensRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        lensRow.addView(pill("1x", { setZoom(1f) }, true), LinearLayout.LayoutParams(dp(54), dp(44)))
        lensRow.addView(pill("2x", { setZoom(2f) }), LinearLayout.LayoutParams(dp(54), dp(44)).apply { leftMargin = dp(12) })
        lensRow.addView(pill("0.6x", { setZoom(0.6f) }), LinearLayout.LayoutParams(dp(60), dp(44)).apply { leftMargin = dp(12) })
        root.addView(lensRow, FrameLayout.LayoutParams(-1, dp(54), Gravity.BOTTOM).apply {
            bottomMargin = dp(250)
        })
        val zoomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), 0, dp(28), 0)
            background = rounded(Color.argb(185, 20, 20, 22), 24)
        }
        zoomValue = txt("1.0x", 15f, Color.WHITE, true)
        zoomPanel.addView(zoomValue, LinearLayout.LayoutParams(dp(48), dp(34)))
        zoomSlider = SeekBar(this).apply {
            max = 1000
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) applyLinearZoom(progress / 1000f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        zoomPanel.addView(zoomSlider, LinearLayout.LayoutParams(0, dp(36), 1f))
        root.addView(zoomPanel, FrameLayout.LayoutParams(-1, dp(42), Gravity.BOTTOM).apply {
            bottomMargin = dp(300)
            leftMargin = dp(24); rightMargin = dp(24)
        })

        // Black camera tray: gallery, shutter, switch, then mode carousel.
        val tray = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(8))
            setBackgroundColor(Color.BLACK)
        }
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val gallery = txt("▣", 27f, Color.WHITE).apply {
            background = rounded(Color.rgb(40, 40, 43), 14)
            isClickable = true
            setOnClickListener { openGallery() }
        }
        actionRow.addView(gallery, LinearLayout.LayoutParams(dp(62), dp(62)).apply { leftMargin = dp(16) })
        actionRow.addView(txt(""), LinearLayout.LayoutParams(0, 1, 1f))
        shutter = txt("●", 44f, Color.BLACK, true).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(dp(5), Color.BLACK)
            }
            elevation = dp(3).toFloat()
            isClickable = true
            isFocusable = true
            setOnClickListener { if (videoMode) toggleVideo() else takePhoto() }
        }
        actionRow.addView(shutter, LinearLayout.LayoutParams(dp(100), dp(100)))
        actionRow.addView(txt(""), LinearLayout.LayoutParams(0, 1, 1f))
        val switch = txt("⟳", 34f, Color.WHITE).apply {
            background = rounded(Color.rgb(38, 38, 42), 40)
            isClickable = true
            setOnClickListener { switchCamera() }
        }
        actionRow.addView(switch, LinearLayout.LayoutParams(dp(62), dp(62)).apply { rightMargin = dp(16) })
        tray.addView(actionRow, LinearLayout.LayoutParams(-1, dp(100)))

        val modesScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
        }
        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(4))
        }
        val modeNames = listOf("PRO", "VIDEO", "PHOTO", "PORTRAIT", "TEXT")
        modeNames.forEach { name ->
            val selected = (name == "VIDEO" && videoMode) || (name == "PHOTO" && !videoMode)
            val item = txt(name, 18f, if (selected) Color.rgb(255, 190, 55) else Color.LTGRAY, selected).apply {
                background = if (selected) rounded(Color.rgb(40, 40, 44), 30) else null
                setPadding(dp(20), dp(16), dp(20), dp(16))
                isClickable = true
                setOnClickListener {
                    when (name) {
                        "VIDEO" -> setMode(true)
                        "PHOTO", "PRO", "PORTRAIT", "TEXT" -> {
                            if (name != "PHOTO") toast("$name mode coming soon")
                            setMode(false)
                        }
                    }
                    rebuildModeSelection(modes, modeNames, name)
                }
            }
            modes.addView(item)
        }
        modesScroll.addView(modes)
        tray.addView(modesScroll, LinearLayout.LayoutParams(-1, dp(58)))
        statusText = txt("PHOTO  •  Tap preview to focus", 12f, Color.GRAY)
        tray.addView(statusText, LinearLayout.LayoutParams(-1, dp(18)))
        root.addView(tray, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(root)

        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val state = camera?.cameraInfo?.zoomState?.value ?: return false
                setZoom(currentZoom * detector.scaleFactor)
                return true
            }
        })
        previewView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            if (event.action == MotionEvent.ACTION_UP && !scaleDetector.isInProgress) {
                val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                val action = FocusMeteringAction.Builder(point,
                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                    .setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                camera?.cameraControl?.startFocusAndMetering(action)
            }
            true
        }
    }

    private fun rebuildModeSelection(row: LinearLayout, names: List<String>, selected: String) {
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i) as TextView
            val name = names[i]
            val active = name == selected
            v.setTextColor(if (active) Color.rgb(255, 190, 55) else Color.LTGRAY)
            v.background = if (active) rounded(Color.rgb(40, 40, 44), 30) else null
        }
    }

    private fun setZoom(factor: Float) {
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        currentZoom = factor.coerceIn(state.minZoomRatio, state.maxZoomRatio)
        val linear = ((currentZoom - state.minZoomRatio) / (state.maxZoomRatio - state.minZoomRatio)).coerceIn(0f, 1f)
        camera?.cameraControl?.setLinearZoom(linear)
        if (::zoomValue.isInitialized) zoomValue.text = String.format(Locale.US, "%.1fx", currentZoom)
        if (::zoomSlider.isInitialized && !zoomSlider.isPressed) zoomSlider.progress = (linear * 1000).toInt()
    }

    private fun applyLinearZoom(linear: Float) {
        camera?.cameraControl?.setLinearZoom(linear.coerceIn(0f, 1f))
        val state = camera?.cameraInfo?.zoomState?.value ?: return
        currentZoom = state.minZoomRatio + linear * (state.maxZoomRatio - state.minZoomRatio)
        zoomValue.text = String.format(Locale.US, "%.1fx", currentZoom)
    }

    private fun toggleFlash() {
        flash = !flash
        camera?.cameraControl?.enableTorch(flash)
        flashControl.text = if (flash) "ϟ ON" else "ϟ OFF"
        flashControl.setTextColor(if (flash) Color.rgb(255, 195, 45) else Color.WHITE)
    }

    private fun showSettings() {
        Toast.makeText(this, "Settings: Resolution FHD • Grid OFF • Timer OFF", Toast.LENGTH_LONG).show()
    }

    private fun switchCamera() {
        lens = if (lens == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        startCamera()
    }

    private fun setMode(video: Boolean) {
        videoMode = video
        statusText.text = if (video) "VIDEO  •  Tap shutter to start / stop" else "PHOTO  •  Tap preview to focus"
        shutter.text = if (video && recording != null) "■" else "●"
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            val provider = future.get()
            val selector = CameraSelector.Builder().requireLensFacing(lens).build()
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setFlashMode(if (flash) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF)
                .build()
            val requestedQuality = if (video4k) Quality.UHD else Quality.FHD
            val fallback = if (video4k) FallbackStrategy.lowerQualityThan(Quality.UHD)
                           else FallbackStrategy.lowerQualityThan(Quality.FHD)
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.from(requestedQuality, fallback))
                .build()
            videoCapture = VideoCapture.withOutput(recorder)
            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, preview, imageCapture, videoCapture)
                camera?.cameraControl?.enableTorch(flash)
                currentZoom = 1f
                applyLinearZoom(0f)
            } catch (e: Exception) { toast("Camera start nahi hua: ${e.localizedMessage}") }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePhoto() {
        if (videoMode) { setMode(false); return }
        val capture = imageCapture ?: return toast("Camera ready nahi hai")
        val name = "AICamera_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AI Camera Pro")
        }
        val options = ImageCapture.OutputFileOptions.Builder(contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build()
        capture.takePicture(options, executor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                runOnUiThread { toast("Photo Gallery mein save ho gayi") }
                if (aiAssist && output.savedUri != null) analyzeSceneOffline(output.savedUri!!)
            }
            override fun onError(exception: ImageCaptureException) { runOnUiThread { toast("Photo error: ${exception.message}") } }
        })
    }

    private fun analyzeSceneOffline(uri: Uri) {
        try {
            val image = InputImage.fromFilePath(this, uri)
            val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
            labeler.process(image)
                .addOnSuccessListener { labels ->
                    val topLabels = labels.sortedByDescending { it.confidence }.take(3)
                        .joinToString(", ") { it.text }
                    if (topLabels.isNotBlank()) toast("AI Scene: $topLabels")
                    labeler.close()
                }
                .addOnFailureListener {
                    labeler.close()
                    toast("AI analysis is not available for this photo")
                }
        } catch (_: Exception) {
            toast("Offline AI analysis failed")
        }
    }

    private fun toggleVideo() {
        if (!videoMode) { setMode(true); return }
        val active = recording
        if (active != null) { active.stop(); shutter.text = "●"; return }
        val capture = videoCapture ?: return toast("Video camera ready nahi hai")
        val name = "AICamera_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/AI Camera Pro")
        }
        val output = MediaStoreOutputOptions.Builder(contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(values).build()
        var pending: PendingRecording = capture.output.prepareRecording(this, output)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) pending = pending.withAudioEnabled()
        recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            if (event is VideoRecordEvent.Finalize) {
                recording = null
                shutter.text = "●"
                toast(if (event.hasError()) "Video save error: ${event.error}" else "Video Gallery mein save ho gaya")
            }
        }
        shutter.text = "■"
        toast("Recording started")
    }

    private fun openGallery() {
        try { startActivity(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).setType("image/*")) }
        catch (_: Exception) { startActivity(Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).setType("image/*")) }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        recording?.stop()
        executor.shutdown()
        super.onDestroy()
    }
}
