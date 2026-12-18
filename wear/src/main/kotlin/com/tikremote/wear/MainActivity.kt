package com.tikremote.wear

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import com.tikremote.shared.Protocol

/**
 * Màn hình duy nhất của app đồng hồ. Bezel xoay được đọc ở onGenericMotionEvent
 * (nguồn SOURCE_ROTARY_ENCODER) và gửi mỗi nấc xoay cho điện thoại.
 */
class MainActivity : Activity() {

    private lateinit var link: BtLink
    private lateinit var pad: PadView

    /**
     * Hệ thống đồng hồ bỏ qua yêu cầu khoá hướng của app và vẫn xoay màn hình theo cảm biến.
     * Nên khi màn hình bị xoay, ta xoay ngược nội dung lại để touchpad luôn đúng chiều với thân đồng hồ.
     */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            applyCounterRotation()
        }
    }

    private fun applyCounterRotation() {
        val r = display?.rotation ?: Surface.ROTATION_0
        pad.rotation = -90f * r
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        link = BtLink(this, { status -> pad.status = status }, { d -> pad.diag = d })
        pad = PadView(this) { msg -> link.send(msg) }
        pad.isFocusable = true
        pad.isFocusableInTouchMode = true
        setContentView(pad)
        pad.requestFocus()
        // Android 12+ (Wear OS 4/5): cần quyền BLUETOOTH_CONNECT để nối tới điện thoại.
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        link.start()
        applyCounterRotation()
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
            .registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
    }

    override fun onPause() {
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager)
            .unregisterDisplayListener(displayListener)
        link.send(Protocol.STOP_ALL)
        link.stop()
        super.onPause()
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_SCROLL && event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            val v = event.getAxisValue(MotionEvent.AXIS_SCROLL)
            // Xoay cùng chiều kim đồng hồ cho giá trị âm trên Wear OS.
            val steps = if (v < 0f) 1 else if (v > 0f) -1 else 0
            if (steps != 0) link.send(Protocol.bezel(steps))
            return true
        }
        return super.onGenericMotionEvent(event)
    }
}
