package com.questionfinder.ai

import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.app.AlertDialog
import android.content.Intent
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
import com.google.android.gms.mlkit.documentscanner.GmsDocumentScanning
import com.google.android.gms.mlkit.documentscanner.GmsDocumentScannerOptions
import com.google.android.gms.mlkit.documentscanner.GmsDocumentScanningResult
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("pdf_library", MODE_PRIVATE) }
    private val pdfs = linkedMapOf<String, String>()
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var listArea: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var status: TextView

    private val documentScannerOptions by lazy {
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(1)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
    }

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        if (activityResult.resultCode == RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(activityResult.data)
            val imageUri = scanResult?.pages?.firstOrNull()?.imageUri
            if (imageUri != null) scanImageUri(imageUri)
            else toast("No scanned page received")
        } else {
            status.text = "Your PDF library"
        }
    }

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
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Find questions inside your saved PDF notes"
            textSize = 14f
            setTextColor(0xFF64748B.toInt())
        })
        root.addView(Button(this).apply {
            text = "＋  Add PDF"
            setOnClickListener { openPdfPicker() }
        })
        root.addView(Button(this).apply {
            text = "▣  Scan Question (Google Scanner)"
            setOnClickListener { startGoogleDocumentScanner() }
        })
        searchInput = EditText(this).apply {
            hint = "Scan a question or type keywords"
            minLines = 2
            maxLines = 4
            setPadding(12, 10, 12, 10)
        }
        root.addView(searchInput)
        root.addView(Button(this).apply {
            text = "Search saved PDFs"
            setOnClickListener { searchPdfs() }
        })
        status = TextView(this).apply {
            text = "Your PDF library"
            textSize = 16f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 16, 0, 8)
        }
        root.addView(status)
        listArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(listArea) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun startGoogleDocumentScanner() {
        status.text = "Opening Google document scanner…"
        val scanner = GmsDocumentScanning.getClient(documentScannerOptions)
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { intentSender ->
                scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
            }
            .addOnFailureListener { error ->
                status.text = "Your PDF library"
                toast("Google Scanner unavailable: ${error.localizedMessage ?: "Please try again"}")
            }
    }

    private fun scanImageUri(uri: Uri) {
        status.text = "Recognising printed text…"
        try {
            val image = InputImage.fromFilePath(this, uri)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(image)
                .addOnSuccessListener { result -> handleScannedText(result.text) }
                .addOnFailureListener { toast("Could not read this scan. Try a sharper image.") }
                .addOnCompleteListener { recognizer.close() }
        } catch (e: Exception) {
            status.text = "Your PDF library"
            toast("Unable to open scanned image")
        }
    }

    private fun handleScannedText(text: String) {
        if (text.isBlank()) {
            toast("No readable text found. Try a clearer, straight scan.")
            status.text = "Your PDF library"
            return
        }
        searchInput.setText(text.trim())
        searchPdfs(text.trim())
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
        var added = 0
        chosen.distinct().forEach { uri ->
            try {
                val name = queryName(uri)
                val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val destination = File(filesDir, "pdf_library").apply { mkdirs() }
                val target = File(destination, "${System.currentTimeMillis()}_$safeName")
                contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                if (target.exists() && target.length() > 0) {
                    pdfs[target.absolutePath] = name
                    added++
                } else target.delete()
            } catch (e: Exception) {
                toast("Could not save one PDF: ${e.localizedMessage ?: "unknown error"}")
            }
        }
        savePdfs()
        renderPdfs()
        toast(if (added > 0) "$added PDF(s) saved on this phone" else "No PDF was saved")
    }

    private fun queryName(uri: Uri): String =
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else "PDF document"
        } ?: "PDF document"

    private fun loadSavedPdfs() {
        val oldEntries = prefs.all.toMap()
        oldEntries.forEach { (key, value) ->
            if (value is String) {
                val existing = File(key)
                if (existing.exists()) {
                    pdfs[key] = value
                } else if (key.startsWith("content://")) {
                    try {
                        val folder = File(filesDir, "pdf_library").apply { mkdirs() }
                        val safeName = value.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val target = File(folder, "${System.currentTimeMillis()}_$safeName")
                        contentResolver.openInputStream(Uri.parse(key))?.use { input ->
                            target.outputStream().use { output -> input.copyTo(output) }
                        }
                        if (target.exists() && target.length() > 0) pdfs[target.absolutePath] = value
                        else target.delete()
                    } catch (_: Exception) { }
                }
            }
        }
        savePdfs()
    }

    private fun savePdfs() {
        val editor = prefs.edit().clear()
        pdfs.forEach { (path, name) -> editor.putString(path, name) }
        editor.apply()
    }

    private fun renderPdfs() {
        listArea.removeAllViews()
        if (pdfs.isEmpty()) listArea.addView(TextView(this).apply {
            text = "No PDFs added yet. Tap Add PDF to save files on this phone."
            setPadding(0, 12, 0, 12)
            setTextColor(0xFF64748B.toInt())
        })
        pdfs.toMap().forEach { (path, name) ->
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
                text = "Rename"
                setOnClickListener { renamePdf(path, name) }
            })
            row.addView(Button(this).apply {
                text = "Delete"
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Delete PDF?")
                        .setMessage("Remove $name from your saved library?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            pdfs.remove(path)
                            File(path).delete()
                            savePdfs()
                            renderPdfs()
                        }
                        .show()
                }
            })
            listArea.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 })
        }
    }

    private fun renamePdf(path: String, oldName: String) {
        val editor = EditText(this).apply {
            setText(oldName)
            setSelection(text.length)
            hint = "PDF name"
        }
        AlertDialog.Builder(this)
            .setTitle("Rename PDF")
            .setView(editor)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val newName = editor.text.toString().trim()
                if (newName.isNotEmpty()) {
                    pdfs[path] = newName
                    savePdfs()
                    renderPdfs()
                } else toast("Name cannot be empty")
            }
            .show()
    }

    private data class QuestionMatch(
        val pdfName: String,
        val pageNumber: Int,
        val questionNumber: String,
        val questionText: String
    )

    private fun searchPdfs(queryOverride: String? = null) {
        val query = (queryOverride ?: searchInput.text.toString()).trim()
        if (query.isEmpty()) {
            toast("Scan a question or enter keywords first")
            return
        }
        if (pdfs.isEmpty()) {
            toast("Add a PDF first")
            return
        }
        status.text = "Searching PDFs page by page…"
        executor.execute {
            val queryTokens = normalize(query).split(" ").filter { it.length > 1 }.toSet()
            val matches = mutableListOf<QuestionMatch>()
            pdfs.toMap().forEach { (path, name) ->
                try {
                    File(path).inputStream().use { input ->
                        PDDocument.load(input).use { document ->
                            for (pageNo in 1..document.numberOfPages) {
                                val stripper = PDFTextStripper().apply {
                                    startPage = pageNo
                                    endPage = pageNo
                                }
                                val pageText = stripper.getText(document)
                                val blocks = splitIntoQuestionBlocks(pageText)
                                blocks.forEach { block ->
                                    val blockTokens = normalize(block).split(" ").filter { it.length > 1 }.toSet()
                                    val overlap = if (queryTokens.isEmpty()) 0f else
                                        queryTokens.intersect(blockTokens).size.toFloat() / queryTokens.size
                                    val exactPhrase = normalize(block).contains(normalize(query)) ||
                                        normalize(query).contains(normalize(block).take(100))
                                    if (exactPhrase || (queryTokens.size >= 3 && overlap >= 0.38f)) {
                                        val qNo = QUESTION_START.find(block)?.groupValues?.getOrNull(1) ?: "Not detected"
                                        val clean = block.replace(Regex("\\s+"), " ").trim().take(650)
                                        if (clean.isNotBlank() && matches.none {
                                                it.pdfName == name && it.pageNumber == pageNo &&
                                                    it.questionText == clean
                                            }) {
                                            matches.add(QuestionMatch(name, pageNo, qNo, clean))
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    matches.add(QuestionMatch(name, 0, "—",
                        "Could not read PDF: ${e.localizedMessage ?: "unknown error"}"))
                }
            }
            runOnUiThread {
                listArea.removeAllViews()
                status.text = "Results (${matches.size})"
                if (matches.isEmpty()) {
                    listArea.addView(TextView(this).apply {
                        text = "No matching question found. This PDF may be image-only or the scan may need clearer text."
                        setPadding(0, 12, 0, 12)
                    })
                } else matches.forEach { match ->
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(14, 12, 14, 12)
                        setBackgroundColor(0xFFFFFFFF.toInt())
                    }
                    card.addView(TextView(this).apply {
                        text = match.pdfName
                        textSize = 15f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setTextColor(0xFF172554.toInt())
                    })
                    card.addView(TextView(this).apply {
                        text = "Question No.: ${match.questionNumber}     |     PDF Page: ${if (match.pageNumber > 0) match.pageNumber else "—"}"
                        textSize = 13f
                        setTextColor(0xFF2563EB.toInt())
                        setPadding(0, 5, 0, 7)
                    })
                    card.addView(TextView(this).apply {
                        text = match.questionText
                        textSize = 14f
                        setTextColor(0xFF1E293B.toInt())
                    })
                    listArea.addView(card, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 9 })
                }
            }
        }
    }

    private fun splitIntoQuestionBlocks(pageText: String): List<String> {
        val lines = pageText.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()
        val blocks = mutableListOf<String>()
        val current = StringBuilder()
        var foundQuestionHeadings = false
        for (line in lines) {
            val isHeading = QUESTION_START.containsMatchIn(line)
            if (isHeading) {
                foundQuestionHeadings = true
                if (current.isNotEmpty()) blocks.add(current.toString())
                current.setLength(0)
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(line)
        }
        if (current.isNotEmpty()) blocks.add(current.toString())
        if (foundQuestionHeadings) return blocks

        return pageText.split(Regex("\\n\\s*\\n"))
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length > 12 }
            .ifEmpty { listOf(lines.joinToString(" ")) }
    }

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val PICK_PDF = 41
        private val QUESTION_START = Regex("^\\s*(?:Q(?:uestion)?\\s*)?(\\d{1,3})\\s*[.)\\]:-]", RegexOption.IGNORE_CASE)
    }
}
