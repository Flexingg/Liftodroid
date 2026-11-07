package app.liftodroid.sensor.garmin

import java.util.UUID

/**
 * Constants for the Garmin Fitness Device Interface (GFDI) over Bluetooth Low Energy.
 */
object GarminConstants {
    /** Garmin base UUID template: 6A4E{:04X}-667B-11E3-949A-0800200C9A66 */
    const val UUID_PATTERN = "6a4e%04x-667b-11e3-949a-0800200c9a66"

    /** Primary GATT Service UUID for Garmin wearables */
    val SERVICE_UUID: UUID = UUID.fromString("6a4e2800-667b-11e3-949a-0800200c9a66")

    /** Standard Client Characteristic Configuration Descriptor (CCCD) */
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    /** Proprietary RX characteristic UUID range: 0x2810 to 0x2814 */
    val RX_UUID_RANGE = 0x2810..0x2814
    /** TX characteristic is always RX + 0x10 (e.g. 0x2820 to 0x2824) */
    const val TX_OFFSET = 0x10

    const val CLIENT_ID: Long = 2L

    /** Name hints identifying a Garmin wearable in BLE scan results */
    val GARMIN_NAME_HINTS = listOf(
        "garmin", "venu", "fenix", "forerunner", "vivo", "instinct",
        "epix", "enduro", "tactix", "quatix", "marq", "descent", "approach", "lily"
    )

    /** Service codes supported by Garmin wearables */
    object Service {
        const val GFDI = 1
        const val REGISTRATION = 4
        const val REALTIME_HR = 6
        const val REALTIME_STEPS = 7
        const val REALTIME_CALORIES = 8
        const val REALTIME_INTENSITY = 10
        const val REALTIME_HRV = 12
        const val REALTIME_STRESS = 13
        const val REALTIME_ACCELEROMETER = 16
        const val REALTIME_SPO2 = 19
        const val REALTIME_BODY_BATTERY = 20
        const val REALTIME_RESPIRATION = 21
    }

    /** MLR Request Types */
    object RequestType {
        const val REGISTER_ML_REQ: Byte = 0
        const val REGISTER_ML_RESP: Byte = 1
        const val CLOSE_HANDLE_REQ: Byte = 2
        const val CLOSE_HANDLE_RESP: Byte = 3
        const val CLOSE_ALL_REQ: Byte = 5
        const val CLOSE_ALL_RESP: Byte = 6
    }

    /** GFDI message codes */
    object Message {
        const val RESPONSE = 5000
        const val DEVICE_INFORMATION = 5024
        const val SYSTEM_EVENT = 5030
        const val CURRENT_TIME_REQUEST = 5052
    }

    /** System event types */
    object SystemEvent {
        const val SYNC_COMPLETE = 0
        const val SYNC_FAIL = 1
        const val TIME_UPDATED = 16
    }
}
