package app.liftodroid.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import java.util.Locale

/** Small rounded label: "Set 2 of 5", "Warm-up", "Superset A", "AMRAP". */
@Composable
fun Pill(text: String, tone: Tone, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(
        modifier = modifier.clip(CircleShape).background(tone.container).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = tone.accent, modifier = Modifier.size(12.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = tone.content, maxLines = 1)
    }
}

/**
 * A value on the set card: big numeral over a small unit. The selected one (the one the crown changes) sits in a
 * filled container with an outline, so "what will the crown do" is never a guess.
 */
@Composable
fun ValueBox(
    value: String,
    unit: String,
    selected: Boolean,
    onClick: () -> Unit,
    a11y: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.numeralMedium,
) {
    val s = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) s.primaryContainer else Color.Transparent)
            .then(if (selected) Modifier.border(2.dp, s.primary, RoundedCornerShape(20.dp)) else Modifier)
            .clickable(role = Role.Button, onClickLabel = "Adjust with crown", onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = a11y + if (selected) ", selected. Turn the crown to change." else "" }
            .padding(horizontal = 8.dp, vertical = 0.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(value, style = style, color = if (selected) s.onPrimaryContainer else s.onSurface, maxLines = 1)
        Text(
            unit, style = MaterialTheme.typography.labelSmall, maxLines = 1,
            color = if (selected) s.onPrimaryContainer else s.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
        )
    }
}

@Composable
fun HeartRate(heartRate: () -> Int?, modifier: Modifier = Modifier) {
    // Read here, so a new reading (every second or so) redraws this chip and nothing around it.
    val bpm = heartRate() ?: return
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(Icons.Rounded.Favorite, contentDescription = "Heart rate", tint = LiftoTones.Heart.accent, modifier = Modifier.size(12.dp))
        Text("$bpm", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun IconBadge(icon: ImageVector, tone: Tone, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(tone.container), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tone.accent, modifier = Modifier.size(size * 0.55f))
    }
}

@Composable
fun CenterText(text: String, style: TextStyle, color: Color = MaterialTheme.colorScheme.onSurface, maxLines: Int = 2, modifier: Modifier = Modifier) {
    Text(
        text, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = modifier,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

object Fmt {
    fun num(v: Double): String = Weight.formatNumber(v)
    fun weight(w: Weight?): String = w?.let { num(it.value) } ?: "—"
    fun weightWithUnit(w: Weight?): String = w?.takeIf { it.value > 0 }?.display() ?: "Bodyweight"
    fun unit(u: WeightUnit) = u.suffix

    fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0) + 999) / 1000
        return "%d:%02d".format(Locale.US, total / 60, total % 60)
    }

    fun elapsed(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(Locale.US, s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(Locale.US, s / 60, s % 60)
    }

    fun rpe(v: Double?): String = v?.let { if (it % 1.0 == 0.0) it.toInt().toString() else "%.1f".format(Locale.US, it) } ?: "—"
}
