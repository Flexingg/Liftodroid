package app.liftodroid.data

import app.liftodroid.data.remote.HomeAssistantClient
import app.liftodroid.domain.LoadingProfile
import app.liftodroid.domain.PlateCount
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.barbell.BarbellDecision
import app.liftodroid.domain.barbell.BarbellSettings
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BarbellCameraTest {
    private val state = javaClass.classLoader!!.getResource("barbell_state.json")!!.readText()
    private val frameMs = 1_700_000_100_500L
    private val published = mutableListOf<Pair<String, String>>()
    private var auth: String? = null

    private val handler: io.ktor.client.engine.mock.MockRequestHandler = { req ->
        auth = req.headers[HttpHeaders.Authorization]
        val path = req.url.encodedPath
        when {
            path == "/api/services/mqtt/publish" -> {
                val body = Json.parseToJsonElement((req.body as TextContent).text).jsonObject
                published += body["topic"]!!.jsonPrimitive.content to body["payload"]!!.jsonPrimitive.content
                respond("[]", HttpStatusCode.OK)
            }
            path == "/api/states/sensor.barbell_camera_weight" -> respond(state, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            else -> respond("{}", HttpStatusCode.NotFound)
        }
    }

    private val gym = LoadingProfile(
        bar = Weight(45.0, WeightUnit.LB), multiplier = 2,
        plates = listOf(45.0 to 6, 25.0 to 2, 10.0 to 2, 5.0 to 2, 2.5 to 2).map { (p, n) -> PlateCount(Weight(p, WeightUnit.LB), n) },
    )

    private fun TestScope.camera(settings: BarbellSettings = BarbellSettings(enabled = true, autoApplyConfidence = 0.8)): BarbellCamera {
        // The mock answers on the test scheduler, so runCurrent() sees each request through.
        val engine = MockEngine(
            io.ktor.client.engine.mock.MockEngineConfig().apply {
                dispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)
                addHandler(handler)
            },
        )
        val ha = HomeAssistantClient(engine, { "http://ha.local:8123/" }, { "secret-token" })
        return BarbellCamera(ha, MutableStateFlow(settings to "sensor.barbell_camera_weight"), backgroundScope, now = { frameMs + 5_000 })
    }

    @Test fun `a barbell set arms the camera with the plan and Liftosaur's plates, then applies what it sees`() = runTest {
        val cam = camera()
        cam.setContext("set-7", "Squat", Weight(225.0, WeightUnit.LB), gym, isBarbell = true)
        runCurrent()
        val arm = published.first { it.first == BarbellCamera.TOPIC_ARM }.second
        val body = Json.parseToJsonElement(arm).jsonObject
        assertEquals("set-7", body["set_id"]!!.jsonPrimitive.content)
        assertEquals(225.0, body["expected"]!!.jsonPrimitive.content.toDouble(), 0.0)
        assertEquals(45.0, body["bar"]!!.jsonPrimitive.content.toDouble(), 0.0)
        assertEquals("lb", body["unit"]!!.jsonPrimitive.content)
        assertTrue(arm.contains("\"count\":6"))
        assertEquals("Bearer secret-token", auth)

        assertTrue(cam.ui.value.decision.toString(), cam.ui.value.decision is BarbellDecision.AutoApply)
        assertEquals(Weight(245.0, WeightUnit.LB), cam.weightFor("set-7"))
        assertNull("another set gets nothing", cam.weightFor("set-8"))
    }

    @Test fun `keeping the plan undoes an automatic change`() = runTest {
        val cam = camera()
        cam.setContext("set-7", "Squat", Weight(225.0, WeightUnit.LB), gym, isBarbell = true)
        runCurrent()
        cam.choose(BarbellUi.Choice.KEEP_PLANNED)
        assertNull(cam.weightFor("set-7"))
    }

    @Test fun `when it asks, nothing changes until the lifter says use`() = runTest {
        val cam = camera(BarbellSettings(enabled = true, autoApplyConfidence = null))
        cam.setContext("set-7", "Squat", Weight(225.0, WeightUnit.LB), gym, isBarbell = true)
        runCurrent()
        assertTrue(cam.ui.value.decision is BarbellDecision.Ask)
        assertNull(cam.weightFor("set-7"))
        cam.choose(BarbellUi.Choice.USE_CAMERA)
        assertEquals(Weight(245.0, WeightUnit.LB), cam.weightFor("set-7"))
    }

    @Test fun `the reading of the bar before a set was logged doesn't carry over`() = runTest {
        val cam = camera()
        cam.onSetLogged() // logged at frame + 5 s: the frame is from before
        cam.setContext("set-8", "Squat", Weight(225.0, WeightUnit.LB), gym, isBarbell = true)
        runCurrent()
        assertTrue(cam.ui.value.decision is BarbellDecision.Watching)
        assertNull(cam.weightFor("set-8"))
    }

    @Test fun `other lifts switch it off and disarm the camera`() = runTest {
        val cam = camera()
        cam.setContext("set-7", "Squat", Weight(225.0, WeightUnit.LB), gym, isBarbell = true)
        runCurrent()
        cam.setContext("set-9", "Lat Pulldown", Weight(120.0, WeightUnit.LB), null, isBarbell = false)
        runCurrent()
        assertEquals(BarbellDecision.Off, cam.ui.value.decision)
        assertTrue(published.any { it.first == BarbellCamera.TOPIC_DISARM })
        val polls = published.size
        advanceTimeBy(10_000)
        assertEquals("nothing runs on other lifts", polls, published.size)
    }

    @Test fun `switched off in settings, it never calls Home Assistant`() = runTest {
        val cam = camera(BarbellSettings(enabled = false))
        cam.setContext("set-7", "Squat", Weight(225.0, WeightUnit.LB), gym, isBarbell = true)
        runCurrent()
        assertEquals(BarbellDecision.Off, cam.ui.value.decision)
        assertTrue(published.isEmpty())
    }

    @Test fun `image entity is only fetched when the frame timestamp changes`() = runTest {
        var imageFetches = 0
        val engine = MockEngine(
            io.ktor.client.engine.mock.MockEngineConfig().apply {
                dispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)
                addHandler { req ->
                    when (req.url.encodedPath) {
                        "/api/services/mqtt/publish" -> respond("[]", HttpStatusCode.OK)
                        "/api/states/sensor.barbell_camera_weight" ->
                            respond(state, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                        "/api/states/image.barbell_camera_last_reading" -> {
                            imageFetches++
                            respond(
                                """{"attributes":{"entity_picture":"/api/image_proxy/image.barbell_camera_last_reading?token=abc"}}""",
                                HttpStatusCode.OK,
                                headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }
                        else -> respond("{}", HttpStatusCode.NotFound)
                    }
                }
            },
        )
        val ha = HomeAssistantClient(engine, { "http://ha.local:8123/" }, { "secret-token" })
        val cam = BarbellCamera(
            ha,
            MutableStateFlow(BarbellSettings(enabled = true) to "sensor.barbell_camera_weight"),
            backgroundScope,
            now = { frameMs + 5_000 },
        )
        cam.setContext("set-7", "Squat", Weight(225.0, WeightUnit.LB), gym, isBarbell = true)
        runCurrent()
        assertEquals(1, imageFetches)
        assertEquals("http://ha.local:8123/api/image_proxy/image.barbell_camera_last_reading?token=abc", cam.ui.value.imageUrl)

        advanceTimeBy(6_500)
        runCurrent()
        assertEquals("unchanged frame_timestamp should reuse cached image URL", 1, imageFetches)
    }
}
