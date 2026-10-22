package app.liftodroid

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import app.liftodroid.ui.splash.AnimatedSplash
import app.liftodroid.ui.splash.SplashBackground
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.ui.shell.AppShell
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.theme.LocalShowExerciseImages

class MainActivity : ComponentActivity() {
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge so content runs under the floating glass chrome.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // The rest timer lives in a notification; without this permission it can't be seen from the lock screen.
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)

        val app = (application as LiftoDroidApp).container
        // Cold start only (not rotation or returning from the background), and never with animations turned off.
        val animationsOn = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        var splashPending = savedInstanceState == null && animationsOn
        setContent {
            val prefs by app.settings.prefs.collectAsStateWithLifecycle(initialValue = null)
            val splash by app.splash.collectAsStateWithLifecycle()
            LaunchedEffect(prefs != null) {
                // Which splash depends on the chosen icon, so wait for settings (a few ms) before starting it.
                if (splashPending && prefs != null) { app.splash.value = prefs!!.appIcon; splashPending = false }
            }
            FlowTheme(reduceTransparency = prefs?.reduceTransparency == true) {
                CompositionLocalProvider(LocalShowExerciseImages provides (prefs?.showExerciseImages ?: true)) {
                    Box(Modifier.fillMaxSize()) {
                        AppShell(app)
                        splash?.let { AnimatedSplash(it, onFinished = { app.splash.value = null }) }
                        // Until settings load, hold the splash colour so nothing flashes.
                        if (splashPending && prefs == null) Box(Modifier.fillMaxSize().background(SplashBackground))
                    }
                }
            }
        }
    }
}
