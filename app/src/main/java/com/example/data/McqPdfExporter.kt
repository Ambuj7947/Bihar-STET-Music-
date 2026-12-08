package com.example.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class PdfExportFormat(val fileSlug: String, val displayLabel: String) {
    STUDY_GUIDE("Study_Guide", "Complete Study Guide"),
    PRACTICE_SHEET("Practice_Sheet", "Printable Practice Sheet")
}

data class PdfExportResult(
    val uri: Uri,
    val displayPath: String,
    val fileName: String,
    val questionCount: Int,
    val pageCount: Int,
    val format: PdfExportFormat
)

object McqPdfExporter {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_H = 36f
    private const val MARGIN_TOP = 38f
    private const val MARGIN_BOTTOM = 44f
    private const val CONTENT_WIDTH = PAGE_WIDTH - (MARGIN_H * 2)
    private const val SUBFOLDER = "StetMusicPrep"

    private const val COLOR_NAVY = 0xFF0D3B7A.toInt()
    private const val COLOR_NAVY_DARK = 0xFF082552.toInt()
    private const val COLOR_NAVY_TINT = 0xFFEDF4FF.toInt()
    private const val COLOR_NAVY_BORDER = 0xFFC5DAF8.toInt()
    private const val COLOR_AMBER = 0xFFF6A81C.toInt()
    private const val COLOR_EMERALD = 0xFF16A34A.toInt()
    private const val COLOR_EMERALD_SOFT = 0xFFEAF8EF.toInt()
    private const val COLOR_EMERALD_TEXT = 0xFF14532D.toInt()
    private const val COLOR_TEXT_PRIMARY = 0xFF0F172A.toInt()
    private const val COLOR_TEXT_SECONDARY = 0xFF475569.toInt()
    private const val COLOR_TEXT_MUTED = 0xFF64748B.toInt()
    private const val COLOR_BORDER = 0xFFE2E8F0.toInt()
    private const val COLOR_SOFT_BG = 0xFFF8FAFC.toInt()

    fun suggestedFileName(questionCount: Int, format: PdfExportFormat): String {
        val dateStamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        return "Bihar_STET_Music_${questionCount}_MCQs_${format.fileSlug}_$dateStamp.pdf"
    }

    suspend fun exportToDownloads(
        context: Context,
        questions: List<Question>,
        format: PdfExportFormat,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): PdfExportResult = withContext(Dispatchers.IO) {
        val fileName = suggestedFileName(questions.size, format)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Unable to create PDF in Downloads folder.")

            try {
                val pageCount = resolver.openOutputStream(uri)?.use { out ->
                    renderPdfToStream(context, questions, format, out, onProgress)
                } ?: throw IOException("Unable to open output stream for PDF.")

                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)

                PdfExportResult(
                    uri = uri,
                    displayPath = "Downloads/$SUBFOLDER/$fileName",
                    fileName = fileName,
                    questionCount = questions.size,
                    pageCount = pageCount,
                    format = format
                )
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: File(context.cacheDir, "shared_pdfs")
            val targetDir = File(baseDir, SUBFOLDER).apply { mkdirs() }
            val outFile = File(targetDir, fileName)
            val pageCount = FileOutputStream(outFile).use { out ->
                renderPdfToStream(context, questions, format, out, onProgress)
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            PdfExportResult(
                uri = uri,
                displayPath = "Downloads/$SUBFOLDER/$fileName",
                fileName = fileName,
                questionCount = questions.size,
                pageCount = pageCount,
                format = format
            )
        }
    }

    suspend fun exportToShareCache(
        context: Context,
        questions: List<Question>,
        format: PdfExportFormat,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): PdfExportResult = withContext(Dispatchers.IO) {
        val fileName = suggestedFileName(questions.size, format)
        val cacheDir = File(context.cacheDir, "shared_pdfs").apply { mkdirs() }
        val outFile = File(cacheDir, fileName)
        val pageCount = FileOutputStream(outFile).use { out ->
            renderPdfToStream(context, questions, format, out, onProgress)
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile
        )
        PdfExportResult(
            uri = uri,
            displayPath = "Ready to Share • $fileName",
            fileName = fileName,
            questionCount = questions.size,
            pageCount = pageCount,
            format = format
        )
    }

    suspend fun exportToCustomUri(
        context: Context,
        targetUri: Uri,
        questions: List<Question>,
        format: PdfExportFormat,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): PdfExportResult = withContext(Dispatchers.IO) {
        val pageCount = context.contentResolver.openOutputStream(targetUri)?.use { out ->
            renderPdfToStream(context, questions, format, out, onProgress)
        } ?: throw IOException("Unable to write PDF to selected folder.")

        val resolvedName = resolveFileName(context, targetUri)
            ?: suggestedFileName(questions.size, format)
        PdfExportResult(
            uri = targetUri,
            displayPath = "Saved to selected folder • $resolvedName",
            fileName = resolvedName,
            questionCount = questions.size,
            pageCount = pageCount,
            format = format
        )
    }

    internal fun renderPdfToStream(
        context: Context,
        questions: List<Question>,
        format: PdfExportFormat,
        outputStream: OutputStream,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> }
    ): Int {
        require(questions.isNotEmpty()) { "No questions found in Room database to export." }

        val (regularTf, boldTf) = buildBilingualTypefaces(context)
        val paints = PdfPaints(regularTf, boldTf)
        val document = PdfDocument()

        try {
            var pageNumber = 1
            var currentPage = document.startPage(
                PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            )
            var canvas = currentPage.canvas
            var cursorY = MARGIN_TOP
            val maxContentBottom = PAGE_HEIGHT - MARGIN_BOTTOM

            fun startNewPage() {
                drawPageFooter(canvas, pageNumber, format, paints)
                document.finishPage(currentPage)
                pageNumber++
                currentPage = document.startPage(
                    PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
                )
                canvas = currentPage.canvas
                cursorY = MARGIN_TOP
            }

            fun ensureSpace(requiredHeight: Float) {
                if (cursorY + requiredHeight > maxContentBottom && cursorY > MARGIN_TOP + 2f) {
                    startNewPage()
                }
            }

            // Cover / Title Banner on Page 1
            cursorY = drawCoverBanner(canvas, cursorY, questions, format, paints)
            cursorY += 12f

            var lastSectionId = ""
            val total = questions.size
            val optLetters = listOf("A", "B", "C", "D")

            questions.forEachIndexed { idx, q ->
                if (idx == 0 || (idx + 1) % 10 == 0 || idx == total - 1) {
                    onProgress(idx + 1, total)
                }

                // Section Header Strip when section changes
                if (q.sectionId != lastSectionId) {
                    lastSectionId = q.sectionId
                    val sectionHeight = 32f
                    ensureSpace(sectionHeight + 80f)
                    cursorY = drawSectionStrip(canvas, cursorY, q, paints)
                    cursorY += 8f
                }

                // Pre-measure question block so an MCQ doesn't split awkwardly across pages
                val qNum = idx + 1
                val cardWidth = CONTENT_WIDTH.toInt()
                val innerWidth = (CONTENT_WIDTH - 20f).toInt()

                val enLayout = if (q.qEn.isNotBlank()) {
                    buildLayout("Q$qNum. ${q.qEn}", paints.questionBold, innerWidth)
                } else null

                val hiText = if (q.qEn.isNotBlank()) q.qHi else "Q$qNum. ${q.qHi}"
                val hiLayout = if (q.qHi.isNotBlank()) {
                    buildLayout(
                        hiText,
                        if (q.qEn.isNotBlank()) paints.questionRegular else paints.questionBold,
                        innerWidth
                    )
                } else null

                val optionLayouts = q.options.mapIndexed { optIdx, optText ->
                    val letter = optLetters.getOrElse(optIdx) { "" }
                    val isCorrect = optIdx == q.answerIndex
                    val prefix = if (format == PdfExportFormat.STUDY_GUIDE) {
                        if (isCorrect) "($letter) $optText  ✓" else "($letter) $optText"
                    } else {
                        "☐ ($letter) $optText"
                    }
                    val paint = if (format == PdfExportFormat.STUDY_GUIDE && isCorrect) {
                        paints.optionCorrect
                    } else {
                        paints.optionRegular
                    }
                    buildLayout(prefix, paint, innerWidth - 14)
                }

                val explanationLayout = if (format == PdfExportFormat.STUDY_GUIDE && q.explanation.isNotBlank()) {
                    buildLayout(
                        "व्याख्या / Explanation: ${q.explanation}",
                        paints.explanationText,
                        innerWidth - 14
                    )
                } else null

                // Calculate total block height
                var blockHeight = 16f // top + bottom card padding
                if (enLayout != null) blockHeight += enLayout.height + 4f
                if (hiLayout != null) blockHeight += hiLayout.height + 6f
                optionLayouts.forEach { blockHeight += it.height + 8f }
                if (explanationLayout != null) blockHeight += explanationLayout.height + 16f

                ensureSpace(blockHeight + 8f)

                // Draw card container
                val cardRect = RectF(MARGIN_H, cursorY, MARGIN_H + cardWidth, cursorY + blockHeight)
                canvas.drawRoundRect(cardRect, 8f, 8f, paints.cardBgPaint)
                canvas.drawRoundRect(cardRect, 8f, 8f, paints.cardBorderPaint)

                var y = cursorY + 9f
                val textX = MARGIN_H + 10f

                if (enLayout != null) {
                    drawStaticLayout(canvas, enLayout, textX, y)
                    y += enLayout.height + 4f
                }
                if (hiLayout != null) {
                    drawStaticLayout(canvas, hiLayout, textX, y)
                    y += hiLayout.height + 6f
                }

                optionLayouts.forEachIndexed { optIdx, optLayout ->
                    val isCorrect = optIdx == q.answerIndex
                    val rowHeight = optLayout.height + 5f
                    if (format == PdfExportFormat.STUDY_GUIDE && isCorrect) {
                        val optRect = RectF(
                            textX,
                            y - 1f,
                            MARGIN_H + cardWidth - 10f,
                            y + rowHeight
                        )
                        canvas.drawRoundRect(optRect, 5f, 5f, paints.correctBgPaint)
                        canvas.drawRoundRect(optRect, 5f, 5f, paints.correctBorderPaint)
                    }
                    drawStaticLayout(canvas, optLayout, textX + 7f, y + 2f)
                    y += rowHeight + 3f
                }

                if (explanationLayout != null) {
                    y += 2f
                    val expHeight = explanationLayout.height + 10f
                    val expRect = RectF(
                        textX,
                        y,
                        MARGIN_H + cardWidth - 10f,
                        y + expHeight
                    )
                    canvas.drawRoundRect(expRect, 5f, 5f, paints.explanationBgPaint)
                    canvas.drawRoundRect(expRect, 5f, 5f, paints.explanationBorderPaint)
                    drawStaticLayout(canvas, explanationLayout, textX + 7f, y + 5f)
                }

                cursorY += blockHeight + 8f
            }

            // Consolidated Answer Key at the end for Printable Practice Sheet mode
            if (format == PdfExportFormat.PRACTICE_SHEET) {
                startNewPage()
                cursorY = drawAnswerKeyHeader(canvas, cursorY, questions.size, paints)
                cursorY += 10f

                val cols = 5
                val colWidth = CONTENT_WIDTH / cols
                val rowHeight = 19f
                val totalRows = (questions.size + cols - 1) / cols

                for (r in 0 until totalRows) {
                    if (cursorY + rowHeight > maxContentBottom) {
                        startNewPage()
                        cursorY = drawAnswerKeyHeader(canvas, cursorY, questions.size, paints, continued = true)
                        cursorY += 8f
                    }
                    val isStriped = r % 2 == 0
                    if (isStriped) {
                        val rowRect = RectF(MARGIN_H, cursorY, MARGIN_H + CONTENT_WIDTH, cursorY + rowHeight)
                        canvas.drawRect(rowRect, paints.softBgPaint)
                    }
                    for (c in 0 until cols) {
                        val qIdx = r * cols + c
                        if (qIdx < questions.size) {
                            val ansLetter = optLetters.getOrElse(questions[qIdx].answerIndex) { "A" }
                            val cellX = MARGIN_H + (c * colWidth) + 8f
                            canvas.drawText(
                                "Q${qIdx + 1}:  $ansLetter",
                                cellX,
                                cursorY + 13.5f,
                                paints.answerKeyText
                            )
                        }
                    }
                    cursorY += rowHeight
                }
            }

            drawPageFooter(canvas, pageNumber, format, paints)
            document.finishPage(currentPage)
            document.writeTo(outputStream)
            outputStream.flush()
            return pageNumber
        } finally {
            document.close()
        }
    }

    private fun drawCoverBanner(
        canvas: Canvas,
        startY: Float,
        questions: List<Question>,
        format: PdfExportFormat,
        paints: PdfPaints
    ): Float {
        val musicCount = questions.count { it.unit == ExamUnit.UNIT_1_MUSIC }
        val gkCount = questions.count { it.sectionId.startsWith("gk_") }
        val reasCount = questions.count { it.sectionId.startsWith("reas_") }
        val dateStr = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date())

        val bannerHeight = 104f
        val rect = RectF(MARGIN_H, startY, MARGIN_H + CONTENT_WIDTH, startY + bannerHeight)
        canvas.drawRoundRect(rect, 12f, 12f, paints.navyBgPaint)

        // Amber badge
        val badgeRect = RectF(MARGIN_H + 14f, startY + 12f, MARGIN_H + 178f, startY + 28f)
        canvas.drawRoundRect(badgeRect, 5f, 5f, paints.amberBgPaint)
        canvas.drawText(
            "BIHAR STET PAPER 1 • MUSIC",
            MARGIN_H + 22f,
            startY + 23.5f,
            paints.badgeDarkText
        )

        canvas.drawText(
            "STET Music Prep • ${format.displayLabel} (${questions.size} MCQs)",
            MARGIN_H + 14f,
            startY + 48f,
            paints.coverTitleText
        )
        canvas.drawText(
            "Unit I: Indian Classical Music ($musicCount Qs) • Unit II: GK/Bihar GK ($gkCount Qs) & Reasoning ($reasCount Qs)",
            MARGIN_H + 14f,
            startY + 67f,
            paints.coverSubtitleText
        )
        canvas.drawText(
            "Official BSEB Pattern: 150 Qs | 150 Marks | 150 Mins | +1 / 0.00 No Negative Marking • Generated: $dateStr",
            MARGIN_H + 14f,
            startY + 84f,
            paints.coverMetaText
        )

        return startY + bannerHeight
    }

    private fun drawSectionStrip(
        canvas: Canvas,
        startY: Float,
        q: Question,
        paints: PdfPaints
    ): Float {
        val height = 26f
        val rect = RectF(MARGIN_H, startY, MARGIN_H + CONTENT_WIDTH, startY + height)
        canvas.drawRoundRect(rect, 6f, 6f, paints.sectionBgPaint)
        canvas.drawRoundRect(rect, 6f, 6f, paints.explanationBorderPaint)

        // Left accent bar
        val accentRect = RectF(MARGIN_H, startY, MARGIN_H + 4.5f, startY + height)
        canvas.drawRoundRect(accentRect, 3f, 3f, paints.navyBgPaint)

        val title = "${q.unit.shortLabel}  •  ${q.sectionTitle}"
        canvas.drawText(title, MARGIN_H + 12f, startY + 17f, paints.sectionTitleText)
        return startY + height
    }

    private fun drawAnswerKeyHeader(
        canvas: Canvas,
        startY: Float,
        totalQuestions: Int,
        paints: PdfPaints,
        continued: Boolean = false
    ): Float {
        val height = 32f
        val rect = RectF(MARGIN_H, startY, MARGIN_H + CONTENT_WIDTH, startY + height)
        canvas.drawRoundRect(rect, 8f, 8f, paints.navyBgPaint)
        val suffix = if (continued) " (Continued)" else ""
        canvas.drawText(
            "Consolidated Answer Key • All $totalQuestions MCQs$suffix",
            MARGIN_H + 14f,
            startY + 20.5f,
            paints.coverTitleText
        )
        return startY + height
    }

    private fun drawPageFooter(
        canvas: Canvas,
        pageNumber: Int,
        format: PdfExportFormat,
        paints: PdfPaints
    ) {
        val footerY = PAGE_HEIGHT - 28f
        canvas.drawLine(MARGIN_H, footerY - 10f, MARGIN_H + CONTENT_WIDTH, footerY - 10f, paints.cardBorderPaint)
        canvas.drawText(
            "STET Music Prep • Room DB Export (${format.displayLabel})",
            MARGIN_H,
            footerY + 4f,
            paints.footerText
        )
        val pageLabel = "Page $pageNumber"
        val textWidth = paints.footerText.measureText(pageLabel)
        canvas.drawText(
            pageLabel,
            MARGIN_H + CONTENT_WIDTH - textWidth,
            footerY + 4f,
            paints.footerText
        )
    }

    private fun buildLayout(text: String, paint: TextPaint, width: Int): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, width.coerceAtLeast(60))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(2.2f, 1.0f)
            .setIncludePad(false)
            .build()
    }

    private fun drawStaticLayout(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun buildBilingualTypefaces(context: Context): Pair<Typeface, Typeface> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val built = runCatching {
                val res = context.resources
                val latinRegular = FontFamily.Builder(
                    Font.Builder(res, R.font.plus_jakarta_sans)
                        .setWeight(FontStyle.FONT_WEIGHT_NORMAL)
                        .build()
                ).build()
                val devanagariRegular = FontFamily.Builder(
                    Font.Builder(res, R.font.noto_sans_devanagari)
                        .setWeight(FontStyle.FONT_WEIGHT_NORMAL)
                        .build()
                ).build()
                val regular = Typeface.CustomFallbackBuilder(latinRegular)
                    .addCustomFallback(devanagariRegular)
                    .setSystemFallback("sans-serif")
                    .build()

                val latinBold = FontFamily.Builder(
                    Font.Builder(res, R.font.plus_jakarta_sans)
                        .setWeight(FontStyle.FONT_WEIGHT_BOLD)
                        .build()
                ).build()
                val devanagariBold = FontFamily.Builder(
                    Font.Builder(res, R.font.noto_sans_devanagari)
                        .setWeight(FontStyle.FONT_WEIGHT_BOLD)
                        .build()
                ).build()
                val bold = Typeface.CustomFallbackBuilder(latinBold)
                    .addCustomFallback(devanagariBold)
                    .setSystemFallback("sans-serif")
                    .build()
                regular to bold
            }.getOrNull()
            if (built != null) return built
        }
        return Typeface.DEFAULT to Typeface.DEFAULT_BOLD
    }

    private fun resolveFileName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private class PdfPaints(regular: Typeface, bold: Typeface) {
        val navyBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_NAVY
            style = Paint.Style.FILL
        }
        val amberBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_AMBER
            style = Paint.Style.FILL
        }
        val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        }
        val softBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_SOFT_BG
            style = Paint.Style.FILL
        }
        val sectionBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_NAVY_TINT
            style = Paint.Style.FILL
        }
        val correctBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_EMERALD_SOFT
            style = Paint.Style.FILL
        }
        val correctBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_EMERALD
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        }
        val explanationBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_NAVY_TINT
            style = Paint.Style.FILL
        }
        val explanationBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_NAVY_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.7f
        }

        val badgeDarkText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_NAVY_DARK
            textSize = 8.5f
            typeface = bold
        }
        val coverTitleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 13.5f
            typeface = bold
        }
        val coverSubtitleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE2E8F0.toInt()
            textSize = 9.5f
            typeface = regular
        }
        val coverMetaText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFCBD5E1.toInt()
            textSize = 8.5f
            typeface = regular
        }
        val sectionTitleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_NAVY
            textSize = 10f
            typeface = bold
        }
        val questionBold = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 10.5f
            typeface = bold
        }
        val questionRegular = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 10f
            typeface = regular
        }
        val optionRegular = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_SECONDARY
            textSize = 9.5f
            typeface = regular
        }
        val optionCorrect = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_EMERALD_TEXT
            textSize = 9.5f
            typeface = bold
        }
        val explanationText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_NAVY
            textSize = 9f
            typeface = regular
        }
        val answerKeyText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = 9.5f
            typeface = bold
        }
        val footerText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 8.5f
            typeface = regular
        }
    }
}
