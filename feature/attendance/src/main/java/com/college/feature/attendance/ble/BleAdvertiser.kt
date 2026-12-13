package com.college.feature.attendance.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper

// BLE Advertiser — swaps AdvertisingSet bytes in-place on API 26+ because rapid stop/start cycles drop beacons
class BleAdvertiser(
    private val context: Context,
    private val onBroadcastingChanged: (Boolean) -> Unit
) {
    private val bluetoothManager get() = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bleAdvertiser get() = bluetoothManager.adapter?.bluetoothLeAdvertiser

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeSet: AdvertisingSet? = null
    private var activeSetCallback: AdvertisingSetCallback? = null
    private var pendingPayload: String? = null

    private var lastAdvMode: Int = AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
    private var lastTxPower: Int = AdvertiseSettings.ADVERTISE_TX_POWER_HIGH

    // Legacy Callback
    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            mainHandler.post { onBroadcastingChanged(true) }
        }
        override fun onStartFailure(errorCode: Int) {
            mainHandler.post { onBroadcastingChanged(false) }
        }
    }

    // Broadcast Start
    fun startBroadcasting(selectedAdvMode: Int, selectedTxPower: Int, broadcastToken: String) {
        val advertiser = bleAdvertiser
        if (advertiser == null) {
            onBroadcastingChanged(false)
            return
        }

        val tokenBytes = broadcastToken.toByteArray(Charsets.UTF_8)
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceData(BleConstants.PARCEL_UUID, tokenBytes)
            .build()

        // API 26+ AdvertisingSet — non-connectable legacy 1M PHY packet
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            stopAnyActiveSet(advertiser)
            val params = AdvertisingSetParameters.Builder()
                .setLegacyMode(true)
                .setConnectable(false)
                .setScannable(false)
                .setPrimaryPhy(BluetoothDevice.PHY_LE_1M)
                .setInterval(advModeToInterval(selectedAdvMode))
                .setTxPowerLevel(txPowerToLevel(selectedTxPower))
                .build()
            val callback = object : AdvertisingSetCallback() {
                override fun onAdvertisingEnabled(set: AdvertisingSet?, enabled: Boolean, status: Int) {
                    if (activeSetCallback !== this) return
                    if (enabled && status == AdvertisingSetCallback.ADVERTISE_SUCCESS) {
                        activeSet = set
                        val buffered = pendingPayload
                        pendingPayload = null
                        if (buffered != null && set != null) {
                            try {
                                val nextData = AdvertiseData.Builder()
                                    .setIncludeDeviceName(false)
                                    .addServiceData(BleConstants.PARCEL_UUID, buffered.toByteArray(Charsets.UTF_8))
                                    .build()
                                set.setAdvertisingData(nextData)
                            } catch (_: Exception) {
                            }
                        }
                        onBroadcastingChanged(true)
                    } else {
                        activeSet = null
                        pendingPayload = null
                        onBroadcastingChanged(false)
                    }
                }

                // Payload Update Callback — ignores failures since consumers tolerate stale countdown values until next tick
                override fun onAdvertisingDataSet(set: AdvertisingSet?, status: Int) {
                    if (activeSetCallback !== this) return
                }
            }
            activeSetCallback = callback
            pendingPayload = null
            lastAdvMode = selectedAdvMode
            lastTxPower = selectedTxPower
            try {
                advertiser.startAdvertisingSet(params, data, null, null, null, callback, mainHandler)
            } catch (_: Exception) {
                activeSetCallback = null
                activeSet = null
                onBroadcastingChanged(false)
            }
        } else {
            // Legacy Fallback
            lastAdvMode = selectedAdvMode
            lastTxPower = selectedTxPower
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(selectedAdvMode)
                .setTxPowerLevel(selectedTxPower)
                .setConnectable(false)
                .build()
            try {
                advertiser.stopAdvertising(advertiseCallback)
            } catch (_: Exception) {}
            try {
                advertiser.startAdvertising(settings, data, advertiseCallback)
            } catch (_: Exception) {
                onBroadcastingChanged(false)
            }
        }
    }

    // Payload Update — updates bytes without restart on API 26+ so countdown ticks stay live
    fun updatePayload(broadcastToken: String) {
        val tokenBytes = broadcastToken.toByteArray(Charsets.UTF_8)
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceData(BleConstants.PARCEL_UUID, tokenBytes)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val set = activeSet
            if (set == null) {
                // Keep latest update until onAdvertisingEnabled binds activeSet
                if (activeSetCallback != null) {
                    pendingPayload = broadcastToken
                }
                return
            }
            pendingPayload = null
            try {
                set.setAdvertisingData(data)
            } catch (_: Exception) {
            }
        } else {
            startBroadcasting(lastAdvMode, lastTxPower, broadcastToken)
        }
    }

    // Broadcast Stop
    fun stopBroadcasting() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            bleAdvertiser?.let { stopAnyActiveSet(it) }
        } else {
            try {
                bleAdvertiser?.stopAdvertising(advertiseCallback)
            } catch (_: Exception) {
            }
        }
        onBroadcastingChanged(false)
    }

    // Set Teardown
    private fun stopAnyActiveSet(advertiser: android.bluetooth.le.BluetoothLeAdvertiser) {
        val callback = activeSetCallback
        activeSet = null
        activeSetCallback = null
        pendingPayload = null
        if (callback != null) {
            try {
                advertiser.stopAdvertisingSet(callback)
            } catch (_: Exception) {}
        }
    }

    // Interval Mapping
    private fun advModeToInterval(advMode: Int): Int = when (advMode) {
        AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY -> AdvertisingSetParameters.INTERVAL_MIN
        AdvertiseSettings.ADVERTISE_MODE_BALANCED -> AdvertisingSetParameters.INTERVAL_LOW
        else -> AdvertisingSetParameters.INTERVAL_HIGH
    }

    // Power Mapping
    private fun txPowerToLevel(txPower: Int): Int = when (txPower) {
        AdvertiseSettings.ADVERTISE_TX_POWER_ULTRA_LOW -> AdvertisingSetParameters.TX_POWER_ULTRA_LOW
        AdvertiseSettings.ADVERTISE_TX_POWER_LOW -> AdvertisingSetParameters.TX_POWER_LOW
        AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM -> AdvertisingSetParameters.TX_POWER_MEDIUM
        else -> AdvertisingSetParameters.TX_POWER_HIGH
    }
}
