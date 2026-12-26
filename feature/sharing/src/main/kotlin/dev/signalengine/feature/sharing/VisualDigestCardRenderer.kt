package dev.signalengine.feature.sharing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import dev.signalengine.core.model.StoryCluster
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

object VisualDigestCardRenderer {

    private const val CARD_WIDTH = 1080
    private const val CARD_HEIGHT = 1600
    private const val OUTER_MARGIN = 48f
    private const val HEADER_HEIGHT = 176f
    private const val FOOTER_HEIGHT = 84f
    private const val ITEM_GAP = 18f

    private data class Palette(
        val background: Int,
        val surface: Int,
        val surfaceBorder: Int,
        val primaryText: Int,
        val secondaryText: Int,
        val mutedText: Int,
        val accent: Int,
        val accentText: Int,
        val pillBackground: Int,
        val pillText: Int,
        val divider: Int,
    )

    private val darkPalette = Palette(
        background = Color.parseColor("#0B0F14"),
        surface = Color.parseColor("#131A24"),
        surfaceBorder = Color.parseColor("#243142"),
        primaryText = Color.parseColor("#F1F5F9"),
        secondaryText = Color.parseColor("#CBD5E1"),
        mutedText = Color.parseColor("#94A3B8"),
        accent = Color.parseColor("#38BDF8"),
        accentText = Color.parseColor("#06131F"),
        pillBackground = Color.parseColor("#1E293B"),
        pillText = Color.parseColor("#7DD3FC"),
        divider = Color.parseColor("#1E293B"),
    )

    private val lightPalette = Palette(
        background = Color.parseColor("#F8FAFC"),
        surface = Color.parseColor("#FFFFFF"),
        surfaceBorder = Color.parseColor("#CBD5E1"),
        primaryText = Color.parseColor("#0F172A"),
        secondaryText = Color.parseColor("#334155"),
        mutedText = Color.parseColor("#64748B"),
        accent = Color.parseColor("#0284C7"),
        accentText = Color.parseColor("#FFFFFF"),
        pillBackground = Color.parseColor("#E0F2FE"),
        pillText = Color.parseColor("#0369A1"),
        divider = Color.parseColor("#E2E8F0"),
    )

    fun renderTop5CardBitmap(
        clusters: List<StoryCluster>,
        digestDate: String,
        darkTheme: Boolean = true,
    ): Bitmap {
        val palette = if (darkTheme) darkPalette else lightPalette
        val bitmap = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Background
        canvas.drawColor(palette.background)

        val topItems = clusters.sortedByDescending { it.finalScore }.take(5)

        drawHeader(canvas, palette, digestDate, topItems.size)
        drawItems(canvas, palette, topItems)
        drawFooter(canvas, palette)

        return bitmap
    }

    fun saveCardPngToCache(
        context: Context,
        clusters: List<StoryCluster>,
        digestDate: String,
        darkTheme: Boolean = true,
    ): File {
        val exportsDir = File(context.cacheDir, "shared_exports").apply { mkdirs() }
        val safeDate = digestDate.replace(Regex("[^A-Za-z0-9._-]"), "-")
        val outputFile = File(exportsDir, "signal_digest_${safeDate}.png")
        val bitmap = renderTop5CardBitmap(
            clusters = clusters,
            digestDate = digestDate,
            darkTheme = darkTheme,
        )
        try {
            FileOutputStream(outputFile).use { stream ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    "Failed to encode digest card PNG to ${outputFile.absolutePath}"
                }
                stream.flush()
            }
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
        return outputFile
    }

    private fun drawHeader(
        canvas: Canvas,
        palette: Palette,
        digestDate: String,
        itemCount: Int,
    ) {
        val eyebrowPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        canvas.drawText("SIGNAL ENGINE • TOP $itemCount DIGEST", OUTER_MARGIN, 74f, eyebrowPaint)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.primaryText
            textSize = 46f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("24h Tech & OSS Signal", OUTER_MARGIN, 130f, titlePaint)

        val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.mutedText
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(digestDate, CARD_WIDTH - OUTER_MARGIN, 128f, datePaint)

        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.divider
            strokeWidth = 2f
        }
        canvas.drawLine(
            OUTER_MARGIN,
            HEADER_HEIGHT - 12f,
            CARD_WIDTH - OUTER_MARGIN,
            HEADER_HEIGHT - 12f,
            dividerPaint,
        )
    }

    private fun drawItems(
        canvas: Canvas,
        palette: Palette,
        items: List<StoryCluster>,
    ) {
        val contentTop = HEADER_HEIGHT + 8f
        val contentBottom = CARD_HEIGHT - FOOTER_HEIGHT - 16f
        val availableHeight = contentBottom - contentTop

        if (items.isEmpty()) {
            val emptyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.mutedText
                textSize = 32f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val layout = buildStaticLayout(
                text = "No high-signal clusters available for this digest window.",
                paint = emptyPaint,
                width = (CARD_WIDTH - OUTER_MARGIN * 2).toInt(),
                maxLines = 3,
            )
            canvas.save()
            canvas.translate(OUTER_MARGIN, contentTop + 80f)
            layout.draw(canvas)
            canvas.restore()
            return
        }

        val slotCount = 5
        val cardHeight = (availableHeight - ITEM_GAP * (slotCount - 1)) / slotCount
        val cardWidth = CARD_WIDTH - OUTER_MARGIN * 2

        val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.surface
            style = Paint.Style.FILL
        }
        val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.surfaceBorder
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }

        items.forEachIndexed { index, cluster ->
            val top = contentTop + index * (cardHeight + ITEM_GAP)
            val rect = RectF(OUTER_MARGIN, top, OUTER_MARGIN + cardWidth, top + cardHeight)
            canvas.drawRoundRect(rect, 24f, 24f, cardBgPaint)
            canvas.drawRoundRect(rect, 24f, 24f, cardBorderPaint)
            drawStoryCardContent(canvas, palette, cluster, index + 1, rect)
        }
    }

    private fun drawStoryCardContent(
        canvas: Canvas,
        palette: Palette,
        cluster: StoryCluster,
        rank: Int,
        bounds: RectF,
    ) {
        val innerPaddingX = 28f
        val innerLeft = bounds.left + innerPaddingX
        val innerRight = bounds.right - innerPaddingX
        val innerWidth = (innerRight - innerLeft).toInt()

        // Top meta row: Rank + Category label + Signal pill + Accent score badge
        val topRowY = bounds.top + 24f

        val scoreText = String.format(Locale.US, "%.0f", cluster.finalScore)
        val scorePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accentText
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val scoreBadgeWidth = (scorePaint.measureText(scoreText) + 32f).coerceAtLeast(68f)
        val badgeHeight = 36f
        val scoreRect = RectF(
            innerRight - scoreBadgeWidth,
            topRowY,
            innerRight,
            topRowY + badgeHeight,
        )
        val scoreBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(scoreRect, 12f, 12f, scoreBgPaint)
        drawCenteredTextInRect(canvas, scoreText, scoreRect, scorePaint)

        // Signal type pill
        val signalLabel = cluster.signalType.displayName.uppercase(Locale.US)
        val signalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.pillText
            textSize = 20f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val signalPillWidth = signalPaint.measureText(signalLabel) + 28f
        val signalRect = RectF(
            scoreRect.left - 12f - signalPillWidth,
            topRowY,
            scoreRect.left - 12f,
            topRowY + badgeHeight,
        )
        val signalBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.pillBackground
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(signalRect, 12f, 12f, signalBgPaint)
        drawCenteredTextInRect(canvas, signalLabel, signalRect, signalPaint)

        // Rank & category label on the left
        val categoryPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.mutedText
            textSize = 22f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val leftMaxWidth = (signalRect.left - 12f - innerLeft).toInt().coerceAtLeast(80)
        val categoryText = TextUtils.ellipsize(
            "#$rank  •  ${cluster.primaryCategory.shortLabel}",
            categoryPaint,
            leftMaxWidth.toFloat(),
            TextUtils.TruncateAt.END,
        ).toString()
        val categoryBaseline = topRowY + badgeHeight / 2f - (categoryPaint.descent() + categoryPaint.ascent()) / 2f
        canvas.drawText(categoryText, innerLeft, categoryBaseline, categoryPaint)

        // Headline (up to 2 lines via StaticLayout)
        val headlinePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.primaryText
            textSize = 31f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val headlineTop = topRowY + badgeHeight + 16f
        val headlineLayout = buildStaticLayout(
            text = cluster.cleanHeadline.trim(),
            paint = headlinePaint,
            width = innerWidth,
            maxLines = 2,
        )
        canvas.save()
        canvas.translate(innerLeft, headlineTop)
        headlineLayout.draw(canvas)
        canvas.restore()

        // Source count at bottom-left of card
        val sourceLabel = if (cluster.sourceCount == 1) {
            "1 source"
        } else {
            "${cluster.sourceCount} sources"
        }
        val sourcePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.mutedText
            textSize = 21f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val sourceBaseline = bounds.bottom - 20f
        canvas.drawText(sourceLabel, innerLeft, sourceBaseline, sourcePaint)

        // 1-line takeaway between headline and source count
        val takeawayPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.secondaryText
            textSize = 23f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val takeawayTop = headlineTop + headlineLayout.height + 10f
        val maxTakeawayTop = sourceBaseline - 42f
        if (takeawayTop <= maxTakeawayTop) {
            val normalizedTakeaway = cluster.takeaway.replace(Regex("\\s+"), " ").trim()
            if (normalizedTakeaway.isNotEmpty()) {
                val takeawayLayout = buildStaticLayout(
                    text = normalizedTakeaway,
                    paint = takeawayPaint,
                    width = innerWidth,
                    maxLines = 1,
                )
                canvas.save()
                canvas.translate(innerLeft, takeawayTop)
                takeawayLayout.draw(canvas)
                canvas.restore()
            }
        }
    }

    private fun drawFooter(canvas: Canvas, palette: Palette) {
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.divider
            strokeWidth = 2f
        }
        val footerTop = CARD_HEIGHT - FOOTER_HEIGHT
        canvas.drawLine(OUTER_MARGIN, footerTop, CARD_WIDTH - OUTER_MARGIN, footerTop, dividerPaint)

        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.mutedText
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val baseline = footerTop + FOOTER_HEIGHT / 2f - (footerPaint.descent() + footerPaint.ascent()) / 2f
        canvas.drawText("100% On-Device • Signal Engine", CARD_WIDTH / 2f, baseline, footerPaint)
    }

    private fun drawCenteredTextInRect(
        canvas: Canvas,
        text: String,
        rect: RectF,
        paint: TextPaint,
    ) {
        val x = rect.centerX() - paint.measureText(text) / 2f
        val y = rect.centerY() - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(text, x, y, paint)
    }

    private fun buildStaticLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        maxLines: Int,
    ): StaticLayout {
        return StaticLayout.Builder
            .obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.12f)
            .setIncludePad(false)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setMaxLines(maxLines)
            .build()
    }
}
