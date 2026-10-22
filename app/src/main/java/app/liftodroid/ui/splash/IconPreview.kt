package app.liftodroid.ui.splash

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import app.liftodroid.R
import app.liftodroid.domain.AppIcon

val AppIcon.mipmap: Int
    get() = when (this) {
        AppIcon.PLATE -> R.mipmap.ic_icon_plate
        AppIcon.LIFT -> R.mipmap.ic_icon_lift
        AppIcon.FLOW -> R.mipmap.ic_icon_flow
    }

/**
 * The icon exactly as the launcher draws it: the platform renders the adaptive icon, masked to this device's icon
 * shape. (Compose's own vector loader draws some of these layers differently.)
 */
@Composable
fun LauncherIcon(icon: AppIcon, size: Dp = 56.dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bitmap = remember(icon, px) { ContextCompat.getDrawable(context, icon.mipmap)!!.toBitmap(px, px).asImageBitmap() }
    Image(bitmap, contentDescription = "${icon.label} icon", modifier = modifier.size(size))
}
