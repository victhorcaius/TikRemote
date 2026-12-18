package com.tikremote.wear

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.tikremote.shared.Protocol
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Màn hình cảm ứng của đồng hồ dùng như touchpad.
 *
 *  Chế độ CHUỘT: trượt 1 ngón = di chuyển con trỏ; chạm 1 ngón = chuột trái;
 *                chạm 2 ngón cùng lúc = chuột phải; giữ 1 ngón = nhấn giữ.
 *  Chế độ VUỐT : vuốt 4 hướng, chạm, chạm đôi (gán chức năng ở app điện thoại).
 *
 * Hai nút tròn ở dưới: trái = đổi chế độ, phải = đổi hồ sơ bezel.
 */
class PadView(context: Context, private val send: (String) -> Unit) : View(context) {

    enum class Mode { MOUSE, SWIPE }

    var mode = Mode.MOUSE
        set(value) {
            field = value
            invalidate()
        }

    /** null = chưa có liên lạc với điện thoại */
    var status: Protocol.Status? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Dòng chẩn đoán nhỏ, chỉ hiện khi chưa có liên lạc */
    var diag: String = ""
        set(value) {
            field = value
            invalidate()
        }

    private val handler = Handler(Looper.getMainLooper())
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // ---- vẽ
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(12, 12, 16) }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.rgb(255, 45, 85)
        strokeWidth = 3f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val btnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(40, 40, 48) }

    // ---- trạng thái cảm ứng
    private var buttonDown = 0 // 0 = không, 1 = nút chế độ, 2 = nút hồ sơ
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTime = 0L
    private var moved = false
    private var longFired = false
    private var twoFinger = false
    private var twoMoved = false
    private var twoDownTime = 0L
    private var accDx = 0f
    private var accDy = 0f
    private var pendingTap: Runnable? = null
    private var lastTapTime = 0L

    private val longRunnable = Runnable {
        if (!moved && !twoFinger && mode == Mode.MOUSE) {
            // Giữ yên đủ lâu: bắt đầu "nhấn giữ". Trượt tiếp thì thành kéo thả, nhấc ngón thì thả.
            longFired = true
            send(Protocol.DRAG_START)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }
    private val flushRunnable = Runnable { flushMove() }

    // ---------------------------------------------------------------- vẽ

    private fun statusLine(): String {
        val s = status ?: return "Đang tìm điện thoại…"
        return when (s.state) {
            Protocol.ST_NO_ACCESS -> "Chưa bật Trợ năng"
            Protocol.ST_NOT_TARGET -> "Hãy mở TikTok"
            else -> "Sẵn sàng"
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        canvas.drawCircle(w / 2, h / 2, w / 2 - 2f * density, ringPaint)

        textPaint.textSize = w * 0.05f
        textPaint.color = if (status?.state == Protocol.ST_READY) Color.rgb(120, 255, 160) else Color.rgb(255, 200, 90)
        canvas.drawText(statusLine(), w / 2, h * 0.15f, textPaint)
        if (status == null && diag.isNotEmpty()) {
            textPaint.textSize = w * 0.04f
            canvas.drawText(diag.take(34), w / 2, h * 0.205f, textPaint)
            if (diag.length > 34) canvas.drawText(diag.drop(34).take(34), w / 2, h * 0.25f, textPaint)
            textPaint.textSize = w * 0.05f
        }

        textPaint.color = Color.WHITE
        if (status?.auto == true) {
            textPaint.textSize = w * 0.045f
            canvas.drawText("Tự cuộn: BẬT", w / 2, h * 0.215f, textPaint)
        }

        textPaint.textSize = w * 0.055f
        val lines = if (mode == Mode.MOUSE) {
            listOf("Trượt: di chuột", "Chạm: chuột trái", "2 ngón: chuột phải", "Bezel: con lăn")
        } else {
            listOf("Vuốt 4 hướng", "Chạm / chạm đôi", "Bezel: con lăn")
        }
        var y = h * 0.38f
        for (line in lines) {
            canvas.drawText(line, w / 2, y, textPaint)
            y += w * 0.085f
        }

        drawButton(canvas, w * 0.34f, h * 0.86f, if (mode == Mode.MOUSE) "CHUỘT" else "VUỐT")
        drawButton(canvas, w * 0.66f, h * 0.86f, shortName(status?.profile ?: "—"))
    }

    private fun drawButton(canvas: Canvas, cx: Float, cy: Float, label: String) {
        val r = width * 0.085f
        canvas.drawCircle(cx, cy, r, btnPaint)
        textPaint.textSize = width * 0.036f
        textPaint.color = Color.WHITE
        canvas.drawText(label, cx, cy + textPaint.textSize * 0.35f, textPaint)
    }

    private fun shortName(s: String): String = if (s.length <= 7) s else s.substring(0, 6) + "…"

    private fun hitButton(x: Float, y: Float): Int {
        val r = width * 0.085f * 1.25f
        if (hypot(x - width * 0.34f, y - height * 0.86f) <= r) return 1
        if (hypot(x - width * 0.66f, y - height * 0.86f) <= r) return 2
        return 0
    }

    // ------------------------------------------------------------- cảm ứng

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                buttonDown = hitButton(e.x, e.y)
                if (buttonDown != 0) return true
                downX = e.x
                downY = e.y
                lastX = e.x
                lastY = e.y
                downTime = e.eventTime
                moved = false
                longFired = false
                twoFinger = false
                twoMoved = false
                accDx = 0f
                accDy = 0f
                if (mode == Mode.MOUSE) handler.postDelayed(longRunnable, 550)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (buttonDown != 0) return true
                if (e.pointerCount == 2 && !moved) {
                    // Hai ngón chạm xuống: nhiều khả năng là chuột phải.
                    twoFinger = true
                    twoDownTime = e.eventTime
                    handler.removeCallbacks(longRunnable)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (buttonDown != 0) return true
                if (twoFinger) {
                    if (hypot(e.x - downX, e.y - downY) > slop * 3) twoMoved = true
                    return true
                }
                if (!moved && hypot(e.x - downX, e.y - downY) > slop) {
                    moved = true
                    handler.removeCallbacks(longRunnable)
                }
                if (moved && mode == Mode.MOUSE) {
                    accDx += e.x - lastX
                    accDy += e.y - lastY
                    if (!hasFlushScheduled) {
                        hasFlushScheduled = true
                        handler.postDelayed(flushRunnable, 25)
                    }
                }
                lastX = e.x
                lastY = e.y
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longRunnable)
                if (buttonDown != 0) {
                    val pressed = buttonDown
                    buttonDown = 0
                    if (e.actionMasked == MotionEvent.ACTION_UP && hitButton(e.x, e.y) == pressed) {
                        onButton(pressed)
                    }
                    return true
                }
                flushMove()
                if (longFired) {
                    // Kể cả khi hệ thống huỷ cảm ứng, vẫn phải thả nét giữ trên điện thoại.
                    send(Protocol.DRAG_END)
                    longFired = false
                } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                    finishTouch(e)
                }
                twoFinger = false
            }
        }
        return true
    }

    private var hasFlushScheduled = false

    private fun flushMove() {
        handler.removeCallbacks(flushRunnable)
        hasFlushScheduled = false
        val ix = accDx.roundToInt()
        val iy = accDy.roundToInt()
        if (ix != 0 || iy != 0) {
            send(Protocol.move(ix, iy))
            accDx -= ix
            accDy -= iy
        }
    }

    private fun finishTouch(e: MotionEvent) {
        val dt = e.eventTime - downTime
        if (twoFinger) {
            // Chạm 2 ngón nhanh, không trượt = chuột phải.
            if (!twoMoved && e.eventTime - twoDownTime < 450 && dt < 800) {
                send(Protocol.RIGHT_CLICK)
                performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            }
            return
        }
        if (longFired) return
        if (mode == Mode.MOUSE) {
            if (!moved && dt < 400) {
                send(Protocol.LEFT_CLICK)
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            return
        }
        // Chế độ VUỐT
        val dx = e.x - downX
        val dy = e.y - downY
        val minSwipe = 40f * density
        if (hypot(dx, dy) >= minSwipe) {
            val dir = if (abs(dx) > abs(dy)) {
                if (dx > 0) 'R' else 'L'
            } else {
                if (dy > 0) 'D' else 'U'
            }
            send(Protocol.swipe(dir))
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        } else if (!moved && dt < 400) {
            handleTapInSwipeMode(e.eventTime)
        }
    }

    /** Chạm đôi được nhận ra bằng cách trì hoãn chạm đơn ~280ms (chỉ ở chế độ Vuốt). */
    private fun handleTapInSwipeMode(now: Long) {
        val pending = pendingTap
        if (pending != null && now - lastTapTime < 300) {
            handler.removeCallbacks(pending)
            pendingTap = null
            send(Protocol.DOUBLE_TAP)
            performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            return
        }
        lastTapTime = now
        val r = Runnable {
            pendingTap = null
            send(Protocol.TAP)
        }
        pendingTap = r
        handler.postDelayed(r, 280)
    }

    private fun onButton(which: Int) {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (which == 1) {
            mode = if (mode == Mode.MOUSE) Mode.SWIPE else Mode.MOUSE
        } else {
            send(Protocol.CYCLE_PROFILE)
        }
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }
}
