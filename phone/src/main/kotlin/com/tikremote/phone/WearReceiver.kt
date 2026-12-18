package com.tikremote.phone

import android.content.Context
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.tikremote.shared.Protocol

/** Nhận lệnh từ đồng hồ (chạy trên luồng nền) và chuyển cho ControlService. */
class WearReceiver : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != Protocol.PATH_CMD) return
        lastNode = event.sourceNodeId
        val msg = Protocol.decode(event.data)
        val svc = ControlService.instance
        if (svc == null) {
            // Chưa bật dịch vụ Trợ năng: báo cho đồng hồ biết.
            send(this, event.sourceNodeId, Protocol.encodeStatus(Protocol.ST_NO_ACCESS, "", false))
            return
        }
        svc.handle(msg)
    }

    companion object {
        @Volatile
        var lastNode: String? = null

        fun send(context: Context, nodeId: String, text: String) {
            try {
                Wearable.getMessageClient(context.applicationContext)
                    .sendMessage(nodeId, Protocol.PATH_STATUS, Protocol.encode(text))
            } catch (e: Exception) {
                // Mất kết nối tạm thời: bỏ qua, nhịp tim kế tiếp sẽ thử lại.
            }
        }
    }
}
