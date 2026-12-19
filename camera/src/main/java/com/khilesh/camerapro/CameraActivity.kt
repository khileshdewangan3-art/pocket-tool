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
import android.view.View
import android.widget.FrameLayout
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
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CameraActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var info: TextView
    private lateinit var captureButton: TextView
    private lateinit var recordButton: TextView
    private lateinit var flashButton: TextView
    private lateinit var executor: ExecutorService
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var camera: Camera? = null
    private var lens = CameraSelector.LENS_FACING_BACK
    private var flash = false
    private var videoMode = false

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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun shape(color: Int, radius: Int, stroke: Int = Color.TRANSPARENT) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
        }

    private fun label(text: String, size: Float = 12f, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            includeFontPadding = false
        }

    private fun control(text: String, action: () -> Unit, selected: Boolean = false): TextView =
        label(text, 12f, if (selected) Color.BLACK else Color.WHITE, true).apply {
            background = shape(if (selected) Color.WHITE else Color.rgb(43, 48, 55), 18)
            setPadding(dp(14), dp(10), dp(14), dp(10))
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

        // Top camera toolbar
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = shape(Color.argb(175, 12, 14, 18), 22)
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        brand.addView(label("AI CAMERA PRO", 14f, Color.WHITE, true))
        brand.addView(label("PRO DSLR  •  CAMERA", 9f, Color.LTGRAY))
        top.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        flashButton = control("⚡ OFF", { toggleFlash() })
        top.addView(flashButton)
        val switch = control("↻", { switchCamera() })
        val switchLp = LinearLayout.LayoutParams(dp(48), dp(42)).apply { leftMargin = dp(8) }
        top.addView(switch, switchLp)
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(dp(12), dp(12), dp(12), 0)
        })

        // Bottom control deck, kept inside the safe content area.
        val deck = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(225, 18, 21, 27), Color.rgb(8, 10, 14))
            ).apply { cornerRadii = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), 0f, 0f, 0f, 0f) }
            elevation = dp(12).toFloat()
        }

        val zoomHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        zoomHeader.addView(label("ZOOM", 10f, Color.LTGRAY, true), LinearLayout.LayoutParams(0, dp(28), 1f))
        zoomHeader.addView(label("1.0x", 11f, Color.WHITE, true))
        deck.addView(zoomHeader)
        val zoom = SeekBar(this).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(76, 205, 185))
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) camera?.cameraControl?.setLinearZoom(progress / 100f)
                    if (fromUser) (zoomHeader.getChildAt(1) as TextView).text = String.format(Locale.US, "%.1fx", 1f + progress / 100f * 3f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        deck.addView(zoom, LinearLayout.LayoutParams(-1, dp(36)))

        val modes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = shape(Color.rgb(35, 39, 46), 22)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val photoMode = control("PHOTO", { setMode(false) }, true)
        val videoModeButton = control("VIDEO", { setMode(true) })
        modes.addView(photoMode, LinearLayout.LayoutParams(0, dp(42), 1f))
        modes.addView(videoModeButton, LinearLayout.LayoutParams(0, dp(42), 1f))
        deck.addView(modes, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(2))
        }
        val gallery = label("▧\nGALLERY", 10f, Color.WHITE, true).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
            isClickable = true
            setOnClickListener { openGallery() }
        }
        actions.addView(gallery, LinearLayout.LayoutParams(0, dp(76), 1f))
        captureButton = label("●", 34f, Color.BLACK, true).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke(dp(5), Color.rgb(120, 130, 140))
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { takePhoto() }
        }
        actions.addView(captureButton, LinearLayout.LayoutParams(dp(76), dp(76)).apply {
            leftMargin = dp(10); rightMargin = dp(10)
        })
        recordButton = label("↻\nSWITCH", 10f, Color.WHITE, true).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
            isClickable = true
            setOnClickListener { if (videoMode) toggleVideo() else switchCamera() }
        }
        actions.addView(recordButton, LinearLayout.LayoutParams(0, dp(76), 1f))
        deck.addView(actions)

        info = label("PHOTO MODE  •  Tap preview to focus", 10f, Color.LTGRAY)
        deck.addView(info, LinearLayout.LayoutParams(-1, dp(24)))
        root.addView(deck, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(0, 0, 0, 0)
        })
        setContentView(root)

        previewView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                val action = FocusMeteringAction.Builder(
                    point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                camera?.cameraControl?.startFocusAndMetering(action)
            }
            true
        }
    }

    private fun toggleFlash() {
        flash = !flash
        camera?.cameraControl?.enableTorch(flash)
        flashButton.text = if (flash) "⚡ ON" else "⚡ OFF"
        flashButton.background = shape(if (flash) Color.rgb(76, 205, 185) else Color.rgb(43, 48, 55), 18)
        flashButton.setTextColor(if (flash) Color.BLACK else Color.WHITE)
    }

    private fun switchCamera() {
        lens = if (lens == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        startCamera()
    }

    private fun setMode(video: Boolean) {
        videoMode = video
        info.text = if (video) "VIDEO MODE  •  Tap record to start / stop" else "PHOTO MODE  •  Tap preview to focus"
        captureButton.text = if (video) "●" else "●"
        recordButton.text = if (video) if (recording == null) "●\nRECORD" else "■\nSTOP" else "↻\nSWITCH"
        recordButton.setOnClickListener { if (videoMode) toggleVideo() else switchCamera() }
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
            val recorder = Recorder.Builder().setQualitySelector(QualitySelector.from(Quality.FHD)).build()
            videoCapture = VideoCapture.withOutput(recorder)
            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, selector, preview, imageCapture, videoCapture)
                camera?.cameraControl?.enableTorch(flash)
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
            override fun onImageSaved(output: ImageCapture.OutputFileResults) { runOnUiThread { toast("Photo Gallery mein save ho gayi") } }
            override fun onError(exception: ImageCaptureException) { runOnUiThread { toast("Photo error: ${exception.message}") } }
        })
    }

    private fun toggleVideo() {
        if (!videoMode) { setMode(true); return }
        val active = recording
        if (active != null) { active.stop(); recordButton.text = "●\nRECORD"; return }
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
                recordButton.text = "●\nRECORD"
                toast(if (event.hasError()) "Video save error: ${event.error}" else "Video Gallery mein save ho gaya")
            }
        }
        recordButton.text = "■\nSTOP"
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
