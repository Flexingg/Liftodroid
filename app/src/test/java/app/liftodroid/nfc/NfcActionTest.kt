package app.liftodroid.nfc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NfcActionTest {

    @Test
    fun `log set encodes and decodes uri accurately`() {
        val action = NfcAction.LogSet
        val uri = action.toUri()
        assertEquals("liftodroid", uri.scheme)
        assertEquals("nfc", uri.authority)
        assertEquals("log_set", uri.getQueryParameter("action"))

        val parsed = NfcAction.fromUri(uri)
        assertEquals(NfcAction.LogSet, parsed)
    }

    @Test
    fun `skip rest encodes and decodes uri accurately`() {
        val action = NfcAction.SkipRest
        val uri = action.toUri()
        assertEquals("skip_rest", uri.getQueryParameter("action"))

        val parsed = NfcAction.fromUri(uri)
        assertEquals(NfcAction.SkipRest, parsed)
    }

    @Test
    fun `adjust rest encodes delta seconds correctly`() {
        val action = NfcAction.AdjustRest(45)
        val uri = action.toUri()
        assertEquals("adjust_rest", uri.getQueryParameter("action"))
        assertEquals("45", uri.getQueryParameter("delta"))

        val parsed = NfcAction.fromUri(uri) as? NfcAction.AdjustRest
        assertNotNull(parsed)
        assertEquals(45, parsed?.deltaSec)
    }

    @Test
    fun `switch gym preserves profile name`() {
        val action = NfcAction.SwitchGym("Commercial Gym #2")
        val uri = action.toUri()
        assertEquals("switch_gym", uri.getQueryParameter("action"))
        assertEquals("Commercial Gym #2", uri.getQueryParameter("gym"))

        val parsed = NfcAction.fromUri(uri) as? NfcAction.SwitchGym
        assertNotNull(parsed)
        assertEquals("Commercial Gym #2", parsed?.gymProfile)
    }

    @Test
    fun `start workout encodes day name if present`() {
        val action = NfcAction.StartWorkout("Leg Day")
        val uri = action.toUri()
        assertEquals("start_workout", uri.getQueryParameter("action"))
        assertEquals("Leg Day", uri.getQueryParameter("day"))

        val parsed = NfcAction.fromUri(uri) as? NfcAction.StartWorkout
        assertNotNull(parsed)
        assertEquals("Leg Day", parsed?.dayName)
    }

    @Test
    fun `start exercise encodes exercise name`() {
        val action = NfcAction.StartExercise("Barbell Squat")
        val uri = action.toUri()
        assertEquals("start_exercise", uri.getQueryParameter("action"))
        assertEquals("Barbell Squat", uri.getQueryParameter("exercise"))

        val parsed = NfcAction.fromUri(uri) as? NfcAction.StartExercise
        assertNotNull(parsed)
        assertEquals("Barbell Squat", parsed?.exerciseName)
    }

    @Test
    fun `invalid scheme returns null`() {
        val uri = android.net.Uri.parse("https://liftosaur.com/nfc?action=log_set")
        assertNull(NfcAction.fromUri(uri))
    }

    @Test
    fun `ndef message wraps uri record`() {
        val action = NfcAction.SkipRest
        val ndef = action.toNdefMessage()
        assertEquals(1, ndef.records.size)
        val recordUri = ndef.records[0].toUri()
        assertEquals(action.toUri(), recordUri)
    }
}
