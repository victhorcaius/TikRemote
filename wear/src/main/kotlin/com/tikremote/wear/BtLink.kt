package com.tikremote.wear

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.tikremote.shared.Protocol
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Kết nối Bluetooth RFCOMM trực tiếp tới điện thoại đã ghép đôi. Tự thử các thiết bị đã ghép
 * (ưu tiên máy đã từng nối được), giữ kết nối, gửi nhịp tim, nhận trạng thái.
 * onStatus(null) = mất liên lạc.
 */
@SuppressLint("MissingPermission")
class BtLink(
    context: Context,
    private val onStatus: (Protocol.Status?) -> Unit,
    private val onDiag: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val ui = Handler(Looper.getMainLooper())
    private val prefs = appContext.getSharedPreferences("tikremote_wear", Context.MODE_PRIVATE)

    @Volatile private var running = false
    @Volatile private var gen = 0
    @Volatile private var socket: BluetoothSocket? = null
    @Volatile private var lastRx = 0L
    @Volatile private var writer: ExecutorService? = null
    private var worker: Thread? = null

    private val heartbeat = object : Runnable {
        override fun run() {
            if (!running) return
            val s = socket
            if (s != null) {
                if (SystemClock.elapsedRealtime() - lastRx > 9000) {
                    // Không thấy trả lời quá lâu: coi như đứt, vòng lặp sẽ nối lại.
                    closeQuietly(s)
                } else {
                    send(Protocol.HELLO)
                }
            }
            ui.postDelayed(this, 3000)
        }
    }

    fun start() {
        if (running) return
        running = true
        writer = Executors.newSingleThreadExecutor()
        val g = ++gen
        worker = Thread({ loop(g) }, "tikremote-bt").also {
            it.isDaemon = true
            it.start()
        }
        ui.postDelayed(heartbeat, 3000)
    }

    fun stop() {
        running = false
        ui.removeCallbacks(heartbeat)
        val s = socket
        val w = writer
        writer = null
        try {
            // Lệnh đã xếp hàng (ví dụ dừng tất cả) được ghi xong rồi mới đóng.
            w?.execute { closeQuietly(s) }
            w?.shutdown()
        } catch (e: RejectedExecutionException) {
            closeQuietly(s)
        }
        worker?.interrupt()
    }

    /** Gọi từ luồng chính; gửi bất đồng bộ. Bỏ qua nếu chưa nối. */
    fun send(msg: String) {
        val s = socket ?: return
        try {
            writer?.execute {
                try {
                    s.outputStream.write((msg + "\n").toByteArray(Charsets.UTF_8))
                    s.outputStream.flush()
                } catch (e: IOException) {
                    closeQuietly(s)
                }
            }
        } catch (e: RejectedExecutionException) {
            // Đang dừng.
        }
    }

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            appContext.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    private fun diag(text: String) {
        Log.w(TAG, text)
        ui.post { onDiag(text) }
    }

    private fun alive(g: Int) = running && gen == g

    private fun loop(g: Int) {
        val uuid = UUID.fromString(Protocol.BT_UUID)
        while (alive(g)) {
            try {
                if (!hasPermission()) {
                    diag("Hãy cho phép Bluetooth cho app")
                    pause(2000)
                    continue
                }
                val adapter: BluetoothAdapter? =
                    (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                if (adapter == null || !adapter.isEnabled) {
                    diag("Bluetooth đồng hồ đang tắt")
                    pause(2000)
                    continue
                }
                val devices = candidates(adapter)
                if (devices.isEmpty()) {
                    diag("Đồng hồ chưa ghép Bluetooth với máy nào")
                    pause(3000)
                    continue
                }
                var connected: BluetoothSocket? = null
                var connectedDevice: BluetoothDevice? = null
                for (d in devices) {
                    if (!alive(g)) break
                    diag("Đang nối " + (d.name ?: d.address))
                    try {
                        val s = d.createInsecureRfcommSocketToServiceRecord(uuid)
                        s.connect()
                        connected = s
                        connectedDevice = d
                        break
                    } catch (e: IOException) {
                        Log.w(TAG, "connect " + d.address + ": " + e.message)
                    }
                }
                if (connected == null || connectedDevice == null) {
                    diag("Không nối được. Mở TikRemote trên điện thoại, bật Trợ năng.")
                    pause(2500)
                    continue
                }
                prefs.edit().putString("last_mac", connectedDevice.address).apply()
                session(connected, connectedDevice.name ?: connectedDevice.address, g)
            } catch (e: SecurityException) {
                diag("Thiếu quyền Bluetooth")
                pause(2000)
            }
        }
    }

    private fun session(sock: BluetoothSocket, name: String, g: Int) {
        if (!alive(g)) {
            closeQuietly(sock)
            return
        }
        lastRx = SystemClock.elapsedRealtime()
        socket = sock
        diag("Đã nối $name, chờ trả lời")
        send(Protocol.HELLO)
        try {
            val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.UTF_8))
            while (alive(g)) {
                val line = reader.readLine() ?: break
                lastRx = SystemClock.elapsedRealtime()
                val st = Protocol.decodeStatus(line)
                ui.post { onStatus(st) }
            }
        } catch (e: IOException) {
            Log.w(TAG, "session: " + e.message)
        } finally {
            if (socket === sock) socket = null
            closeQuietly(sock)
            if (alive(g)) ui.post { onStatus(null) }
            if (alive(g)) diag("Mất kết nối, đang nối lại")
        }
    }

    /** Thiết bị đã ghép: máy đã nối được lần trước trước tiên, rồi các máy loại điện thoại, rồi còn lại. */
    private fun candidates(adapter: BluetoothAdapter): List<BluetoothDevice> {
        val last = prefs.getString("last_mac", null)
        return adapter.bondedDevices.orEmpty().sortedBy { d ->
            when {
                d.address == last -> 0
                d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.PHONE -> 1
                else -> 2
            }
        }
    }

    private fun pause(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            // stop() gọi interrupt.
        }
    }

    private fun closeQuietly(c: Closeable?) {
        try {
            c?.close()
        } catch (e: IOException) {
            // bỏ qua
        }
    }

    private companion object {
        const val TAG = "TikRemote"
    }
}
