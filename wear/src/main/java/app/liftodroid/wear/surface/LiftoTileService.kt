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
import androidx.wear.protolayout.material3.CardDefaults.filledVariantCardColors
import androidx.wear.protolayout.material3.ColorScheme
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textDataCard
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
 * The LiftoDroid tile (Material 3 Expressive ProtoLayout, the watch's dynamic colors): today's day and a Start
 * button; during a workout, the set you're on or when rest ends, with a button back into the workout.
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
            val (title, cardTitle, cardContent, button, colors) = when (s) {
                SurfaceState.NoKey -> Five("LiftoDroid", "Connect", "Open the app to add your Liftosaur key", "Open", filledVariantCardColors())
                is SurfaceState.Idle -> Five(
                    "Up next", s.next?.dayName ?: "No workout",
                    s.next?.let { n -> listOfNotNull(n.programName, "${n.entries.size} exercises").joinToString(" · ") } ?: "Pick a program in Liftosaur",
                    "Start", filledVariantCardColors(),
                )
                is SurfaceState.Lifting -> Five(
                    "Set ${s.done + 1} of ${s.total}", s.next?.exerciseName ?: "All sets done",
                    s.next?.let(::targetLine) ?: "Tap to finish", "Open", filledVariantCardColors(),
                )
                is SurfaceState.Resting -> Five(
                    "Resting", "Until " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.endsAtMs)),
                    s.next?.let { "Next · ${it.exerciseName}" } ?: "Next set", "Open",
                    CardColors(backgroundColor = 0xFF00504A.toInt().argb, titleColor = 0xFFD5FFF8.toInt().argb, contentColor = 0xFF5CDBCB.toInt().argb),
                )
            }
            primaryLayout(
                titleSlot = { text(title.layoutString) },
                mainSlot = {
                    textDataCard(
                        onClick = open,
                        modifier = LayoutModifier.contentDescription("$cardTitle. $cardContent"),
                        width = expand(), height = expand(), colors = colors,
                        title = { text(cardTitle.layoutString) },
                        content = { text(cardContent.layoutString) },
                    )
                },
                bottomSlot = {
                    textEdgeButton(onClick = open, modifier = LayoutModifier.contentDescription(button)) { text(button.layoutString) }
                },
            )
        }

    private data class Five<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)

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
