package app.liftodroid.data

import app.liftodroid.data.remote.BarDto
import app.liftodroid.data.remote.EquipmentDto
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import app.liftodroid.data.remote.PlateDto
import app.liftodroid.domain.PlateCalculator
import app.liftodroid.domain.PlateCount
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EquipmentTest {
    private fun setup(json: String) = LiftoJson.parseToJsonElement(json) as JsonObject

    private val lbBarbell = EquipmentDto(
        id = "barbell", name = "Barbell",
        // The flat view says one thing; setup is what Liftosaur rounds with, so setup must win.
        bar = BarDto(lb = "45lb", kg = "20kg"), plates = listOf(PlateDto("20kg", 8)),
        setup = setup("""{"type":"plates","unit":"lb","base":45,"sides":2,"plates":[{"weight":45,"num":8},{"weight":25,"num":4},{"weight":10,"num":4},{"weight":5,"num":4},{"weight":2.5,"num":4}],"warmupPlates":[25,10]}"""),
    )

    @Test fun `setup wins over the flat view and keeps its unit`() {
        val s = Equipment.read(lbBarbell, WeightUnit.KG) as EquipmentSetup.Plates
        assertEquals(WeightUnit.LB, s.unit)
        assertEquals(45.0, s.base, 0.0)
        assertEquals(45.0 to 8, s.plates.first())
    }

    @Test fun `a kg workout in an lb gym loads real lb plates`() {
        val profile = Equipment.profile(Equipment.read(lbBarbell, WeightUnit.KG))!!
        val b = PlateCalculator.breakdown(Weight(100.0, WeightUnit.KG), profile)
        // 100 kg = 220.5 lb: 45 bar + 45 + 25 + 10 + 5 + 2.5 a side = 220 lb.
        assertEquals(listOf(45.0, 25.0, 10.0, 5.0, 2.5), b.perSide.map { it.weight.value })
        assertTrue(b.perSide.all { it.weight.unit == WeightUnit.LB })
        assertEquals(WeightUnit.KG, b.achieved.unit)
        assertEquals(99.79, b.achieved.value, 0.01)
        assertEquals("45 + 25 + 10 + 5 + 2.5 lb", app.liftodroid.ui.workout.plateText(b.perSide, WeightUnit.KG))
        assertEquals("45 + 25 + 10 + 5 + 2.5", app.liftodroid.ui.workout.plateText(b.perSide, WeightUnit.LB))
    }

    @Test fun `without a setup the flat fields are used, in the plates' unit`() {
        val flat = EquipmentDto(id = "barbell", bar = BarDto(lb = "45lb", kg = "20kg"), plates = listOf(PlateDto("20kg", 8), PlateDto("10kg", 4)))
        val s = Equipment.read(flat, WeightUnit.LB) as EquipmentSetup.Plates
        assertEquals(WeightUnit.KG, s.unit)
        assertEquals(20.0, s.base, 0.0)
    }

    @Test fun `stacks and racks become fixed weights`() {
        val stack = EquipmentDto(id = "cable", setup = setup("""{"type":"stack","unit":"kg","base":2.5,"ranges":[{"from":5,"to":20,"step":5}],"pullRatio":0.5}"""))
        val p = Equipment.profile(Equipment.read(stack, WeightUnit.KG))!!
        assertEquals(listOf(7.5, 12.5, 17.5, 22.5), p.fixed.map { it.value })
        assertEquals(12.5, PlateCalculator.breakdown(Weight(13.0, WeightUnit.KG), p).achieved.value, 0.0)
        val bands = EquipmentDto(id = "band", setup = setup("""{"type":"bands","unit":"lb","bands":[],"combine":true}"""))
        assertEquals(null, Equipment.profile(Equipment.read(bands, WeightUnit.LB)))
    }

    @Test fun `saving keeps setup fields the app doesn't edit`() {
        val edit = EquipmentSetup.Plates(WeightUnit.LB, 45.0, 2, listOf(45.0 to 10, 2.5 to 2))
        val out = Equipment.toSetupJson(edit, lbBarbell.setup)
        assertEquals("[25,10]", out["warmupPlates"].toString())
        assertEquals(10, out["plates"]!!.jsonArray[0].jsonObject["num"]!!.jsonPrimitive.content.toInt())
        assertEquals("lb", out["unit"]!!.jsonPrimitive.content)
    }

    @Test fun `saving puts the setup and refreshes the cached list`() = runTest {
        val server = FakeServer()
        val cache = FakeCacheDao()
        server.handler = { path, _ ->
            when {
                server.requests.last().first.startsWith("PUT") -> json("""{"data":{"equipment":{"id":"barbell","setup":{"type":"plates","unit":"kg","base":20,"sides":2,"plates":[]}}}}""")
                path == "gyms/g1/equipment" -> json("""{"data":{"gymId":"g1","equipment":[{"id":"barbell","setup":{"type":"plates","unit":"kg","base":20,"sides":2,"plates":[{"weight":25,"num":6}]}}]}}""")
                else -> error(path)
            }
        }
        val repo = InsightsRepository(server.api(), cache)
        repo.saveEquipment("g1", "barbell", Equipment.toSetupJson(EquipmentSetup.Plates(WeightUnit.KG, 20.0, 2, listOf(25.0 to 6)), null))
        val put = server.requests.first()
        assertEquals("PUT gyms/g1/equipment/barbell", put.first)
        assertTrue(put.second.contains("\"setup\":{\"type\":\"plates\",\"unit\":\"kg\",\"base\":20.0,\"sides\":2,\"plates\":[{\"weight\":25.0,\"num\":6}]}"))
        server.online = false // the workout reads the refreshed cache even offline
        val cached = repo.equipment("g1")
        assertEquals(PlateCount(Weight(25.0, WeightUnit.KG), 6), Equipment.profile(Equipment.read(cached["barbell"]!!, WeightUnit.KG))!!.plates.single())
    }
}
