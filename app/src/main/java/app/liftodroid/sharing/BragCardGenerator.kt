package app.liftodroid.sharing

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import app.liftodroid.domain.Weight
import app.liftodroid.ui.workout.PrEvent
import app.liftodroid.ui.workout.WorkoutSummary
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object BragCardGenerator {

    private const val WIDTH = 1080
    private const val HEIGHT = 1350

    private val dateFmt = DateTimeFormatter.ofPattern("EEEE, MMMM d, yyyy").withZone(ZoneId.systemDefault())

    /**
     * Generates a Living Flow styled 1080x1350 bitmap showcasing the workout's PRs, tonnage, and stats.
     */
    fun generateCard(summary: WorkoutSummary): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // 1. OLED Base & Subtle Ambient Gradients
        drawBackground(canvas)

        // 2. Brand Header & Title
        drawHeader(canvas, summary)

        // 3. Hero Metric Cards (Volume, Reps, Sets)
        drawHeroPillars(canvas, summary)

        // 4. Milestone PR Showcase Card
        val nextY = drawPrShowcase(canvas, summary)

        // 5. Completed Exercises Breakdown
        drawExerciseList(canvas, summary, nextY)

        // 6. Living Flow Footer
        drawFooter(canvas)

        return bitmap
    }

    /**
     * Saves the generated bitmap to the cache directory and launches the Android system share sheet.
     */
    fun shareCard(context: Context, summary: WorkoutSummary) {
        val bitmap = generateCard(summary)
        val sharedDir = File(context.cacheDir, "shared").apply { mkdirs() }
        val cardFile = File(sharedDir, "liftodroid_pr_${System.currentTimeMillis()}.png")

        FileOutputStream(cardFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }

        val contentUri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            cardFile,
        )

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(
                Intent.EXTRA_TEXT,
                buildString {
                    append("Crushed ${summary.dayName ?: "workout"} on LiftoDroid! ")
                    if (summary.prs.isNotEmpty()) {
                        append("★ ${summary.prs.size} new PR${if (summary.prs.size > 1) "s" else ""}! ")
                    }
                    append("Total volume: ${Weight.formatNumber(kotlin.math.round(summary.volume))} ${summary.unit.suffix}")
                },
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val chooser = Intent.createChooser(sendIntent, "Share Workout PR Card").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun drawBackground(canvas: Canvas) {
        // Deep OLED dark gradient
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, HEIGHT.toFloat(),
                Color.parseColor("#090A0D"),
                Color.parseColor("#12141C"),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), bgPaint)

        // Subtle ambient gold glow in top right
        val glowPaint = Paint().apply {
            isAntiAlias = true
            color = Color.parseColor("#26E5A93C")
        }
        canvas.drawCircle(WIDTH * 0.85f, HEIGHT * 0.15f, 320f, glowPaint)

        // Subtle ambient emerald glow in bottom left
        val emeraldGlow = Paint().apply {
            isAntiAlias = true
            color = Color.parseColor("#1822C55E")
        }
        canvas.drawCircle(WIDTH * 0.15f, HEIGHT * 0.85f, 360f, emeraldGlow)
    }

    private fun drawHeader(canvas: Canvas, summary: WorkoutSummary) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Brand Subhead
        paint.color = Color.parseColor("#22C55E")
        paint.textSize = 28f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.letterSpacing = 0.2f
        canvas.drawText("LIFTODROID  //  LIVING FLOW", 72f, 96f, paint)

        // Main Workout Title
        paint.color = Color.WHITE
        paint.textSize = 58f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.letterSpacing = 0.02f
        val title = (summary.dayName ?: "Workout Complete").uppercase()
        canvas.drawText(title, 72f, 172f, paint)

        // Date & Duration Pill
        val dateStr = dateFmt.format(Instant.ofEpochMilli(summary.startTime)).uppercase()
        val metaStr = "$dateStr  ·  ${summary.durationMin} MIN"
        paint.color = Color.parseColor("#8E929E")
        paint.textSize = 26f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        paint.letterSpacing = 0.06f
        canvas.drawText(metaStr, 72f, 220f, paint)
    }

    private fun drawHeroPillars(canvas: Canvas, summary: WorkoutSummary) {
        val y = 260f
        val cardHeight = 140f
        val gap = 20f
        val margin = 72f
        val cardWidth = (WIDTH - margin * 2 - gap * 2) / 3f

        val stats = listOf(
            "VOLUME" to volumeFormatted(summary.volume, summary.unit.suffix),
            "TOTAL REPS" to "${summary.totalReps}",
            "SETS" to "${summary.totalSets}",
        )

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#191C26")
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.parseColor("#2B3040")
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8E929E")
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.12f
        }
        val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 38f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        stats.forEachIndexed { i, (label, value) ->
            val left = margin + i * (cardWidth + gap)
            val rect = RectF(left, y, left + cardWidth, y + cardHeight)
            canvas.drawRoundRect(rect, 24f, 24f, cardPaint)
            canvas.drawRoundRect(rect, 24f, 24f, borderPaint)

            canvas.drawText(label, left + 24f, y + 44f, labelPaint)
            canvas.drawText(value, left + 24f, y + 104f, valPaint)
        }
    }

    private fun drawPrShowcase(canvas: Canvas, summary: WorkoutSummary): Float {
        val startY = 430f
        val margin = 72f
        val width = WIDTH - margin * 2
        val hasPrs = summary.prs.isNotEmpty()

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (hasPrs) Color.parseColor("#221D11") else Color.parseColor("#151821")
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = if (hasPrs) Color.parseColor("#E5A93C") else Color.parseColor("#2B3040")
        }

        val prCount = if (hasPrs) summary.prs.size.coerceAtMost(3) else 1
        val itemHeight = 72f
        val cardHeight = 90f + prCount * itemHeight

        val rect = RectF(margin, startY, margin + width, startY + cardHeight)
        canvas.drawRoundRect(rect, 28f, 28f, cardPaint)
        canvas.drawRoundRect(rect, 28f, 28f, borderPaint)

        // Banner Title
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (hasPrs) Color.parseColor("#FFD54F") else Color.parseColor("#22C55E")
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.14f
        }
        val headerText = if (hasPrs) "★ NEW PERSONAL RECORDS" else "SESSION HIGHLIGHT"
        canvas.drawText(headerText, margin + 28f, startY + 52f, headerPaint)

        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val statPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (hasPrs) Color.parseColor("#FFD54F") else Color.parseColor("#8E929E")
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val deltaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#22C55E")
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        if (hasPrs) {
            summary.prs.take(3).forEachIndexed { index, pr ->
                val itemY = startY + 95f + index * itemHeight
                canvas.drawText(pr.exercise, margin + 28f, itemY, namePaint)

                val valStr = when (pr.kind) {
                    PrEvent.Kind.E1RM -> "e1RM ${pr.value.display()}"
                    PrEvent.Kind.REPS -> "${pr.reps} reps @ ${pr.value.display()}"
                }
                canvas.drawText(valStr, margin + 28f, itemY + 34f, statPaint)

                pr.previous?.let { prev ->
                    val diff = pr.value.value - prev.to(pr.value.unit).value
                    val deltaStr = "+${Weight.formatNumber1(diff)} ${pr.value.unit.suffix} PR"
                    canvas.drawText(deltaStr, margin + width - 180f, itemY + 20f, deltaPaint)
                }
            }
        } else {
            // Show best exercise performed
            val best = summary.exercises.maxByOrNull { e -> e.sets.sumOf { (it.weight?.value ?: 0.0) * it.totalReps } }
            val itemY = startY + 105f
            if (best != null) {
                canvas.drawText(best.name, margin + 28f, itemY, namePaint)
                val topSet = best.sets.maxByOrNull { it.weight?.value ?: 0.0 }
                val detail = topSet?.let { "Top Set: ${it.weight?.display() ?: "BW"} × ${it.reps}" } ?: "${best.sets.size} sets completed"
                canvas.drawText(detail, margin + 28f, itemY + 34f, statPaint)
            }
        }

        return startY + cardHeight + 28f
    }

    private fun drawExerciseList(canvas: Canvas, summary: WorkoutSummary, startY: Float) {
        val margin = 72f
        val width = WIDTH - margin * 2

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8E929E")
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.12f
        }
        canvas.drawText("EXERCISES COMPLETED", margin, startY + 28f, titlePaint)

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#151821")
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.parseColor("#222633")
        }
        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val setPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8E929E")
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }

        val availableHeight = HEIGHT - startY - 140f
        val maxExercises = (availableHeight / 80f).toInt().coerceIn(2, 5)

        summary.exercises.take(maxExercises).forEachIndexed { i, e ->
            val y = startY + 48f + i * 78f
            val rect = RectF(margin, y, margin + width, y + 68f)
            canvas.drawRoundRect(rect, 18f, 18f, cardPaint)
            canvas.drawRoundRect(rect, 18f, 18f, borderPaint)

            canvas.drawText(e.name, margin + 22f, y + 42f, namePaint)
            val countStr = "${e.sets.size} sets  ·  ${e.sets.sumOf { it.totalReps }} reps"
            canvas.drawText(countStr, margin + width - 210f, y + 42f, setPaint)
        }
    }

    private fun drawFooter(canvas: Canvas) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5A5F6E")
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            letterSpacing = 0.05f
        }
        val text = "Offline Gym Companion · lifto.droid"
        val textWidth = paint.measureText(text)
        canvas.drawText(text, (WIDTH - textWidth) / 2f, HEIGHT - 48f, paint)
    }

    private fun volumeFormatted(v: Double, unit: String): String =
        if (v >= 10_000) "${Weight.formatNumber1(v / 1000)}k $unit" else "${Weight.formatNumber(kotlin.math.round(v))} $unit"
}
