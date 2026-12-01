package app.liftodroid.domain.liftograph

import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class LiftographTest {
    /** A real dashboard ("Recovery & Fuel"), verbatim. */
    private val recovery = """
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

// **Session length** (minutes; sessions left open over 3 hours are skipped)
graph / range: 3m {
  name: Minutes / source: workout / mark: dots / color: blue {~ if (duration < 180) { point(duration) } ~}
  name: 5-session average / source: workout / smooth: avg(5) / color: gray {~ if (duration < 180) { point(duration) } ~}
}
""".trimIndent()

    private val zone = ZoneId.of("America/New_York")
    private val now = Instant.parse("2026-12-01T15:00:00Z")

    // Real nightly sleep (minutes), newest first, timestamped at local midnight of the wake day.
    private val sleepMin = listOf(
        "2026-12-01" to 372, "2026-11-30" to 386, "2026-11-29" to 400, "2026-11-28" to 192, "2026-11-27" to 418,
        "2026-11-26" to 399, "2026-11-25" to 518, "2026-11-24" to 518, "2026-11-23" to 682, "2026-11-22" to 406,
        "2026-11-21" to 551, "2026-11-20" to 736, "2026-11-19" to 560, "2026-11-18" to 540, "2026-11-17" to 922,
    )
    private val sleep = sleepMin.map { (d, m) -> LgPoint(Instant.parse("${d}T05:00:00Z"), LiftographEval.measurementValue("sleep", "${m}min", WeightUnit.LB)!!) }.sortedBy { it.t }

    @Test
    fun `parses layout, captions, scripts`() {
        val doc = Liftograph.parse(recovery)
        assertEquals(3, doc.blocks.size) // the row (captioned by the heading right above it), two graphs
        val row = doc.blocks[0]
        assertEquals("## Recovery & Fuel", row.caption)
        assertTrue(row.isRow)
        assertEquals(4, row.items.size)
        val bw = row.items[2] as LgWidget.Value
        assertEquals("Protein g/lb BW", bw.series.name)
        assertEquals("point(round(value / bodyweight * 100) / 100)", bw.series.script)
        val g = doc.blocks[1].items.single() as LgWidget.Graph
        assertTrue(g.caption!!.startsWith("**Sleep vs training load**"))
        assertEquals(LgDur(3, 'm'), g.range)
        assertEquals("bars", g.series[0].mark)
        assertEquals("right", g.series[1].axis)
        assertEquals(LgAgg("sum", LgDur(1, 'w')), g.series[1].group)
        val session = doc.blocks[2].items.single() as LgWidget.Graph
        assertEquals("if (duration < 180) { point(duration) }", session.series[0].script)
    }

    @Test
    fun `sleep tile matches the Liftosaur app`() {
        val doc = Liftograph.parse(recovery)
        val tile = doc.blocks[0].items[0] as LgWidget.Value
        val r = LiftographEval.value(tile, LgData(emptyList(), mapOf("sleep" to sleep), WeightUnit.LB, Rm1Formula.EPLEY, zone, now = now))
        assertEquals(6.39, r.value!!, 0.01) // the app: 6.4 h
        assertEquals(-3.12, r.delta!!, 0.01) // the app: ▼ 3.1 h vs 1w
        assertTrue(r.trend.size >= 7)
    }

    @Test
    fun `script over stats with bodyweight`() {
        val doc = Liftograph.parse(recovery)
        val tile = doc.blocks[0].items[2] as LgWidget.Value
        val protein = (0 until 10).map { LgPoint(Instant.parse("2026-11-2${it}T05:00:00Z").plusSeconds(0), 120.0) }
        val weight = listOf(LgPoint(Instant.parse("2026-11-01T12:00:00Z"), 200.0))
        val r = LiftographEval.value(tile, LgData(emptyList(), mapOf("protein" to protein, "weight" to weight), WeightUnit.LB, Rm1Formula.EPLEY, zone, now = now))
        assertEquals(0.6, r.value!!, 0.001)
        assertNull(r.delta?.takeIf { it != 0.0 } )
    }

    @Test
    fun `weekly bars and filtered script series from history`() {
        val recs = listOf(
            Liftohistory.parse(1, "2026-11-23T15:00:00Z / duration: 3600s / exercises: {\n  Squat, Barbell / 3x5 200lb\n}"),
            Liftohistory.parse(2, "2026-11-25T15:00:00Z / duration: 14400s / exercises: {\n  Bench Press, Barbell / 3x5 150lb\n}"),
            Liftohistory.parse(3, "2026-11-30T15:00:00Z / duration: 2700s / exercises: {\n  Squat, Barbell / 3x5 205lb\n}"),
        )
        val d = LgData(recs, emptyMap(), WeightUnit.LB, Rm1Formula.EPLEY, zone, now = now)
        val doc = Liftograph.parse(recovery)
        val volume = (doc.blocks[1].items.single() as LgWidget.Graph).series[1]
        val pts = LiftographEval.series(volume, d)
        assertEquals(listOf(5250.0, 3075.0), pts.map { it.y }) // week of Nov 23 (Mon) has two sessions
        val minutes = (doc.blocks[2].items.single() as LgWidget.Graph).series[0]
        assertEquals(listOf(60.0, 45.0), LiftographEval.series(minutes, d).map { it.y }) // the 4-hour session is skipped
        val e1rm = LiftographEval.series(LgSeries(source = LgSource("exercise", listOf("Squat")), y = "e1rm"), d)
        assertEquals(2, e1rm.size)
        assertNotNull(e1rm.last().y)
    }

    @Test
    fun `text blocks, rows with text, continuations and quoting`() {
        val doc = Liftograph.parse(
            """
            // **Hello**

            row {
              // A note
              // in a row

              value / name: "A / B" / source: stats(weight) \
                / compare: 4w
            }
            calendar / range: 6m
            /// hidden
            muscles / range: 7d / show: map
            """.trimIndent(),
        )
        assertEquals("**Hello**", (doc.blocks[0].items.single() as LgWidget.Text).markdown)
        val row = doc.blocks[1]
        assertTrue(row.items[0] is LgWidget.Text)
        val v = row.items[1] as LgWidget.Value
        assertEquals("A / B", v.series.name)
        assertEquals(LgDur(4, 'w'), v.compare)
        assertTrue(doc.blocks[2].items.single() is LgWidget.Calendar)
        assertTrue(doc.blocks[3].items.single() is LgWidget.Muscles)
    }

    @Test(expected = LgUnsupported::class)
    fun `unsupported presets say so instead of guessing`() {
        LiftographEval.series(LgSeries(source = LgSource("workout"), y = "muscleSets(chest)"), LgData(listOf(Liftohistory.parse(1, "2026-11-23T15:00:00Z / exercises: {\n  Squat / 1x5 100lb\n}")), emptyMap(), WeightUnit.LB, Rm1Formula.EPLEY, zone, now = now))
    }
}
