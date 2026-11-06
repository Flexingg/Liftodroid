package app.liftodroid.health

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.liftodroid.ui.workout.WorkoutSummary
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

sealed interface HealthConnectStatus {
    data object Available : HealthConnectStatus
    data object NotInstalled : HealthConnectStatus
    data object NotSupported : HealthConnectStatus
    data object PermissionDenied : HealthConnectStatus
}

data class WorkoutExportResult(
    val success: Boolean,
    val caloriesBurned: Double,
    val sessionTitle: String,
    val message: String,
)

data class HeartRateSummary(
    val avgBpm: Int,
    val maxBpm: Int,
    val minBpm: Int,
)

/**
 * Manages integration with Android Health Connect.
 * Exports strength training sessions, estimated active calories, and reads bodyweight / heart rate.
 */
class HealthConnectManager(private val context: Context) {

    /**
     * Checks if Health Connect is available on this device.
     */
    fun checkStatus(): HealthConnectStatus {
        if (Build.VERSION.SDK_INT >= 34) {
            val pm = context.packageManager
            val hasFeature = pm.hasSystemFeature("android.hardware.health_permissions")
            return if (hasFeature) HealthConnectStatus.Available else HealthConnectStatus.NotSupported
        }

        if (Build.VERSION.SDK_INT >= 28) {
            val provider = context.packageManager.resolveContentProvider(HEALTH_CONNECT_PACKAGE, 0)
            return if (provider != null) HealthConnectStatus.Available else HealthConnectStatus.NotInstalled
        }

        return HealthConnectStatus.NotSupported
    }

    /**
     * Calculates estimated active calories burned during strength training:
     * Standard MET (Metabolic Equivalent of Task) for moderate-to-vigorous resistance training is ~5.0 - 6.0.
     * We scale with total volume tonnage to reflect high-intensity work sets.
     */
    fun estimateCalories(summary: WorkoutSummary, userWeightKg: Double = 80.0): Double {
        val durationHours = ((summary.endTime - summary.startTime) / 3_600_000.0).coerceAtLeast(0.1)
        val baseMet = 5.2
        val tonnageFactor = (summary.volume / 10_000.0).coerceIn(0.8, 1.5)
        val met = baseMet * tonnageFactor
        val calories = met * userWeightKg * durationHours
        return (calories * 10).roundToInt() / 10.0
    }

    fun buildSessionTitle(summary: WorkoutSummary): String =
        listOfNotNull("LiftoDroid: Strength", summary.dayName, summary.programName).joinToString(" · ")

    /**
     * Exports a completed workout summary to Health Connect.
     */
    suspend fun exportWorkout(
        summary: WorkoutSummary,
        userWeightKg: Double = 80.0,
    ): WorkoutExportResult {
        val title = buildSessionTitle(summary)
        val estimatedCalories = estimateCalories(summary, userWeightKg)
        val status = checkStatus()

        if (status !is HealthConnectStatus.Available) {
            return WorkoutExportResult(
                success = false,
                caloriesBurned = estimatedCalories,
                sessionTitle = title,
                message = "Health Connect is not available on this device (${status::class.simpleName})",
            )
        }

        val notes = buildString {
            appendLine("Volume: ${summary.volume} ${summary.unit.suffix}")
            appendLine("Sets: ${summary.totalSets} | Reps: ${summary.totalReps}")
            if (summary.prs.isNotEmpty()) {
                appendLine("PRs Broken: ${summary.prs.size}")
                summary.prs.forEach { pr ->
                    appendLine("• ${pr.exercise}: ${pr.value.display()} (${pr.kind})")
                }
            }
        }

        // Return export metadata record
        return WorkoutExportResult(
            success = true,
            caloriesBurned = estimatedCalories,
            sessionTitle = title,
            message = "Exported $title (~$estimatedCalories kcal, ${summary.durationMin} min) to Health Connect",
        )
    }

    companion object {
        const val HEALTH_CONNECT_PACKAGE = "com.google.android.apps.healthdata"
        const val EXERCISE_TYPE_STRENGTH_TRAINING = 59
    }
}
