package com.questionfinder.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class LiveScannerActivity : ComponentActivity() {
    private lateinit var previewView: PreviewView
    private lateinit var imageCapture: ImageCapture
    private lateinit var overlay: TextOverlay
    private lateinit var hint: TextView
    private lateinit var cameraExecutor: ExecutorService
    private val recognizerDelegate = lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val recognizer by recognizerDelegate
    @Volatile private var latestText: String = ""
    @Volatile private var processing = false

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else {
            Toast.makeText(this, "Camera permission is required for live scanning.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor = Executors.newSingleThreadExecutor()
        buildScannerUi()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else permissionRequest.launch(Manifest.permission.CAMERA)
    }

    private fun buildScannerUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF080D18.toInt())
            setPadding(16, 18, 16, 16)
        }
        root.addView(TextView(this).apply {
            text = "Live Question Scanner"
            textSize = 22f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Point the camera at a question. Recognised text will appear automatically."
            textSize = 13f
            setTextColor(0xFFCBD5E1.toInt())
            setPadding(0, 6, 0, 12)
        })
        val previewFrame = FrameLayout(this)
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        overlay = TextOverlay(this)
        previewFrame.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        previewFrame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(previewFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        hint = TextView(this).apply {
            text = "Looking for text…"
            textSize = 13f
            setTextColor(0xFF93C5FD.toInt())
            setPadding(4, 10, 4, 8)
        }
        root.addView(hint)
        root.addView(Button(this).apply {
            text = "Capture photo & select question"
            setOnClickListener { captureQuestionPhoto() }
        })
        root.addView(Button(this).apply {
            text = "Use recognised text  →"
            setOnClickListener {
                val value = latestText.trim()
                if (value.isBlank()) {
                    Toast.makeText(this@LiveScannerActivity, "Keep the question inside the camera view until text is detected.", Toast.LENGTH_SHORT).show()
                } else {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_SCANNED_TEXT, value))
                    finish()
                }
            }
        })
        root.addView(Button(this).apply {
            text = "Cancel"
            setOnClickListener { setResult(RESULT_CANCELED); finish() }
        })
        setContentView(root)
    }

    private fun captureQuestionPhoto() {
        val photo = File(cacheDir, "question_capture_${System.currentTimeMillis()}.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(photo).build()
        imageCapture.takePicture(options, ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    startActivityForResult(
                        Intent(this@LiveScannerActivity, CropQuestionActivity::class.java)
                            .putExtra(CropQuestionActivity.EXTRA_IMAGE_PATH, photo.absolutePath),
                        CROP_REQUEST
                    )
                }
                override fun onError(exception: ImageCaptureException) {
                    Toast.makeText(this@LiveScannerActivity, "Photo capture failed: ${exception.localizedMessage}", Toast.LENGTH_LONG).show()
                }
            })
    }

    @Deprecated("Legacy result callback for crop review")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CROP_REQUEST && resultCode == RESULT_OK) {
            val value = data?.getStringExtra(CropQuestionActivity.EXTRA_RECOGNISED_TEXT).orEmpty()
            if (value.isNotBlank()) {
                setResult(RESULT_OK, Intent().putExtra(EXTRA_SCANNED_TEXT, value))
                finish()
            }
        }
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(cameraExecutor) { imageProxy -> analyzeFrame(imageProxy) }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture, analysis)
            } catch (error: Exception) {
                runOnUiThread { hint.text = "Camera could not start: " + (error.localizedMessage ?: "unknown error") }
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyzeFrame(proxy: ImageProxy) {
        if (processing) { proxy.close(); return }
        val mediaImage = proxy.image
        if (mediaImage == null) { proxy.close(); return }
        processing = true
        val image = InputImage.fromMediaImage(mediaImage, proxy.imageInfo.rotationDegrees)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                latestText = result.text
                val boxes = result.textBlocks.flatMap { block -> block.lines.mapNotNull { it.boundingBox } }
                runOnUiThread {
                    overlay.setBoxes(boxes)
                    hint.text = if (result.text.isBlank()) "Looking for text…" else "Text detected · " + result.text.length + " characters"
                }
            }
            .addOnFailureListener {
                runOnUiThread { hint.text = "Reading frame… keep the page steady." }
            }
            .addOnCompleteListener {
                processing = false
                proxy.close()
            }
    }

    override fun onDestroy() {
        if (::cameraExecutor.isInitialized) cameraExecutor.shutdown()
        if (recognizerDelegate.isInitialized()) recognizer.close()
        super.onDestroy()
    }


    private class TextOverlay(context: android.content.Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF22D3EE.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 3f * resources.displayMetrics.density
        }
        @Volatile private var boxes: List<Rect> = emptyList()
        fun setBoxes(value: List<Rect>) { boxes = value.map { Rect(it) }; postInvalidate() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val current = boxes
            if (current.isEmpty()) return
            val maxRight = current.maxOfOrNull { it.right }?.toFloat()?.coerceAtLeast(1f) ?: return
            val maxBottom = current.maxOfOrNull { it.bottom }?.toFloat()?.coerceAtLeast(1f) ?: return
            val sx = width / maxRight
            val sy = height / maxBottom
            current.forEach { box ->
                canvas.drawRoundRect(box.left * sx, box.top * sy, box.right * sx, box.bottom * sy, 7f, 7f, paint)
            }
        }
    }

    companion object {
        private const val CROP_REQUEST = 73
        const val EXTRA_SCANNED_TEXT = "scanned_question_text"
    }
}
