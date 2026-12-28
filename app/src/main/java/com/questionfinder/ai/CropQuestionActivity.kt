package com.questionfinder.ai

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File

/** Photo review with a draggable crop rectangle before OCR, similar to visual-search selection. */
class CropQuestionActivity : ComponentActivity() {
    private lateinit var bitmap: Bitmap
    private lateinit var cropView: CropSelectionView
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_IMAGE_PATH)
        bitmap = (if (path != null) BitmapFactory.decodeFile(path) else null)
            ?: run { finish(); return }
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 18, 14, 14)
            setBackgroundColor(0xFF0B1020.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Select the question"
            textSize = 23f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Drag inside the box to move it. Drag a corner handle to resize the selected area."
            textSize = 13f
            setTextColor(0xFFCBD5E1.toInt())
        })
        val frame = FrameLayout(this)
        val image = ImageView(this).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        cropView = CropSelectionView()
        frame.addView(image, FrameLayout.LayoutParams(-1, -1))
        frame.addView(cropView, FrameLayout.LayoutParams(-1, -1))
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        status = TextView(this).apply {
            text = "Adjust selection, then recognise only the selected area."
            setTextColor(0xFF93C5FD.toInt())
            setPadding(4, 8, 4, 8)
        }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "Recognise selected question"
            setOnClickListener { recogniseSelection() }
        })
        root.addView(Button(this).apply {
            text = "Retake photo"
            setOnClickListener { setResult(RESULT_CANCELED); finish() }
        })
        setContentView(root)
    }

    private fun recogniseSelection() {
        val imageBounds = cropView.imageBounds(bitmap.width, bitmap.height)
        val selected = cropView.selection
        val left = ((selected.left - imageBounds.left) / imageBounds.width() * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val top = ((selected.top - imageBounds.top) / imageBounds.height() * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        val right = ((selected.right - imageBounds.left) / imageBounds.width() * bitmap.width).toInt().coerceIn(left + 1, bitmap.width)
        val bottom = ((selected.bottom - imageBounds.top) / imageBounds.height() * bitmap.height).toInt().coerceIn(top + 1, bitmap.height)
        val cropped = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
        status.text = "Recognising selected area…"
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(InputImage.fromBitmap(cropped, 0))
            .addOnSuccessListener { result ->
                cropped.recycle()
                recognizer.close()
                if (result.text.isBlank()) {
                    status.text = "No readable text found. Adjust the box or retake the photo."
                    Toast.makeText(this, "Try a clearer photo or a larger selection.", Toast.LENGTH_LONG).show()
                } else {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_RECOGNISED_TEXT, result.text))
                    finish()
                }
            }
            .addOnFailureListener { error ->
                cropped.recycle()
                recognizer.close()
                status.text = "Recognition failed: " + (error.localizedMessage ?: "try again")
            }
    }

    override fun onDestroy() {
        if (::bitmap.isInitialized && !bitmap.isRecycled) bitmap.recycle()
        super.onDestroy()
    }

    private inner class CropSelectionView : View(this@CropQuestionActivity) {
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF22D3EE.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 3f * resources.displayMetrics.density
        }
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF22D3EE.toInt(); style = Paint.Style.FILL }
        val selection = RectF()
        private var activeCorner = -1
        private var moving = false
        private var lastX = 0f
        private var lastY = 0f

        init { post { resetSelection() } }

        fun imageBounds(bw: Int, bh: Int): RectF {
            val scale = minOf(width.toFloat() / bw, height.toFloat() / bh)
            val w = bw * scale
            val h = bh * scale
            val l = (width - w) / 2f
            val t = (height - h) / 2f
            return RectF(l, t, l + w, t + h)
        }

        private fun resetSelection() {
            if (width <= 0 || height <= 0) return
            val b = imageBounds(bitmap.width, bitmap.height)
            selection.set(b.left + b.width() * .08f, b.top + b.height() * .12f,
                b.right - b.width() * .08f, b.bottom - b.height() * .12f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (selection.isEmpty) resetSelection()
            val b = imageBounds(bitmap.width, bitmap.height)
            canvas.drawRect(b.left, b.top, b.right, selection.top, shade)
            canvas.drawRect(b.left, selection.bottom, b.right, b.bottom, shade)
            canvas.drawRect(b.left, selection.top, selection.left, selection.bottom, shade)
            canvas.drawRect(selection.right, selection.top, b.right, selection.bottom, shade)
            canvas.drawRoundRect(selection, 8f, 8f, border)
            val radius = 10f * resources.displayMetrics.density
            listOf(selection.left to selection.top, selection.right to selection.top,
                selection.left to selection.bottom, selection.right to selection.bottom).forEach {
                canvas.drawCircle(it.first, it.second, radius, handlePaint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val radius = 36f * resources.displayMetrics.density
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.x; lastY = event.y
                    val corners = listOf(selection.left to selection.top, selection.right to selection.top,
                        selection.left to selection.bottom, selection.right to selection.bottom)
                    activeCorner = corners.indexOfFirst { kotlin.math.hypot((event.x-it.first).toDouble(), (event.y-it.second).toDouble()) < radius }
                    moving = activeCorner < 0 && selection.contains(event.x, event.y)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastX; val dy = event.y - lastY
                    val b = imageBounds(bitmap.width, bitmap.height)
                    if (moving) {
                        selection.offset(dx, dy)
                        if (selection.left < b.left) selection.offset(b.left-selection.left, 0f)
                        if (selection.top < b.top) selection.offset(0f, b.top-selection.top)
                        if (selection.right > b.right) selection.offset(b.right-selection.right, 0f)
                        if (selection.bottom > b.bottom) selection.offset(0f, b.bottom-selection.bottom)
                    } else if (activeCorner >= 0) {
                        when (activeCorner) {
                            0 -> { selection.left = event.x.coerceIn(b.left, selection.right - 80f); selection.top = event.y.coerceIn(b.top, selection.bottom - 80f) }
                            1 -> { selection.right = event.x.coerceIn(selection.left + 80f, b.right); selection.top = event.y.coerceIn(b.top, selection.bottom - 80f) }
                            2 -> { selection.left = event.x.coerceIn(b.left, selection.right - 80f); selection.bottom = event.y.coerceIn(selection.top + 80f, b.bottom) }
                            3 -> { selection.right = event.x.coerceIn(selection.left + 80f, b.right); selection.bottom = event.y.coerceIn(selection.top + 80f, b.bottom) }
                        }
                    }
                    lastX = event.x; lastY = event.y; invalidate(); return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { activeCorner = -1; moving = false; return true }
            }
            return true
        }
    }

    companion object {
        const val EXTRA_IMAGE_PATH = "question_photo_path"
        const val EXTRA_RECOGNISED_TEXT = "recognised_selected_question"
    }
}
