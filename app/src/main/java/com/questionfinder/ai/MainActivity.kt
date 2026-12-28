package com.questionfinder.ai

import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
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
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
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
    private val selectedPdfPaths = mutableSetOf<String>()
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var listArea: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var status: TextView

    private val documentScannerOptions by lazy {
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(20)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF, GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
    }

    private val questionScannerOptions by lazy {
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(1)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
    }

    private val questionScannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val scan = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
            val imageUri = scan?.pages?.firstOrNull()?.imageUri
            if (imageUri != null) openQuestionSelection(imageUri)
            else toast("No question image received. Please scan again.")
        } else {
            status.text = "Your PDF library"
        }
    }

    private val scannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        if (activityResult.resultCode == RESULT_OK) {
            val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(activityResult.data)
            val imageUris = scanResult?.pages?.map { it.imageUri }.orEmpty()
            val generatedPdfUri = scanResult?.pdf?.uri
            if (imageUris.isNotEmpty()) {
                val editorIntent = Intent(this, PdfMakerActivity::class.java)
                    .putStringArrayListExtra(PdfMakerActivity.EXTRA_PAGE_URIS, ArrayList(imageUris.map { it.toString() }))
                pdfMakerLauncher.launch(editorIntent)
            } else if (generatedPdfUri != null) {
                try {
                    val folder = File(filesDir, "pdf_library").apply { mkdirs() }
                    val target = File(folder, "Scanned_${System.currentTimeMillis()}.pdf")
                    contentResolver.openInputStream(generatedPdfUri)?.use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (target.exists() && target.length() > 0) {
                        pdfs[target.absolutePath] = target.name
                        savePdfs()
                        renderPdfs()
                        status.text = "Your PDF library"
                        toast("Scanned PDF saved in your library")
                    } else {
                        target.delete()
                        toast("Could not save scanned PDF")
                    }
                } catch (error: Exception) {
                    toast("PDF save failed: ${error.localizedMessage ?: "unknown error"}")
                }
            } else toast("No scanned page received")
        } else {
            status.text = "Your PDF library"
        }
    }

    private val pdfMakerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val path = result.data?.getStringExtra(PdfMakerActivity.EXTRA_SAVED_PATH).orEmpty()
            val name = result.data?.getStringExtra(PdfMakerActivity.EXTRA_SAVED_NAME).orEmpty()
            if (path.isNotBlank() && File(path).exists()) {
                pdfs[path] = name.ifBlank { File(path).name }
                savePdfs()
                renderPdfs()
                status.text = "Your PDF library"
                toast("PDF added to your searchable library")
            }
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
            setBackgroundColor(0xFF0B1020.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Question Finder AI"
            textSize = 26f
            setTextColor(0xFFF8FAFC.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "Find questions inside your saved PDF notes"
            textSize = 14f
            setTextColor(0xFFB6C2D3.toInt())
        })
        root.addView(Button(this).apply {
            text = "＋  Add PDF"
            backgroundTintList = ColorStateList.valueOf(0xFF6D5DFB.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { openPdfPicker() }
        })
        root.addView(Button(this).apply {
            text = "＋  Create PDF by Scanning Pages"
            backgroundTintList = ColorStateList.valueOf(0xFF16A6A0.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { startGoogleDocumentScanner() }
        })
        root.addView(Button(this).apply {
            text = "▣  Scan Question"
            backgroundTintList = ColorStateList.valueOf(0xFF25365A.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { startQuestionLensScanner() }
        })
        searchInput = EditText(this).apply {
            hint = "Scan a question or type keywords"
            minLines = 2
            maxLines = 4
            setPadding(16, 14, 16, 14)
            setTextColor(0xFF172033.toInt())
            background = roundedBackground(0xFFFFFFFF.toInt(), 18)
        }
        root.addView(searchInput)
        root.addView(Button(this).apply {
            text = "Choose PDFs to search"
            setOnClickListener { choosePdfsToSearch() }
        })
        root.addView(Button(this).apply {
            text = "Search saved PDFs  →"
            backgroundTintList = ColorStateList.valueOf(0xFF16A6A0.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { searchPdfs() }
        })
        status = TextView(this).apply {
            text = "Your PDF library"
            textSize = 16f
            setTextColor(0xFFF8FAFC.toInt())
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 16, 0, 8)
        }
        root.addView(status)
        listArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(listArea) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    /**
     * Opens Google's full document-scanner UI for a single question image.
     * The scanner provides live capture, auto-cropping, retake, and gallery import.
     */
    private fun startQuestionLensScanner() {
        status.text = "Opening Google Lens-style question scanner…"
        val scanner = GmsDocumentScanning.getClient(questionScannerOptions)
        scanner.getStartScanIntent(this)
            .addOnSuccessListener { sender ->
                questionScannerLauncher.launch(IntentSenderRequest.Builder(sender).build())
            }
            .addOnFailureListener { error ->
                status.text = "Your PDF library"
                toast("Question scanner unavailable: ${error.localizedMessage ?: "Please try again"}")
            }
    }

    private fun openQuestionSelection(uri: Uri) {
        try {
            val imageFile = File(cacheDir, "question_selection_${System.currentTimeMillis()}.jpg")
            contentResolver.openInputStream(uri)?.use { input ->
                imageFile.outputStream().use { output -> input.copyTo(output) }
            }
            if (!imageFile.exists() || imageFile.length() == 0L) {
                imageFile.delete()
                toast("Could not load scanned question image.")
                return
            }
            startActivityForResult(
                Intent(this, CropQuestionActivity::class.java)
                    .putExtra(CropQuestionActivity.EXTRA_IMAGE_PATH, imageFile.absolutePath),
                LIVE_SCAN_REQUEST
            )
        } catch (error: Exception) {
            toast("Could not open question selection: ${error.localizedMessage ?: "Please try again"}")
        }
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

    private fun scanImageUris(uris: List<Uri>) {
        status.text = "Recognising scanned pages…"
        executor.execute {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val recognisedPages = mutableListOf<String>()
            try {
                uris.forEachIndexed { index, uri ->
                    try {
                        val image = InputImage.fromFilePath(this, uri)
                        val text = Tasks.await(recognizer.process(image)).text
                        if (text.isNotBlank()) recognisedPages.add(text)
                        runOnUiThread { status.text = "Reading scan " + (index + 1) + "/" + uris.size + "…" }
                    } catch (e: Exception) {
                        android.util.Log.w("QuestionFinder", "Could not OCR scanned page " + (index + 1), e)
                    }
                }
            } finally { recognizer.close() }
            val combined = recognisedPages.joinToString("\n\n")
            runOnUiThread {
                if (combined.isBlank()) {
                    status.text = "Your PDF library"
                    toast("No readable text found. Try a clearer, straight scan.")
                } else handleScannedText(combined)
            }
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
        if (requestCode == LIVE_SCAN_REQUEST && resultCode == RESULT_OK && data != null) {
            val scannedText = data.getStringExtra(CropQuestionActivity.EXTRA_RECOGNISED_TEXT).orEmpty()
            if (scannedText.isNotBlank()) handleScannedText(scannedText) else toast("No readable text found. Try again.")
            return
        }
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
                            selectedPdfPaths.remove(path)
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
        val printedPageLabel: String,
        val questionNumber: String,
        val questionText: String
    )

    private fun choosePdfsToSearch() {
        if (pdfs.isEmpty()) { toast("Add a PDF first"); return }
        val entries = pdfs.toList()
        val names = entries.map { it.second }.toTypedArray()
        val checked = BooleanArray(entries.size) { entries[it].first in selectedPdfPaths }
        AlertDialog.Builder(this)
            .setTitle("Choose PDFs to search")
            .setMultiChoiceItems(names, checked) { _, which, isChecked ->
                val path = entries[which].first
                if (isChecked) selectedPdfPaths.add(path) else selectedPdfPaths.remove(path)
            }
            .setPositiveButton("Apply") { _, _ ->
                status.text = if (selectedPdfPaths.isEmpty()) "Searching all saved PDFs" else "Searching ${selectedPdfPaths.size} selected PDF(s)"
            }
            .setNeutralButton("All PDFs") { _, _ -> selectedPdfPaths.clear(); status.text = "Searching all saved PDFs" }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun searchPdfs(queryOverride: String? = null) {
        val query = (queryOverride ?: searchInput.text.toString()).trim()
        if (query.isEmpty()) { toast("Scan a question or enter keywords first"); return }
        if (pdfs.isEmpty()) { toast("Add a PDF first"); return }
        status.text = "Searching all saved PDFs…"
        executor.execute {
            val queryNorm = normalize(query)
            val queryTokens = queryNorm.split(" ").filter { it.length > 1 && it !in SEARCH_STOP_WORDS }.toSet()
            if (queryTokens.isEmpty()) {
                runOnUiThread { toast("Enter a longer question or more specific keywords") }
                return@execute
            }
            val ranked = mutableListOf<Pair<Float, QuestionMatch>>()
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                pdfs.toMap().filterKeys { selectedPdfPaths.isEmpty() || it in selectedPdfPaths }.forEach { (path, name) ->
                    try {
                        File(path).inputStream().use { input ->
                            PDDocument.load(input).use { document ->
                                ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                                    PdfRenderer(pfd).use { renderer ->
                                        for (pageIndex in 0 until document.numberOfPages) {
                                            val pageNo = pageIndex + 1
                                            val stripper = PDFTextStripper().apply { startPage = pageNo; endPage = pageNo }
                                            var pageText = stripper.getText(document).trim()
                                            if (pageIndex < renderer.pageCount) {
                                                val embeddedText = pageText
                                                val page = renderer.openPage(pageIndex)
                                                try {
                                                    val largestSide = maxOf(page.width, page.height).coerceAtLeast(1)
                                                    val scale = minOf(2.5f, 2200f / largestSide)
                                                    val bitmap = Bitmap.createBitmap(
                                                        (page.width * scale).toInt().coerceAtLeast(1),
                                                        (page.height * scale).toInt().coerceAtLeast(1),
                                                        Bitmap.Config.ARGB_8888
                                                    )
                                                    try {
                                                        bitmap.eraseColor(android.graphics.Color.WHITE)
                                                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                                        val ocrResult = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)))
                                                        val ocrLines = ocrResult.textBlocks.flatMap { it.lines }.map { line ->
                                                            val bounds = line.boundingBox
                                                            Triple(bounds?.left ?: 0, bounds?.top ?: 0, line.text)
                                                        }
                                                        val leftColumn = ocrLines.filter { it.first < bitmap.width * 0.45f }
                                                        val rightColumn = ocrLines.filter { it.first >= bitmap.width * 0.45f }
                                                        val orderedLines = if (leftColumn.size >= 3 && rightColumn.size >= 3) {
                                                            leftColumn.sortedBy { it.second } + rightColumn.sortedBy { it.second }
                                                        } else {
                                                            ocrLines.sortedBy { it.second }
                                                        }
                                                        val ocrText = orderedLines.joinToString("\\n") { it.third }
                                                        val embeddedScore = matchScore(queryNorm, queryTokens, embeddedText)
                                                        val ocrScore = matchScore(queryNorm, queryTokens, ocrText)
                                                        if (ocrScore > embeddedScore) pageText = ocrText
                                                    } finally { bitmap.recycle() }
                                                } finally { page.close() }
                                            }
                                            val ocrTextForPage = pageText
                                            if (pageText.isNotBlank()) {
                                                splitIntoQuestionBlocks(pageText, queryTokens).forEach { block ->
                                                    val score = matchScore(queryNorm, queryTokens, block)
                                                    val minimumScore = if (queryTokens.size <= 3) 0.48f else 0.40f
                                                    if (score >= minimumScore) {
                                                        val qNo = QUESTION_START.find(block)?.groupValues?.getOrNull(1) ?: "Not detected"
                                                        val clean = block.replace(Regex("\\s+"), " ").trim().take(650)
                                                        if (clean.isNotBlank() && ranked.none {
                                                            it.second.pdfName == name && it.second.pageNumber == pageNo && it.second.questionNumber == qNo && normalize(it.second.questionText) == normalize(clean)
                                                        }) ranked.add(score to QuestionMatch(name, pageNo, printedPageLabel(ocrTextForPage, pageNo), qNo, clean))
                                                    }
                                                }
                                            }
                                            runOnUiThread { status.text = "Searching $name · page $pageNo/${document.numberOfPages}…" }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("QuestionFinder", "Could not search $name", e)
                    }
                }
            } finally { recognizer.close() }

            val results = ranked
                .sortedByDescending { it.first }
                .distinctBy { (_, match) ->
                    Triple(match.pdfName, match.pageNumber, match.questionNumber + "|" + normalize(match.questionText))
                }
                .take(5)
                .map { it.second }

            runOnUiThread {
                listArea.removeAllViews()
                status.text = if (results.isEmpty()) "No matching question found"
                    else "Matched locations · ${results.size} across ${results.map { it.pdfName }.distinct().size} PDF(s)"
                if (results.isEmpty()) {
                    listArea.addView(TextView(this).apply {
                        text = "No matching question found. Scan the complete question clearly and check that the correct PDF is saved."
                        textSize = 14f
                        setTextColor(0xFFCBD5E1.toInt())
                        setPadding(0, 14, 0, 14)
                    })
                } else {
                    results.groupBy { it.pdfName }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
                        .forEach { (pdfName, matches) ->
                            val heading = LinearLayout(this).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                setPadding(14, 12, 14, 12)
                                background = roundedBackground(0xFF25365A.toInt(), 14)
                            }
                            heading.addView(TextView(this).apply {
                                text = pdfName
                                textSize = 15f
                                setTypeface(null, android.graphics.Typeface.BOLD)
                                setTextColor(0xFFFFFFFF.toInt())
                            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                            heading.addView(TextView(this).apply {
                                text = "${matches.size} match(es)"
                                textSize = 12f
                                setTextColor(0xFFBFD7FF.toInt())
                            })
                            listArea.addView(heading, LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = 6; topMargin = 10 })

                            matches.sortedWith(compareBy({ it.pageNumber }, { it.questionNumber }))
                                .forEach { match ->
                                    val card = LinearLayout(this).apply {
                                        orientation = LinearLayout.HORIZONTAL
                                        gravity = Gravity.CENTER_VERTICAL
                                        setPadding(14, 12, 14, 12)
                                        background = roundedBackground(0xFF18243B.toInt(), 12)
                                    }
                                    card.addView(TextView(this).apply {
                                        text = "Question No.: ${match.questionNumber}\nPDF Page No.: ${match.pageNumber}"
                                        textSize = 14f
                                        setTypeface(null, android.graphics.Typeface.BOLD)
                                        setTextColor(0xFFF8FAFC.toInt())
                                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                                    card.addView(TextView(this).apply {
                                        text = "${match.printedPageLabel}"
                                        textSize = 13f
                                        setTextColor(0xFF8FBCFF.toInt())
                                    })
                                    listArea.addView(card, LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                                    ).apply { bottomMargin = 6 })
                                }
                        }
                }
            }
        }
    }

    private fun printedPageLabel(pageText: String, pdfPageIndex: Int): String {
        val pattern = Regex("(?im)^\\s*(?:page|p\\.)\\s*[:#-]?\\s*(\\d{1,4})\\s*$")
        val lines = pageText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val edgeLines = (lines.take(3) + lines.takeLast(3)).distinct()
        val printed = edgeLines.firstNotNullOfOrNull { pattern.find(it)?.groupValues?.getOrNull(1) }
        return if (printed != null) "Printed page: $printed" else "Printed page: not detected"
    }

    private fun roundedBackground(color: Int, radiusDp: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color); cornerRadius = radiusDp * resources.displayMetrics.density
        }

    private fun splitIntoQuestionBlocks(pageText: String, queryTokens: Set<String>): List<String> {
        val lines = pageText.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return emptyList()
        val blocks = mutableListOf<String>()
        val current = StringBuilder()
        var foundNumberedQuestion = false
        for (line in lines) {
            val isHeading = QUESTION_START.containsMatchIn(line)
            if (isHeading) {
                foundNumberedQuestion = true
                if (current.isNotEmpty()) blocks.add(current.toString().trim())
                current.setLength(0)
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(line)
        }
        if (current.isNotEmpty()) blocks.add(current.toString().trim())
        if (foundNumberedQuestion) return blocks.filter { it.length > 8 }

        val windows = mutableListOf<String>()
        val maxLines = 6
        for (i in lines.indices) {
            val candidate = lines.subList(i, minOf(lines.size, i + maxLines)).joinToString(" ").trim()
            if (candidate.length > 12) windows.add(candidate)
        }
        val paragraphs = pageText.split(Regex("\n\\s*\n"))
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in 13..900 }
        return (paragraphs + windows).distinct()
            .sortedByDescending { matchScore(normalize(it), queryTokens, it) }.take(30)
    }

    private fun matchScore(queryNorm: String, queryTokens: Set<String>, candidate: String): Float {
        val candidateNorm = normalize(candidate)
        if (queryNorm.isNotBlank() && candidateNorm.contains(queryNorm)) return 1f
        if (queryTokens.isEmpty() || candidateNorm.isBlank()) return 0f

        val candidateTokens = candidateNorm.split(" ")
            .filter { it.length > 1 && it !in SEARCH_STOP_WORDS }.toSet()
        // Match each query token to at most one candidate token. This prevents
        // one OCR-corrupted word from falsely satisfying several different terms.
        val usedCandidateTokens = mutableSetOf<String>()
        var matched = 0
        queryTokens.forEach { token ->
            val candidateToken = candidateTokens.firstOrNull { candidate ->
                candidate !in usedCandidateTokens &&
                    (candidate == token || nearToken(token, candidate))
            }
            if (candidateToken != null) {
                usedCandidateTokens.add(candidateToken)
                matched++
            }
        }
        val recall = matched.toFloat() / queryTokens.size
        val precision = matched.toFloat() / candidateTokens.size.coerceAtLeast(1)

        val queryGrams = characterGrams(queryNorm)
        val candidateGrams = characterGrams(candidateNorm)
        val gramScore = if (queryGrams.isEmpty() || candidateGrams.isEmpty()) 0f else {
            val common = queryGrams.intersect(candidateGrams).size.toFloat()
            2f * common / (queryGrams.size + candidateGrams.size).toFloat()
        }
        // Prioritise finding every searched term; long question blocks should not be
        // rejected merely because they contain additional explanatory words.
        return (0.72f * recall + 0.23f * precision + 0.05f * gramScore)
            .coerceIn(0f, 1f)
    }

    private fun characterGrams(value: String): Set<String> {
        val compact = value.replace(" ", "")
        if (compact.length < 3) return if (compact.isEmpty()) emptySet() else setOf(compact)
        return (0..compact.length - 3).map { compact.substring(it, it + 3) }.toSet()
    }

    private fun nearToken(a: String, b: String): Boolean {
        if (a.length < 5 || b.length < 5 || kotlin.math.abs(a.length - b.length) > 1) return false
        var differences = 0
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++ } else {
                differences++
                if (differences > 1) return false
                if (a.length > b.length) i++ else if (b.length > a.length) j++ else { i++; j++ }
            }
        }
        if (i < a.length || j < b.length) differences++
        return differences <= 1
    }

    private fun normalize(value: String): String {
        val mathAware = value.lowercase()
            .replace("+", " plus ").replace("×", " times ").replace("÷", " dividedby ").replace("/", " dividedby ")
            .replace("−", " minus ").replace("–", " minus ").replace("—", " minus ")
            .replace("±", " plusminus ").replace("√", " square_root ")
            .replace("≤", " lessequal ").replace("≥", " greaterequal ")
            .replace("≠", " notequal ").replace("≈", " approximately ")
            .replace("∞", " infinity ").replace("π", " pi ").replace("∫", " integral ")
            .replace("∑", " summation ").replace("∂", " partial ").replace("∇", " nabla ")
            .replace("^", " power ").replace("%", " percent ")
        return mathAware.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val PICK_PDF = 41
        private const val LIVE_SCAN_REQUEST = 42
        private val QUESTION_START = Regex("^\\s*(?:Q(?:uestion)?\\.?\\s*(?:No\\.?\\s*)?)?\\(?((?:\\d{1,3}))\\)?(?:\\s*[.)\\]:-]|\\s+)", RegexOption.IGNORE_CASE)
        private val SEARCH_STOP_WORDS = setOf("the", "and", "for", "with", "from", "what", "which", "find", "this", "that", "are", "was", "were", "into", "then", "than", "show", "scan")
    }
}
