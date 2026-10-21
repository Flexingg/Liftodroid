package app.liftodroid.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.LocalShowExerciseImages
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent

private const val IMAGE_HOST = "https://www.liftosaur.com"

/** The API gives image paths relative to the site root. Absolute URLs pass through untouched. */
fun exerciseImageUrl(path: String?): String? = when {
    path.isNullOrBlank() -> null
    path.startsWith("http") -> path
    else -> IMAGE_HOST + (if (path.startsWith("/")) path else "/$path")
}

/** The list uses the "small" artwork; the full-screen view asks for the large one, and falls back to small if it's missing. */
internal fun largeImageUrl(url: String): String = url.replace("/small/", "/large/").replace("_small.", "_large.")

/**
 * Exercise illustration on a light tile (the artwork is dark-on-transparent, which would vanish on the dark
 * theme). Tap it to see it full screen. Draws nothing when the user turned images off in Settings or the exercise
 * has no picture, so callers can place it unconditionally and the layout just closes up.
 */
@Composable
fun ExerciseImage(path: String?, modifier: Modifier = Modifier, size: Dp = 56.dp, contentDescription: String? = null) {
    val url = exerciseImageUrl(path)
    if (url == null || !LocalShowExerciseImages.current) return
    var fullScreen by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .clickable(onClickLabel = "View full screen") { fullScreen = true },
    ) {
        AsyncImage(
            model = url,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(size).padding(4.dp),
        )
    }
    if (fullScreen) FullScreenImage(url, contentDescription) { fullScreen = false }
}

/** Edge-to-edge viewer. Tap anywhere (or the ✕) to close. */
@Composable
fun FullScreenImage(url: String, title: String?, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.94f)).clickable(onClickLabel = "Close") { onClose() }) {
            Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(28.dp)).background(Color.White)) {
                    SubcomposeAsyncImage(
                        model = largeImageUrl(url),
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(12.dp),
                        loading = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } },
                        // No large version for this exercise: show the small one rather than nothing.
                        error = { AsyncImage(model = url, contentDescription = title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) },
                        success = { SubcomposeAsyncImageContent() },
                    )
                }
                if (title != null) Text(title, style = Flow.type.titleMd, color = Color.White, modifier = Modifier.padding(top = 16.dp))
            }
            FlowTonalIconButton(
                Icons.Rounded.Close, "Close", onClose,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(16.dp),
                tint = Color.White,
            )
        }
    }
}
