package app.liftodroid.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.liftodroid.ui.theme.LocalShowExerciseImages
import coil.compose.AsyncImage

private const val IMAGE_HOST = "https://www.liftosaur.com"

/** The API gives image paths relative to the site root. Absolute URLs pass through untouched. */
fun exerciseImageUrl(path: String?): String? = when {
    path.isNullOrBlank() -> null
    path.startsWith("http") -> path
    else -> IMAGE_HOST + (if (path.startsWith("/")) path else "/$path")
}

/**
 * Exercise illustration on a light tile (the artwork is dark-on-transparent, which would vanish on the dark
 * theme). Draws nothing when the user turned images off in Settings or the exercise has no picture, so callers
 * can place it unconditionally and the layout just closes up.
 */
@Composable
fun ExerciseImage(path: String?, modifier: Modifier = Modifier, size: Dp = 56.dp, contentDescription: String? = null) {
    val url = exerciseImageUrl(path)
    if (url == null || !LocalShowExerciseImages.current) return
    Box(modifier.size(size).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(Color.White)) {
        AsyncImage(
            model = url,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(size).padding(4.dp),
        )
    }
}
