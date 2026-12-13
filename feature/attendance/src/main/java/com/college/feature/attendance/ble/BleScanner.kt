package com.college.feature.attendance.ble

import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

// BLE Scanner
class BleScanner(
    private val context: Context,
    private val onScanningChanged: (Boolean) -> Unit,
    private val onPacketReceived: (rssi: Int, latencyMs: Double, messageText: String) -> Unit
) {
    companion object {
        private val SESSION_PREFIX_BYTES = "SESSION:".toByteArray(Charsets.US_ASCII)

        // Prefix Match
        internal fun matchesAsciiPrefix(bytes: ByteArray, prefix: ByteArray): Boolean {
            if (bytes.size < prefix.size) return false
            for (i in prefix.indices) {
                if (bytes[i] != prefix[i]) return false
            }
            return true
        }

        // Raw Gate — rejects non-attendance payloads before String allocation
        internal fun passesRawByteShapeGate(bytes: ByteArray): Boolean {
            if (bytes.isEmpty()) return false
            val len = bytes.size
            val b0 = bytes[0]
            val isBeacon = b0 == 0x2F.toByte() ||
                (b0 == 0x53.toByte() && len >= 2 && bytes[1] == 0x3A.toByte()) ||
                matchesAsciiPrefix(bytes, SESSION_PREFIX_BYTES)
            val isVerdict = b0 == 0x5C.toByte() ||
                (b0 == 0x56.toByte() && len >= 2 && bytes[1] == 0x3A.toByte())
            return isBeacon || isVerdict || len == 10
        }

        // Message Filter — accepts compact and legacy beacon, verdict, and 10-char peer probe shapes
        fun looksLikeAttendanceMessage(messageText: String): Boolean {
            val msg = messageText.trim()
            if (msg.isEmpty()) return false
            return msg.startsWith("/") ||
                    msg.startsWith("\\") ||
                    msg.startsWith("S:") ||
                    msg.startsWith("SESSION:") ||
                    msg.startsWith("V:") ||
                    msg.length == 10
        }
    }

    private val bluetoothManager get() = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bleScanner get() = bluetoothManager.adapter?.bluetoothLeScanner
    private val mainHandler = Handler(Looper.getMainLooper())

    // Scan Density — deferred to next startScanning to stay within Android's 5-scans-per-30s budget
    @Volatile
    private var lowLatencyScanning = false

    // Latency Setting
    fun setScanLatency(lowLatency: Boolean) {
        lowLatencyScanning = lowLatency
    }

    // Scan Start
    fun startScanning() {
        val filter = ScanFilter.Builder()
            .setServiceData(BleConstants.PARCEL_UUID, null)
            .build()

        val scanMode = if (lowLatencyScanning) {
            ScanSettings.SCAN_MODE_LOW_LATENCY
        } else {
            ScanSettings.SCAN_MODE_BALANCED
        }
        val settings = ScanSettings.Builder()
            .setScanMode(scanMode)
            .build()

        val scanner = bleScanner
        if (scanner == null) {
            onScanningChanged(false)
            return
        }

        try {
            scanner.stopScan(scanCallback)
        } catch (_: Exception) {}

        try {
            scanner.startScan(listOf(filter), settings, scanCallback)
            onScanningChanged(true)
        } catch (_: Exception) {
            onScanningChanged(false)
        }
    }

    // Scan Stop — resets density so next listening phase starts balanced
    fun stopScanning() {
        lowLatencyScanning = false
        try {
            bleScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
        onScanningChanged(false)
    }

    // Scan Callback
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            super.onScanResult(callbackType, result)

            // RSSI Gate — drops unavailable (127) and weak signals on binder thread to cut heap churn
            val rssi = result.rssi
            if (rssi == 127 || rssi < -95) return

            // Service Data
            val scanRecord = result.scanRecord ?: return
            val serviceDataBytes = scanRecord.getServiceData(BleConstants.PARCEL_UUID)
                ?: scanRecord.serviceData?.entries?.firstOrNull {
                    it.key.uuid == BleConstants.TEST_UUID
                }?.value

            if (serviceDataBytes == null || !passesRawByteShapeGate(serviceDataBytes)) return

            val messageText = String(serviceDataBytes, Charsets.UTF_8)
            if (!looksLikeAttendanceMessage(messageText)) return

            val antennaTime = result.timestampNanos
            val osTime = SystemClock.elapsedRealtimeNanos()
            val latencyMs = (osTime - antennaTime) / 1_000_000.0

            mainHandler.post {
                onPacketReceived(rssi, latencyMs, messageText)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            mainHandler.post {
                onScanningChanged(false)
            }
        }
    }
}
