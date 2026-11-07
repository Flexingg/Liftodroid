package app.liftodroid.sensor.garmin

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class DiscoveredGarminDevice(
    val device: BluetoothDevice,
    val name: String,
    val address: String,
    val rssi: Int,
    val lastSeenMs: Long = System.currentTimeMillis()
)

/**
 * Scanner for discovering nearby Garmin BLE wearables.
 */
object GarminBleScanner {
    private const val TAG = "GarminBleScanner"

    @SuppressLint("MissingPermission")
    fun scan(adapter: BluetoothAdapter?): Flow<List<DiscoveredGarminDevice>> = callbackFlow {
        if (adapter == null || !adapter.isEnabled) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }

        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            trySend(emptyList())
            close()
            return@callbackFlow
        }

        val discovered = mutableMapOf<String, DiscoveredGarminDevice>()

        // Also check already bonded devices that match Garmin names
        runCatching {
            adapter.bondedDevices?.forEach { dev ->
                val name = dev.name.orEmpty()
                if (isGarminName(name)) {
                    discovered[dev.address] = DiscoveredGarminDevice(
                        device = dev,
                        name = name,
                        address = dev.address,
                        rssi = -50
                    )
                }
            }
        }
        trySend(discovered.values.toList())

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult?) {
                result ?: return
                val dev = result.device ?: return
                val name = dev.name ?: result.scanRecord?.deviceName.orEmpty()

                if (isGarminName(name) || hasGarminService(result)) {
                    val displayName = name.ifBlank { "Garmin Wearable (${dev.address.takeLast(5)})" }
                    discovered[dev.address] = DiscoveredGarminDevice(
                        device = dev,
                        name = displayName,
                        address = dev.address,
                        rssi = result.rssi
                    )
                    trySend(discovered.values.sortedByDescending { it.rssi })
                }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "BLE scan failed with error code $errorCode")
            }
        }

        val filters = listOf(
            ScanFilter.Builder().setServiceUuid(ParcelUuid(GarminConstants.SERVICE_UUID)).build()
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            // Scan with and without service filter so devices not advertising the service UUID in public header are also found by name
            scanner.startScan(null, settings, callback)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start BLE scan: ${e.message}", e)
        }

        awaitClose {
            runCatching { scanner.stopScan(callback) }
        }
    }

    private fun isGarminName(name: String): Boolean {
        val lower = name.lowercase()
        return GarminConstants.GARMIN_NAME_HINTS.any { lower.contains(it) }
    }

    private fun hasGarminService(result: ScanResult): Boolean {
        val uuids = result.scanRecord?.serviceUuids ?: return false
        return uuids.any { it.uuid == GarminConstants.SERVICE_UUID }
    }
}
