package com.ahmedsoliman.asmusic.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.ahmedsoliman.asmusic.AsMusicApp

/**
 * Auto-play when a chosen Bluetooth device (the car) connects. Android may block
 * starting playback while the app is fully closed on some phones; it works reliably
 * when Tarab is open or was recently used.
 */
object CarBluetooth {

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("asmusic_car", Context.MODE_PRIVATE)

    fun device(ctx: Context): Pair<String, String>? {
        val p = prefs(ctx)
        val a = p.getString("addr", null) ?: return null
        return a to (p.getString("name", null) ?: a)
    }

    fun setDevice(ctx: Context, address: String?, name: String?) {
        prefs(ctx).edit().apply {
            if (address == null) remove("addr").remove("name") else putString("addr", address).putString("name", name)
        }.apply()
    }

    /** True while the saved car device is an active audio output right now. */
    fun connectedNow(ctx: Context): Boolean {
        val saved = device(ctx)?.first ?: return false
        if (Build.VERSION.SDK_INT < 28) return false
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return false
        return am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any {
            (it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= 31 && (it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER))) &&
                it.address.equals(saved, true)
        }
    }

    fun hasPermission(ctx: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Paired devices as (address, name). */
    @SuppressLint("MissingPermission")
    fun paired(ctx: Context): List<Pair<String, String>> = runCatching {
        if (!hasPermission(ctx)) return emptyList()
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        adapter.bondedDevices.map { it.address to (it.name ?: it.address) }.sortedBy { it.second.lowercase() }
    }.getOrDefault(emptyList())

    class Receiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
            val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
            val wanted = device(ctx)?.first ?: return
            if (dev?.address != wanted) return
            val app = ctx.applicationContext as? AsMusicApp ?: return
            val pending = goAsync()
            // give the car a moment to switch the audio route
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching {
                    if (device(ctx)?.first == wanted && (Build.VERSION.SDK_INT < 28 || connectedNow(ctx))) {
                        app.player.resumeForCar()
                    }
                }
                pending.finish()
            }, 2500)
        }
    }
}
