package com.college.feature.attendance.ble

import android.Manifest
import android.os.Build
import android.os.ParcelUuid
import java.util.UUID

// BLE Constants
object BleConstants {
    // Service UUID
    val TEST_UUID: UUID = UUID.fromString("00001234-0000-1000-8000-00805F9B34FB")

    // Singleton ParcelUuid — avoids repeated allocations in scan/advertise hot paths
    val PARCEL_UUID: ParcelUuid = ParcelUuid(TEST_UUID)

    // Packet Limit — 31-byte legacy frame minus advertising headers
    const val MAX_LEGACY_PAYLOAD_BYTES = 24

    // Hardware Permissions
    val bluetoothPermissions: Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT
        )
    } else {
        arrayOf(
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_ADMIN,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
    }

    val cameraPermissions: Array<String> = arrayOf(Manifest.permission.CAMERA)

    // Role Permissions — teachers broadcast only and omit camera
    val teacherPermissions: Array<String> = bluetoothPermissions
    val studentPermissions: Array<String> = bluetoothPermissions + cameraPermissions
}
