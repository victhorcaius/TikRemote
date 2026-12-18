package com.tikremote.wear

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.tikremote.shared.Protocol

/**
 * Kết nối tới điện thoại qua Wear OS Data Layer. Tự tìm điện thoại, gửi lệnh,
 * và nhận trạng thái (null = mất liên lạc).
 */
class PhoneLink(
    context: Context,
    private val onStatus: (Protocol.Status?) -> Unit
) : MessageClient.OnMessageReceivedListener {

    private val appContext = context.applicationContext
    private val messageClient: MessageClient = Wearable.getMessageClient(appContext)
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var nodeId: String? = null
    private var lastStatusAt = 0L
    private var running = false
    private var lastDisconnected = false

    private val helloRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            if (nodeId == null) findNode() else send(Protocol.HELLO)
            if (lastStatusAt != 0L && SystemClock.elapsedRealtime() - lastStatusAt > 9000 && !lastDisconnected) {
                lastDisconnected = true
                onStatus(null)
            }
            handler.postDelayed(this, 3000)
        }
    }

    fun start() {
        running = true
        lastStatusAt = 0L
        lastDisconnected = false
        messageClient.addListener(this)
        findNode()
        handler.post(helloRunnable)
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        messageClient.removeListener(this)
    }

    /** Có thể gọi từ luồng chính; gửi bất đồng bộ. */
    fun send(msg: String) {
        val id = nodeId
        if (id == null) {
            findNode()
            return
        }
        messageClient.sendMessage(id, Protocol.PATH_CMD, Protocol.encode(msg))
            .addOnFailureListener { nodeId = null }
    }

    private fun findNode() {
        Wearable.getCapabilityClient(appContext)
            .getCapability(Protocol.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener { info ->
                val nodes = info.nodes
                val best = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
                if (best != null) {
                    nodeId = best.id
                } else {
                    fallbackToConnectedNodes()
                }
            }
            .addOnFailureListener { fallbackToConnectedNodes() }
    }

    private fun fallbackToConnectedNodes() {
        Wearable.getNodeClient(appContext).connectedNodes
            .addOnSuccessListener { nodes ->
                val best = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
                if (best != null) nodeId = best.id
            }
    }

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != Protocol.PATH_STATUS) return
        val status = Protocol.decodeStatus(Protocol.decode(event.data))
        handler.post {
            lastStatusAt = SystemClock.elapsedRealtime()
            lastDisconnected = false
            onStatus(status)
        }
    }
}
