package app.liftodroid.ui.insights

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.liftograph.LgData
import app.liftodroid.domain.liftograph.LgPoint
import app.liftodroid.domain.liftograph.Liftograph
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.sin

/** The "Recovery & Fuel" dashboard (real Liftograph text) laid out and evaluated on the phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1600dp-xxhdpi")
class LiftographShotsTest {
    @get:Rule val compose = createComposeRule()

    private val text = """
// ## Recovery & Fuel
row {
  value / name: "Sleep hrs (7d avg)" / source: stats(sleep) / smooth: avg(7d) / compare: 1w / trend: 3m
  value / name: "Protein g (7d avg)" / source: stats(protein) / smooth: avg(7d) / compare: 1w / trend: 3m
  value / name: "Protein g/lb BW" / source: stats(protein) / smooth: avg(7d) / compare: 4w {~ point(round(value / bodyweight * 100) / 100) ~}
  value / name: "Calories (7d avg)" / source: stats(calories) / smooth: avg(7d) / compare: 1w / trend: 3m
}

// **Sleep vs training load** — does short sleep line up with your heavy weeks?
graph / range: 3m {
  name: "Sleep (hrs)" / source: stats(sleep) / group: avg(1w) / mark: bars / color: purple
  name: Weekly volume / source: workout / y: volume / group: sum(1w) / axis: right / color: red
}

// **Nightly sleep**
graph / range: 3m {
  name: Night / source: stats(sleep) / mark: dots / color: gray
  name: 7-day average / source: stats(sleep) / smooth: avg(7d) / color: purple
}

calendar / range: 3m
""".trimIndent()

    @Test fun recoveryAndFuel() {
        val zone = ZoneId.of("America/New_York")
        val now = Instant.parse("2026-12-01T15:00:00Z")
        val days = (0 until 100).map { now.minus(it.toLong(), ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS).plus(5, ChronoUnit.HOURS) }
        fun series(f: (Int) -> Double) = days.mapIndexed { i, t -> LgPoint(t, f(i)) }.sortedBy { it.t }
        val stats = mapOf(
            "sleep" to series { i -> 6.5 + 1.6 * sin(i / 5.0) + (i % 3) * 0.3 },
            "protein" to series { i -> 125 + 20 * sin(i / 4.0) },
            "calories" to series { i -> 2200 + 300 * sin(i / 6.0) },
            "weight" to listOf(LgPoint(now.minus(200, ChronoUnit.DAYS), 205.0)),
        )
        val history = (0 until 36).map { k ->
            val t = now.minus((k * 2.5).toLong(), ChronoUnit.DAYS)
            Liftohistory.parse(k.toLong(), "$t / duration: ${2400 + k * 60}s / exercises: {\n  Squat, Barbell / 5x5 ${185 + (k % 7) * 10}lb\n  Bench Press, Barbell / 5x5 ${135 + (k % 5) * 5}lb\n}")
        }
        val data = LgData(history, stats, WeightUnit.LB, Rm1Formula.EPLEY, zone, now = now)
        val doc = Liftograph.parse(text)
        compose.setContent {
            FlowTheme(dark = true) {
                LazyColumn(
                    Modifier.fillMaxSize().background(Flow.colors.bgBase).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(doc.blocks) { b -> LgBlockView(b, { null }, data, history) }
                }
            }
        }
        compose.onNodeWithText("Recovery & Fuel").assertExists()
        compose.onNodeWithText("Sleep vs training load", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/dashboard-recovery.png")
    }
}
