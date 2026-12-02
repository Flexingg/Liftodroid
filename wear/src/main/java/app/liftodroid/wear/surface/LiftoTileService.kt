package app.liftodroid.wear.surface

import android.content.Context
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Layout
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.TimelineBuilders.TimelineEntry
import androidx.wear.protolayout.material3.CardColors
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.card
import androidx.wear.protolayout.modifiers.background
import androidx.wear.protolayout.modifiers.clip
import app.liftodroid.domain.Weight
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.types.argb
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import app.liftodroid.wear.MainActivity
import app.liftodroid.wear.ui.targetLine
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.guava.future
import java.text.DateFormat
import java.util.Date

/**
 * The LiftoDroid tile (Material 3 Expressive ProtoLayout, the watch's dynamic colors), in small type so it says
 * something at a glance: the next day with its exercises (sets × reps, top weight) and a Start button; during a
 * workout, the set you're on, its target and progress; while resting, when rest ends and what comes next.
 */
class LiftoTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> = scope.future {
        val state = WearSurfaces.state(applicationContext)
        val root = layout(applicationContext, requestParams.deviceConfiguration, state)
        TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(if (state is SurfaceState.Idle || state is SurfaceState.NoKey) 30 * 60_000L else 60_000L)
            .setTileTimeline(Timeline.Builder().addTimelineEntry(TimelineEntry.Builder().setLayout(Layout.Builder().setRoot(root).build()).build()).build())
            .build()
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        scope.future { ResourceBuilders.Resources.Builder().setVersion(RESOURCES_VERSION).build() }

    internal fun layout(context: Context, device: DeviceParameters, s: SurfaceState): LayoutElementBuilders.LayoutElement =
        materialScope(context = context, deviceConfiguration = device, allowDynamicTheme = true, defaultColorScheme = Fallback) {
            val open = launch(context, "open")
            val c = glance(s)
            val accent = if (s is SurfaceState.Resting) RestColors else null
            primaryLayout(
                titleSlot = { text(c.title.layoutString, typography = Typography.LABEL_MEDIUM) },
                mainSlot = {
                    card(
                        onClick = open,
                        modifier = LayoutModifier.contentDescription(c.spoken)
                            .background(accent?.backgroundColor ?: colorScheme.surfaceContainer).clip(shapes.large),
                        width = expand(), height = expand(),
                    ) {
                        val column = LayoutElementBuilders.Column.Builder()
                            .setWidth(expand())
                            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
                        // Small type throughout so the whole session fits: what it is, then each exercise on a line
                        column.addContent(line(c.header, Typography.TITLE_SMALL, accent?.titleColor ?: colorScheme.onSurface))
                        c.sub?.let { column.addContent(line(it, Typography.LABEL_SMALL, accent?.contentColor ?: colorScheme.primary)) }
                        if (c.rows.isNotEmpty()) column.addContent(Spacer.Builder().setHeight(dp(4f)).build())
                        c.rows.forEach { column.addContent(line(it, Typography.BODY_SMALL, accent?.titleColor ?: colorScheme.onSurfaceVariant)) }
                        column.build()
                    }
                },
                bottomSlot = {
                    textEdgeButton(onClick = open, modifier = LayoutModifier.contentDescription(c.button)) { text(c.button.layoutString) }
                },
            )
        }

    private fun androidx.wear.protolayout.material3.MaterialScope.line(value: String, typography: Int, color: androidx.wear.protolayout.types.LayoutColor) =
        text(
            value.layoutString, typography = typography, color = color, maxLines = 1,
            alignment = LayoutElementBuilders.TEXT_ALIGN_START, overflow = LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END,
        )

    /** What the tile says: a short title, the card's header and sub-line, up to [MAX_ROWS] detail lines, and the button. */
    internal data class Glance(val title: String, val header: String, val sub: String?, val rows: List<String>, val button: String) {
        val spoken get() = (listOf(header) + listOfNotNull(sub) + rows).joinToString(". ")
    }

    internal fun glance(s: SurfaceState): Glance = when (s) {
        SurfaceState.NoKey -> Glance("LiftoDroid", "Connect", "Open the app to add your Liftosaur key", emptyList(), "Open")
        is SurfaceState.Idle -> {
            val w = s.next
            if (w == null) Glance("Up next", "No workout", "Pick a program in Liftosaur", emptyList(), "Open")
            else {
                val shown = w.entries.take(MAX_ROWS - if (w.entries.size > MAX_ROWS) 1 else 0)
                val more = w.entries.size - shown.size
                Glance(
                    title = "Up next",
                    header = w.dayName ?: "Next workout",
                    sub = listOfNotNull(w.programName, "${w.entries.size} exercises").joinToString(" · "),
                    rows = shown.map(::exerciseLine) + listOfNotNull(if (more > 0) "+$more more" else null),
                    button = "Start",
                )
            }
        }
        is SurfaceState.Lifting -> {
            val n = s.next
            Glance(
                title = "${s.done} of ${s.total} sets",
                header = n?.exerciseName ?: "All sets done",
                sub = n?.let(::targetLine) ?: "Tap to finish",
                rows = listOfNotNull(
                    n?.let { "Set ${it.number} of ${it.count}" + if (it.isWarmup) " · warm-up" else "" },
                    s.workout.dayName,
                ),
                button = "Open",
            )
        }
        is SurfaceState.Resting -> {
            val n = s.next
            Glance(
                title = "Resting",
                header = "Until " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.endsAtMs)),
                sub = n?.let { "Next · ${it.exerciseName}" } ?: "Next set",
                rows = listOfNotNull(n?.let(::targetLine), n?.let { "Set ${it.number} of ${it.count}" }),
                button = "Open",
            )
        }
    }

    /** "Squat  3×5 · 100 kg": working sets × reps (of the first set, "+" when it's AMRAP) and the heaviest weight. */
    private fun exerciseLine(e: app.liftodroid.data.remote.EntryDto): String {
        val sets = e.sets
        if (sets.isEmpty()) return e.name
        val first = sets.first()
        val reps = first.reps?.let { "${sets.size}×$it" + if (sets.any { s -> s.isAmrap }) "+" else "" } ?: "${sets.size} sets"
        val top = sets.mapNotNull { Weight.parse(it.weight) }.filter { it.value > 0 }.maxOrNull()
        return e.name + "  " + reps + (top?.let { " · ${it.display()}" } ?: "")
    }

    private fun launch(context: Context, id: String): Clickable = Clickable.Builder()
        .setId(id)
        .setOnClick(
            ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(ActionBuilders.AndroidActivity.Builder().setPackageName(context.packageName).setClassName(MainActivity::class.java.name).build())
                .build(),
        )
        .build()

    companion object {
        private const val RESOURCES_VERSION = "1"
        private const val MAX_ROWS = 4
        private val RestColors = CardColors(backgroundColor = 0xFF00504A.toInt().argb, titleColor = 0xFFD5FFF8.toInt().argb, contentColor = 0xFF5CDBCB.toInt().argb)
        private val Fallback = ColorScheme(
            primary = 0xFFCDBDFF.toInt().argb, primaryContainer = 0xFF4F2BB8.toInt().argb, onPrimary = 0xFF32128F.toInt().argb,
            onPrimaryContainer = 0xFFE8DDFF.toInt().argb, secondary = 0xFFCAC3DC.toInt().argb, secondaryContainer = 0xFF494458.toInt().argb,
            onSecondary = 0xFF322E41.toInt().argb, onSecondaryContainer = 0xFFE7DFF8.toInt().argb, tertiary = 0xFFEEB8C8.toInt().argb,
            tertiaryContainer = 0xFF633B48.toInt().argb, onTertiary = 0xFF4A2532.toInt().argb, onTertiaryContainer = 0xFFFFD9E3.toInt().argb,
            surfaceContainerLow = 0xFF141218.toInt().argb, surfaceContainer = 0xFF211F26.toInt().argb, surfaceContainerHigh = 0xFF2B2930.toInt().argb,
            onSurface = 0xFFE6E0E9.toInt().argb, onSurfaceVariant = 0xFFCAC4D0.toInt().argb, outline = 0xFF948F99.toInt().argb,
            outlineVariant = 0xFF49454E.toInt().argb, background = 0xFF000000.toInt().argb, onBackground = 0xFFE6E0E9.toInt().argb,
            error = 0xFFFFB4AB.toInt().argb, errorContainer = 0xFF93000A.toInt().argb, onError = 0xFF690005.toInt().argb,
            onErrorContainer = 0xFFFFDAD6.toInt().argb,
        )
    }
}
