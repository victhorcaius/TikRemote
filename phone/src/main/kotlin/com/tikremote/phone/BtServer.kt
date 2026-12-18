package com.tikremote.phone

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.tikremote.shared.Protocol
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Máy chủ Bluetooth RFCOMM trên điện thoại. Đồng hồ (đã ghép đôi) kết nối tới đây.
 * Mỗi dòng nhận được là một lệnh; trạng thái gửi ngược lại cũng theo từng dòng.
 * Chạy trong ControlService nên được hệ thống giữ sống cùng dịch vụ Trợ năng.
 */
@SuppressLint("MissingPermission")
class BtServer(
    context: Context,
    private val onLine: (String) -> Unit,
    private val onDisconnect: () -> Unit
) {
    private val appContext = context.applicationContext
    private val writer = Executors.newSingleThreadExecutor()
    private val lock = Any()

    @Volatile private var running = false
    @Volatile private var server: BluetoothServerSocket? = null
    @Volatile private var client: BluetoothSocket? = null
    private var thread: Thread? = null

    /** Dòng trạng thái ngắn để hiện trong app điện thoại. */
    @Volatile
    var diag: String = "Chưa chạy"
        private set

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "tikremote-bt").also {
            it.isDaemon = true
            it.start()
        }
    }

    fun stop() {
        running = false
        closeQuietly(server)
        server = null
        closeQuietly(client)
        client = null
        thread?.interrupt()
        writer.shutdown()
    }

    /** Gửi một dòng cho đồng hồ (bất đồng bộ, an toàn khi gọi từ luồng chính). */
    fun send(text: String) {
        val s = client ?: return
        try {
            writer.execute {
                try {
                    synchronized(lock) {
                        s.outputStream.write((text + "\n").toByteArray(Charsets.UTF_8))
                        s.outputStream.flush()
                    }
                } catch (e: IOException) {
                    closeQuietly(s)
                }
            }
        } catch (e: RejectedExecutionException) {
            // Đã dừng.
        }
    }

    private fun hasPermission(): Boolean =
        Build.VERSION.SDK_INT < 31 ||
            appContext.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    private fun loop() {
        val uuid = UUID.fromString(Protocol.BT_UUID)
        while (running) {
            try {
                if (!hasPermission()) {
                    diag = "Thiếu quyền Bluetooth. Mở app TikRemote để cấp."
                    pause(3000)
                    continue
                }
                val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter = manager?.adapter
                if (adapter == null || !adapter.isEnabled) {
                    diag = "Bluetooth đang tắt."
                    pause(3000)
                    continue
                }
                val ss = adapter.listenUsingInsecureRfcommWithServiceRecord(Protocol.BT_NAME, uuid)
                server = ss
                diag = "Đang chờ đồng hồ kết nối."
                while (running) {
                    val sock = ss.accept()
                    synchronized(lock) {
                        closeQuietly(client)
                        client = sock
                    }
                    diag = "Đồng hồ đã kết nối: " + (sock.remoteDevice?.name ?: "?")
                    Thread({ readLoop(sock) }, "tikremote-bt-rd").also {
                        it.isDaemon = true
                        it.start()
                    }
                }
            } catch (e: SecurityException) {
                diag = "Thiếu quyền Bluetooth."
                pause(3000)
            } catch (e: IOException) {
                if (running) {
                    Log.w(TAG, "server: " + e.message)
                    diag = "Bluetooth lỗi, đang thử lại."
                    closeQuietly(server)
                    server = null
                    pause(2000)
                }
            }
        }
    }

    private fun readLoop(sock: BluetoothSocket) {
        try {
            val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.UTF_8))
            while (running) {
                val line = reader.readLine() ?: break
                if (line.isNotBlank()) onLine(line)
            }
        } catch (e: IOException) {
            // Mất liên lạc: xử lý ở finally.
        } finally {
            var wasCurrent = false
            synchronized(lock) {
                if (client === sock) {
                    client = null
                    wasCurrent = true
                }
            }
            closeQuietly(sock)
            if (wasCurrent && running) {
                diag = "Đồng hồ đã ngắt. Đang chờ kết nối lại."
                onDisconnect()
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
