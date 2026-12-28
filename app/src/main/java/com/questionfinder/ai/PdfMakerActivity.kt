package com.questionfinder.ai

import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import java.io.File
import java.io.FileOutputStream

class PdfMakerActivity : ComponentActivity() {
    private val pages = mutableListOf<Uri>()
    private lateinit var pageList: LinearLayout
    private lateinit var nameInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringArrayListExtra(EXTRA_PAGE_URIS)?.forEach { pages.add(Uri.parse(it)) }
        if (pages.isEmpty()) { finish(); return }
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 22, 18, 16)
            setBackgroundColor(0xFF0B1020.toInt())
        }
        root.addView(TextView(this).apply {
            text = "PDF Maker · " + pages.size + " scanned pages"
            textSize = 23f
            setTextColor(0xFFFFFFFF.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Review page order. Move pages up/down or remove unwanted pages before creating your PDF."
            textSize = 13f
            setTextColor(0xFFCBD5E1.toInt())
        })
        nameInput = EditText(this).apply {
            setText("Scanned_" + System.currentTimeMillis() + ".pdf")
            hint = "PDF file name"
            setSingleLine(true)
        }
        root.addView(nameInput)
        pageList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(pageList) },
            LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(Button(this).apply {
            text = "Create PDF and Save to Library"
            setOnClickListener { savePdf() }
        })
        root.addView(Button(this).apply {
            text = "Cancel"
            setOnClickListener { setResult(Activity.RESULT_CANCELED); finish() }
        })
        setContentView(root)
        renderPages()
    }

    private fun renderPages() {
        pageList.removeAllViews()
        pages.forEachIndexed { index, uri ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(10, 8, 4, 8)
                setBackgroundColor(0xFF18243B.toInt())
            }
            row.addView(TextView(this).apply {
                text = "Page " + (index + 1)
                textSize = 15f
                setTextColor(0xFFFFFFFF.toInt())
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(this).apply {
                text = "↑"; isEnabled = index > 0
                setOnClickListener { if (index > 0) { val p = pages.removeAt(index); pages.add(index - 1, p); renderPages() } }
            })
            row.addView(Button(this).apply {
                text = "↓"; isEnabled = index < pages.lastIndex
                setOnClickListener { if (index < pages.lastIndex) { val p = pages.removeAt(index); pages.add(index + 1, p); renderPages() } }
            })
            row.addView(Button(this).apply {
                text = "Remove"
                setOnClickListener { pages.removeAt(index); renderPages() }
            })
            pageList.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 7 })
        }
        if (pages.isEmpty()) pageList.addView(TextView(this).apply {
            text = "No pages left. Cancel and scan again."
            setTextColor(0xFFFFFFFF.toInt())
        })
    }

    private fun savePdf() {
        if (pages.isEmpty()) { toast("Add at least one page"); return }
        val rawName = nameInput.text.toString().trim().ifBlank { "Scanned_" + System.currentTimeMillis() + ".pdf" }
        val fileName = (if (rawName.endsWith(".pdf", true)) rawName else rawName + ".pdf")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, uri ->
                val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    ?: throw IllegalStateException("Could not read scanned page " + (index + 1))
                try {
                    val scale = minOf(1f, 1800f / maxOf(bitmap.width, bitmap.height).toFloat())
                    val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
                    val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
                    val pageInfo = PdfDocument.PageInfo.Builder(width, height, index + 1).create()
                    val page = document.startPage(pageInfo)
                    page.canvas.drawBitmap(bitmap, null, Rect(0, 0, width, height), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                    document.finishPage(page)
                } finally { bitmap.recycle() }
            }
            val folder = File(filesDir, "pdf_library").apply { mkdirs() }
            var target = File(folder, fileName)
            if (target.exists()) target = File(folder, System.currentTimeMillis().toString() + "_" + fileName)
            FileOutputStream(target).use { document.writeTo(it) }
            if (!target.exists() || target.length() == 0L) throw IllegalStateException("PDF file was empty")
            setResult(Activity.RESULT_OK, intent.putExtra(EXTRA_SAVED_PATH, target.absolutePath).putExtra(EXTRA_SAVED_NAME, target.name))
            toast("PDF created and saved to your library")
            finish()
        } catch (e: Exception) {
            toast("PDF creation failed: " + (e.localizedMessage ?: "unknown error"))
        } finally { document.close() }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_PAGE_URIS = "page_uris"
        const val EXTRA_SAVED_PATH = "saved_pdf_path"
        const val EXTRA_SAVED_NAME = "saved_pdf_name"
    }
}
