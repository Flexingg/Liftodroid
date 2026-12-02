package app.liftodroid.wear

import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import app.liftodroid.health.HealthConnectWriter
import kotlinx.coroutines.launch

/**
 * Asks for the Health Connect permissions LiftoDroid writes with (exercise sessions, heart rate, calories), then
 * saves any watch workouts that were waiting. Also the screen Health Connect opens to explain why the app asks.
 */
class HealthPermissionActivity : ComponentActivity() {
    private val request = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        lifecycleScope.launch {
            val n = if (granted.containsAll(HealthConnectWriter.PERMISSIONS)) {
                WatchHealthSync.writeAllWaiting(this@HealthPermissionActivity) +
                    (application as app.liftodroid.LiftoDroidApp).container.phoneHealth.syncPending()
            } else -1
            val msg = when {
                n < 0 -> "Health Connect permission not granted"
                n == 0 -> "Health Connect is ready for your workouts"
                else -> "Saved $n workout${if (n == 1) "" else "s"} to Health Connect"
            }
            Toast.makeText(this@HealthPermissionActivity, msg, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rationale = intent?.action?.let { it.contains("RATIONALE") || it.contains("PERMISSION_USAGE") } == true
        if (rationale) {
            setContentView(TextView(this).apply {
                setPadding(48, 96, 48, 48)
                textSize = 16f
                text = "LiftoDroid writes the strength workouts you log, on your phone or watch, to Health Connect: the " +
                    "session with one segment per set, every set's weight, reps and RPE (as a planned session), the heart " +
                    "rate and steps your watch measured, calories burned, and each rep's bar power from the rep counter. " +
                    "It doesn't read any of your health data, and nothing leaves your devices except your sets, which go " +
                    "to Liftosaur."
            })
            return
        }
        if (!HealthConnectWriter(this).isAvailable()) {
            Toast.makeText(this, "Install or update Health Connect first", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        request.launch(HealthConnectWriter.ALL_PERMISSIONS)
    }
}
