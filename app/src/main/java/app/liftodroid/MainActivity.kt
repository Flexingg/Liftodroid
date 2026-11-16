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
import app.liftodroid.nfc.NfcAction
import app.liftodroid.nfc.NfcWriteResult
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.theme.LocalShowExerciseImages
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    /** Bluetooth is what lets the app reach your AirPods' motion sensors; the tracker retries once it's granted. */
    private val askBluetooth = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        (application as LiftoDroidApp).container.tracker.permissionVersion.value++
    }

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
        if (Build.VERSION.SDK_INT >= 31) {
            lifecycleScope.launch {
                app.bluetoothPermissionRequests.collect { askBluetooth.launch(Manifest.permission.BLUETOOTH_CONNECT) }
            }
        }
        lifecycleScope.launch {
            app.toastMessage.collect { msg ->
                if (!msg.isNullOrBlank()) {
                    android.widget.Toast.makeText(this@MainActivity, msg, android.widget.Toast.LENGTH_SHORT).show()
                    app.toastMessage.value = null
                }
            }
        }
        // Cold start only (not rotation or returning from the background), and never with animations turned off.
        val animationsOn = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        var splashPending = savedInstanceState == null && animationsOn
        handleNfcIntent(intent)
        handleQuestIntent(intent)

        setContent {
            val prefs by app.settings.prefs.collectAsStateWithLifecycle(initialValue = null)
            val splash by app.splash.collectAsStateWithLifecycle()
            LaunchedEffect(prefs != null) {
                // Settings decide the theme behind the splash, so start it once they've loaded (a few ms).
                if (splashPending && prefs != null) { app.splash.value = true; splashPending = false }
            }
            FlowTheme(reduceTransparency = prefs?.reduceTransparency == true) {
                CompositionLocalProvider(LocalShowExerciseImages provides (prefs?.showExerciseImages ?: true)) {
                    Box(Modifier.fillMaxSize()) {
                        AppShell(app)
                        if (splash) AnimatedSplash(onFinished = { app.splash.value = false })
                        // Until settings load, hold the splash colour so nothing flashes.
                        if (splashPending && prefs == null) Box(Modifier.fillMaxSize().background(SplashBackground))
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = (application as? LiftoDroidApp)?.container
        app?.nfc?.enableForegroundDispatch(this)
    }

    override fun onPause() {
        super.onPause()
        val app = (application as? LiftoDroidApp)?.container
        app?.nfc?.disableForegroundDispatch(this)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNfcIntent(intent)
        handleQuestIntent(intent)
    }

    /** A Pushup Quest reminder was tapped: open the Quest tab. */
    private fun handleQuestIntent(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra(app.liftodroid.quest.QuestNudges.EXTRA_OPEN_QUEST, false) == true) {
            (application as LiftoDroidApp).container.openQuest.value = true
        }
    }

    private fun handleNfcIntent(intent: android.content.Intent?) {
        intent ?: return
        val app = (application as? LiftoDroidApp)?.container ?: return
        val pendingWrite = app.pendingNfcWrite.value

        val tag = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(android.nfc.NfcAdapter.EXTRA_TAG, android.nfc.Tag::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(android.nfc.NfcAdapter.EXTRA_TAG)
        }

        if (tag != null && pendingWrite != null) {
            val res = app.nfc.writeAction(tag, pendingWrite)
            when (res) {
                is NfcWriteResult.Success -> {
                    app.haptics.personalRecord()
                    app.nfcWriteSuccess.value = true
                    android.widget.Toast.makeText(this, "Tag written successfully!", android.widget.Toast.LENGTH_SHORT).show()
                }
                is NfcWriteResult.Error -> {
                    app.haptics.reject()
                    android.widget.Toast.makeText(this, "NFC Error: ${res.message}", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            return
        }

        val action = NfcAction.fromIntent(intent) ?: return
        lifecycleScope.launch {
            val msg = app.nfc.executeAction(app, action)
            android.widget.Toast.makeText(this@MainActivity, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}
