package com.questionfinder.ai

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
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
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("pdf_library", MODE_PRIVATE) }
    private val pdfs = linkedMapOf<String, String>()
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var listArea: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        loadSavedPdfs()
        buildScreen()
        renderPdfs()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 28, 22, 18)
            setBackgroundColor(0xFFF6F7FB.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Question Finder AI"
            textSize = 26f
            setTextColor(0xFF172554.toInt())
            setTypeface(null, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Find questions inside your PDF notes"
            textSize = 14f
            setTextColor(0xFF64748B.toInt())
        })
        root.addView(Button(this).apply {
            text = "＋  Add PDF"
            setOnClickListener { openPdfPicker() }
        })
        searchInput = EditText(this).apply {
            hint = "Search a question, keyword or equation"
            setSingleLine(true)
        }
        root.addView(searchInput)
        root.addView(Button(this).apply {
            text = "Search selected PDFs"
            setOnClickListener { searchPdfs() }
        })
        status = TextView(this).apply {
            text = "Your PDF library"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 16, 0, 8)
        }
        root.addView(status)
        listArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(listArea) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun openPdfPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/pdf"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, PICK_PDF)
    }

    @Deprecated("Legacy activity result used for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_PDF || resultCode != RESULT_OK || data == null) return
        val chosen = mutableListOf<Uri>()
        data.data?.let { chosen.add(it) }
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) chosen.add(clip.getItemAt(i).uri)
        }
        chosen.distinct().forEach { uri ->
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) { }
            pdfs[uri.toString()] = queryName(uri)
        }
        savePdfs()
        renderPdfs()
    }

    private fun queryName(uri: Uri): String =
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else "PDF document"
        } ?: "PDF document"

    private fun loadSavedPdfs() {
        prefs.all.forEach { (key, value) -> if (value is String) pdfs[key] = value }
    }

    private fun savePdfs() {
        val editor = prefs.edit().clear()
        pdfs.forEach { (uri, name) -> editor.putString(uri, name) }
        editor.apply()
    }

    private fun renderPdfs() {
        listArea.removeAllViews()
        if (pdfs.isEmpty()) listArea.addView(TextView(this).apply {
            text = "No PDFs added yet. Tap Add PDF to choose files."
            setPadding(0, 12, 0, 12)
            setTextColor(0xFF64748B.toInt())
        })
        pdfs.forEach { (uri, name) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(12, 8, 4, 8)
                setBackgroundColor(0xFFFFFFFF.toInt())
            }
            row.addView(TextView(this).apply {
                text = "PDF  $name"
                textSize = 14f
                setTextColor(0xFF1E293B.toInt())
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Button(this).apply {
                text = "Delete"
                setOnClickListener {
                    pdfs.remove(uri)
                    savePdfs()
                    renderPdfs()
                }
            })
            listArea.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 })
        }
    }

    private fun searchPdfs() {
        val query = searchInput.text.toString().trim()
        if (query.isEmpty()) {
            Toast.makeText(this, "Enter something to search", Toast.LENGTH_SHORT).show()
            return
        }
        if (pdfs.isEmpty()) {
            Toast.makeText(this, "Add a PDF first", Toast.LENGTH_SHORT).show()
            return
        }
        status.text = "Searching…"
        executor.execute {
            val matches = mutableListOf<String>()
            pdfs.forEach { (uriString, name) ->
                try {
                    contentResolver.openInputStream(Uri.parse(uriString))?.use { input ->
                        PDDocument.load(input).use { document ->
                            PDFTextStripper().getText(document).lines().forEach { line ->
                                if (line.contains(query, ignoreCase = true)) {
                                    matches.add("$name\n${line.trim().take(220)}")
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    matches.add("$name\nCould not read PDF: ${e.localizedMessage ?: "unknown error"}")
                }
            }
            runOnUiThread {
                listArea.removeAllViews()
                status.text = "Results (${matches.size})"
                if (matches.isEmpty()) listArea.addView(TextView(this).apply {
                    text = "No text matches found. Scanned/image-only PDFs are not supported yet."
                    setPadding(0, 12, 0, 12)
                }) else matches.forEach { match ->
                    listArea.addView(TextView(this).apply {
                        text = match
                        textSize = 14f
                        setTextColor(0xFF1E293B.toInt())
                        setPadding(12, 12, 12, 12)
                        setBackgroundColor(0xFFFFFFFF.toInt())
                    }, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 8 })
                }
            }
        }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    companion object { private const val PICK_PDF = 41 }
}
