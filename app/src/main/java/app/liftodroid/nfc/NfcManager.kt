package app.liftodroid.nfc

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import app.liftodroid.AppContainer
import app.liftodroid.data.remote.CompletedSet
import kotlinx.coroutines.flow.first

sealed interface NfcWriteResult {
    data object Success : NfcWriteResult
    data class Error(val message: String) : NfcWriteResult
}

class NfcManager(private val context: Context) {

    private val adapter: NfcAdapter? get() = NfcAdapter.getDefaultAdapter(context)

    val isAvailable: Boolean get() = adapter != null
    val isEnabled: Boolean get() = adapter?.isEnabled == true

    /**
     * Enables foreground dispatch so that when an NFC tag is tapped while the app is in the
     * foreground (e.g. while on the NFC writer screen), this Activity receives the tag directly.
     */
    fun enableForegroundDispatch(activity: Activity) {
        val nfc = adapter ?: return
        if (!nfc.isEnabled) return

        val intent = Intent(activity, activity.javaClass).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            activity,
            0,
            intent,
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val filters = arrayOf(
            IntentFilter(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
                addDataScheme(NfcAction.SCHEME)
            },
            IntentFilter(NfcAdapter.ACTION_TAG_DISCOVERED),
            IntentFilter(NfcAdapter.ACTION_TECH_DISCOVERED),
        )

        nfc.enableForegroundDispatch(activity, pendingIntent, filters, null)
    }

    fun disableForegroundDispatch(activity: Activity) {
        adapter?.disableForegroundDispatch(activity)
    }

    /**
     * Writes an [NfcAction] onto a physical NFC [Tag] using NDEF.
     */
    fun writeAction(tag: Tag, action: NfcAction): NfcWriteResult {
        val message = action.toNdefMessage()
        val messageBytes = message.toByteArray()

        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return try {
                ndef.connect()
                if (!ndef.isWritable) {
                    return NfcWriteResult.Error("Tag is read-only")
                }
                if (ndef.maxSize < messageBytes.size) {
                    return NfcWriteResult.Error("Tag capacity too small (${ndef.maxSize} bytes, needed ${messageBytes.size})")
                }
                ndef.writeNdefMessage(message)
                NfcWriteResult.Success
            } catch (e: Exception) {
                NfcWriteResult.Error(e.localizedMessage ?: "Failed to write NDEF tag")
            } finally {
                runCatching { ndef.close() }
            }
        }

        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            return try {
                formatable.connect()
                formatable.format(message)
                NfcWriteResult.Success
            } catch (e: Exception) {
                NfcWriteResult.Error(e.localizedMessage ?: "Failed to format and write tag")
            } finally {
                runCatching { formatable.close() }
            }
        }

        return NfcWriteResult.Error("Unsupported tag type: NDEF is not supported on this NFC chip")
    }

    /**
     * Executes the given [NfcAction] against the current app container state.
     * Returns a human-friendly confirmation message.
     */
    suspend fun executeAction(container: AppContainer, action: NfcAction): String {
        return when (action) {
            is NfcAction.LogSet -> {
                val active = container.workouts.active.first()
                if (active == null) {
                    container.haptics.reject()
                    return "No active workout to log set for"
                }
                val next = active.workout.entries.firstNotNullOfOrNull { e ->
                    e.sets.firstOrNull { it.completed == null }?.let { s -> e to s }
                }
                if (next == null) {
                    container.haptics.reject()
                    return "All sets completed in this workout!"
                }
                val (entry, set) = next
                val completed = CompletedSet(
                    reps = set.reps ?: 1,
                    weight = set.weight,
                    rpe = null,
                )
                val restSec = container.settings.prefs.first().rest.autoRestFor(set.timer)
                container.workouts.logSet(set.setId, entry.entryId, completed, restSec)
                container.haptics.setLogged()
                "Logged set for ${entry.name}"
            }
            is NfcAction.SkipRest -> {
                container.workouts.skipRest()
                container.haptics.restOver()
                "Rest timer skipped"
            }
            is NfcAction.AdjustRest -> {
                container.workouts.adjustRest(action.deltaSec)
                container.haptics.countdownTick(2)
                if (action.deltaSec >= 0) "+${action.deltaSec}s rest added" else "${action.deltaSec}s rest adjusted"
            }
            is NfcAction.SwitchGym -> {
                container.settings.setActiveGymProfile(action.gymProfile)
                container.equipmentVersion.value += 1
                container.haptics.setLogged()
                "Switched gym profile to ${action.gymProfile}"
            }
            is NfcAction.StartWorkout -> {
                val active = container.workouts.active.first()
                if (active != null) {
                    container.haptics.setLogged()
                    "Workout already in progress"
                } else {
                    val next = container.workouts.next()
                    if (next != null) {
                        container.workouts.start(next)
                        container.haptics.personalRecord()
                        "Started ${next.dayName ?: "workout"}"
                    } else {
                        container.haptics.reject()
                        "No workout scheduled"
                    }
                }
            }
            is NfcAction.StartExercise -> {
                container.haptics.setLogged()
                "Exercise selected: ${action.exerciseName}"
            }
        }
    }
}
