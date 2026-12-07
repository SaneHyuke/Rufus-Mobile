package com.rufusmobile.app.data.repository

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.rufusmobile.app.domain.model.UsbMassStorageDevice
import com.rufusmobile.app.usb.UsbMassStorageClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

class UsbRepository(private val context: Context) {

    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    fun hasUsbHostSupport(): Boolean =
        context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST)

    fun listMassStorageDevices(): List<UsbMassStorageDevice> {
        return usbManager.deviceList.values.mapNotNull { device ->
            val hasPerm = usbManager.hasPermission(device)
            UsbMassStorageClient.toModel(device, hasPermission = hasPerm)
        }
    }

    fun getUsbDevice(deviceId: Int): UsbDevice? =
        usbManager.deviceList.values.firstOrNull { it.deviceId == deviceId }

    fun hasPermission(device: UsbDevice): Boolean = usbManager.hasPermission(device)

    fun requestPermission(device: UsbDevice) {
        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(context, device.deviceId, intent, flags)
        usbManager.requestPermission(device, pi)
    }

    suspend fun probeCapacity(device: UsbDevice): Pair<Long, Int>? = withContext(Dispatchers.IO) {
        if (!usbManager.hasPermission(device)) return@withContext null
        val triple = UsbMassStorageClient.findMassStorageInterface(device) ?: return@withContext null
        val connection = usbManager.openDevice(device) ?: return@withContext null
        val client = UsbMassStorageClient(connection, triple.first, triple.second, triple.third)
        try {
            client.init()
            Pair(client.capacityBytes, client.blockSize)
        } catch (_: Exception) {
            null
        } finally {
            try { client.close() } catch (_: Exception) {}
        }
    }

    fun deviceEvents(): Flow<UsbEvent> = callbackFlow {
        val handleIntent: (Intent?) -> Unit = { intent ->
            val action = intent?.action
            if (action != null) {
                val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                when (action) {
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> trySend(UsbEvent.Attached(device?.deviceId))
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> trySend(UsbEvent.Detached(device?.deviceId))
                    ACTION_USB_PERMISSION -> {
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        trySend(UsbEvent.PermissionResult(device?.deviceId, granted))
                    }
                }
            }
        }
        val systemReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) = handleIntent(intent)
        }
        val permissionReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) = handleIntent(intent)
        }
        val systemFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        val permissionFilter = IntentFilter(ACTION_USB_PERMISSION)

        androidx.core.content.ContextCompat.registerReceiver(
            context,
            systemReceiver,
            systemFilter,
            androidx.core.content.ContextCompat.RECEIVER_EXPORTED
        )
        androidx.core.content.ContextCompat.registerReceiver(
            context,
            permissionReceiver,
            permissionFilter,
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        // Emit initial snapshot trigger
        trySend(UsbEvent.Refresh)
        awaitClose {
            try { context.unregisterReceiver(systemReceiver) } catch (_: Exception) {}
            try { context.unregisterReceiver(permissionReceiver) } catch (_: Exception) {}
        }
    }.distinctUntilChanged()

    sealed class UsbEvent {
        data object Refresh : UsbEvent()
        data class Attached(val deviceId: Int?) : UsbEvent()
        data class Detached(val deviceId: Int?) : UsbEvent()
        data class PermissionResult(val deviceId: Int?, val granted: Boolean) : UsbEvent()
    }

    companion object {
        const val ACTION_USB_PERMISSION = "com.rufusmobile.app.USB_PERMISSION"
    }
}
