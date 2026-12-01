package app.liftodroid.wear

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import androidx.wear.ambient.AmbientLifecycleObserver
import app.liftodroid.wear.ui.LiftoWearNav
import app.liftodroid.wear.ui.WearViewModel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: WearViewModel by viewModels()
    private val ambient = mutableStateOf(false)

    /**
     * Always-on: during a workout the app stays on screen in ambient mode (rest shows "until 10:42") instead of
     * falling back to the watch face, so a glance tells you where you are.
     */
    private val ambientObserver by lazy {
        AmbientLifecycleObserver(this, object : AmbientLifecycleObserver.AmbientLifecycleCallback {
            override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) { ambient.value = true }
            override fun onExitAmbient() { ambient.value = false }
            override fun onUpdateAmbient() = Unit
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(ambientObserver)
        lifecycleScope.launch {
            combine(vm.active, vm.prefs) { a, p -> a != null && p?.keepScreenOn == true }.collect { on ->
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        setContent { LiftoWearNav(vm, ambient.value) }
    }

    override fun onResume() {
        super.onResume()
        // Mid-workout the outbox and Room are the truth; a server round-trip on every wrist raise just costs frames.
        if (vm.active.value == null) vm.refreshUpNext()
    }
}
