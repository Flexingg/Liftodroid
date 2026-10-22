package app.liftodroid.ui.splash

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import app.liftodroid.domain.AppIcon

/**
 * Swaps the launcher icon by enabling one manifest activity-alias and disabling the others. Launchers can take a few
 * seconds to notice, and some drop a home-screen shortcut to the old icon; the app itself keeps running.
 */
object IconSwitcher {
    fun apply(context: Context, icon: AppIcon) {
        val pm = context.packageManager
        // Enable the new one first, so there's never a moment with no launcher entry at all.
        val ordered = listOf(icon) + AppIcon.entries.filter { it != icon }
        for (i in ordered) {
            val state = if (i == icon) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            // Alias class names resolve against the code's package, which differs from packageName on suffixed builds.
            val component = ComponentName(context.packageName, app.liftodroid.MainActivity::class.java.name.substringBeforeLast('.') + i.alias)
            if (pm.getComponentEnabledSetting(component) != state) {
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
