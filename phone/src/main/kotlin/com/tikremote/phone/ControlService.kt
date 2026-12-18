package com.tikremote.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import com.tikremote.shared.Protocol
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.random.Random

/**
 * Trái tim của app điện thoại: nhận lệnh từ đồng hồ, vẽ con trỏ, và thực hiện cử chỉ chạm/vuốt
 * bằng Accessibility API (dispatchGesture). Mọi thứ chạy trên luồng chính.
 */
class ControlService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ControlService? = null

        /** Giữ yên bấy nhiêu ms trước khi bắt đầu kéo, để ứng dụng kịp nhận ra "nhấn giữ". */
        private val BUILTIN_TARGETS = listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.")

        /** Sau khi vào TikTok, bỏ qua các cửa sổ khác xuất hiện trong khoảng này (ms). */
        private const val SETTLE_MS = 2500L

        private const val DRAG_HOLD_MS = 350L
        private const val DRAG_SEG_MS = 40L
        private const val DRAG_KEEPALIVE_MS = 300L
        private const val DRAG_MAX_MS = 40_000L
    }

    private class Job(val build: () -> GestureDescription?, val done: (() -> Unit)?)

    private class CursorView(context: Context) : View(context) {
        var pressedLook = false
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.WHITE
        }

        override fun onDraw(canvas: Canvas) {
            val r = width / 2f
            fill.color = if (pressedLook) Color.argb(230, 255, 255, 255) else Color.argb(210, 255, 45, 85)
            canvas.drawCircle(r, r, r - 5f, fill)
            canvas.drawCircle(r, r, r - 5f, ring)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var bt: BtServer? = null
    private lateinit var wm: WindowManager

    private var cursorView: CursorView? = null
    private var cursorParams: WindowManager.LayoutParams? = null
    private var cx = 0f
    private var cy = 0f
    private var screenW = 1080
    private var screenH = 1920

    private var foregroundPkg = ""
    private var foregroundSince = 0L
    private val queue = ArrayDeque<Job>()
    private var busy = false

    private var autoRunning = false
    private var profile = 0
    private var lastBezelAt = 0L
    private var pendingScroll = 0
    private var macroToken = 0

    // ---- giữ rồi kéo (một nét chạm liên tục, nối nhiều đoạn)
    private var dragging = false
    private var dragEnding = false
    private var dragStroke: GestureDescription.StrokeDescription? = null
    private var dragLastX = 0f
    private var dragLastY = 0f
    private var dragStartAt = 0L
    private var dragLastAt = 0L

    private val hideCursorRunnable = Runnable { if (!dragging) removeCursor() }
    private val dragTick = object : Runnable {
        override fun run() {
            if (!dragging) return
            if (SystemClock.uptimeMillis() - dragStartAt > DRAG_MAX_MS) dragEnding = true
            dragPump()
            if (dragging) handler.postDelayed(this, 150)
        }
    }
    private val flushScrollRunnable = Runnable { flushScroll() }
    private val autoRunnable = object : Runnable {
        override fun run() {
            if (!autoRunning) return
            if (allowed()) perform(Action.NEXT_VIDEO)
            scheduleAuto()
        }
    }

    // ---------------------------------------------------------------- vòng đời

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = Prefs(this)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        updateScreenSize()
        cx = screenW / 2f
        cy = screenH / 2f
        profile = prefs.bezelCurrent.coerceIn(0, Prefs.PROFILE_COUNT - 1)
        bt?.stop()
        bt = BtServer(this, { line -> handle(line) }, { handler.post { stopAll() } }).also { it.start() }
        pushStatus()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // Bỏ qua cửa sổ của chính app này, thanh hệ thống, bàn phím và các cửa sổ nổi/dịch vụ
        // của hệ thống (không phải ứng dụng người dùng mở), kẻo chúng "cướp" vị trí phía trước.
        val now = SystemClock.uptimeMillis()
        val ignore = when {
            pkg == packageName -> "chính app"
            pkg == "com.android.systemui" -> "systemui"
            isIme(pkg) -> "bàn phím"
            !isRealApp(pkg) -> "không phải app"
            // Vừa vào TikTok: cửa sổ chuyển cảnh của trình khởi chạy tới muộn không phải là rời app.
            pkg != foregroundPkg && matchesTarget(foregroundPkg) && !matchesTarget(pkg) &&
                now - foregroundSince < SETTLE_MS -> "chuyển cảnh"
            else -> ""
        }
        note(pkg, ignore)
        if (ignore.isNotEmpty()) return
        if (pkg != foregroundPkg) {
            foregroundPkg = pkg
            foregroundSince = now
            if (!allowed()) removeCursor()
            pushStatus()
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        bt?.stop()
        bt = null
        stopAll()
        removeCursor()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        bt?.stop()
        bt = null
        instance = null
        super.onDestroy()
    }

    // ------------------------------------------------------------- nhận lệnh

    /** Gọi từ luồng bất kỳ (Bluetooth chạy ngoài luồng chính). */
    fun handle(msg: String) {
        handler.post { process(msg) }
    }

    private fun process(msg: String) {
        val t = msg.trim().split(' ')
        when (t[0]) {
            Protocol.HELLO -> {
                pushStatus()
                return
            }
            Protocol.CYCLE_PROFILE -> {
                cycleProfile()
                return
            }
            Protocol.STOP_ALL -> {
                stopAll()
                pushStatus()
                return
            }
            Protocol.DRAG -> if (t.getOrNull(1) == "0") {
                endDrag()
                return
            }
        }
        if (!allowed()) return
        when (t[0]) {
            Protocol.DRAG -> if (t.getOrNull(1) == "1") startDragOrAction()
            "M" -> if (t.size >= 3) onMove(t[1].toIntOrNull() ?: 0, t[2].toIntOrNull() ?: 0)
            "C" -> when (t.getOrNull(1)) {
                "L" -> perform(prefs.action("lclick"))
                "R" -> perform(prefs.action("rclick"))
                "P" -> perform(prefs.action("long"))
                "D" -> perform(prefs.action("double"))
            }
            "T" -> perform(prefs.action("tap"))
            "S" -> when (t.getOrNull(1)) {
                "U" -> perform(prefs.action("su"))
                "D" -> perform(prefs.action("sd"))
                "L" -> perform(prefs.action("sl"))
                "R" -> perform(prefs.action("sr"))
            }
            "B" -> onBezel(t.getOrNull(1)?.toIntOrNull() ?: 0)
        }
    }

    private fun allowed(): Boolean {
        if (!prefs.onlyTarget) return true
        if (foregroundPkg.isEmpty()) return true // chưa biết app nào: cho phép cho tới khi có sự kiện đầu tiên
        return matchesTarget(foregroundPkg)
    }

    /**
     * So khớp theo tiền tố, nên các bản TikTok khác nhau (thường, Lite, khu vực châu Á...) đều được nhận.
     * Danh sách có sẵn luôn được tính thêm vào danh sách bạn tự nhập.
     */
    private fun matchesTarget(pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        return (BUILTIN_TARGETS + targets()).any { pkg == it || pkg.startsWith(it) }
    }

    private fun targets(): List<String> =
        prefs.targetApps.split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    // ---- nhật ký các cửa sổ vừa thấy (để kiểm tra khi nhận diện TikTok sai)
    private val seen = ArrayDeque<String>()
    private var lastNoted = ""
    private val timeFmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)

    private fun note(pkg: String, ignoreReason: String) {
        if (pkg == lastNoted) return
        lastNoted = pkg
        val tail = if (ignoreReason.isEmpty()) "" else " [bỏ qua: $ignoreReason]"
        seen.addLast(timeFmt.format(java.util.Date()) + " " + pkg + tail)
        while (seen.size > 8) seen.removeFirst()
    }

    /** Các cửa sổ đã thấy, mới nhất ở trên cùng. */
    fun seenLog(): String = seen.reversed().joinToString("\n")

    private val realAppCache = HashMap<String, Boolean>()

    /** Ứng dụng có biểu tượng trên màn hình chính, hoặc chính là màn hình chính. */
    private fun isRealApp(pkg: String): Boolean = realAppCache.getOrPut(pkg) {
        try {
            if (packageManager.getLaunchIntentForPackage(pkg) != null) {
                true
            } else {
                val home = packageManager.resolveActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
                )
                home?.activityInfo?.packageName == pkg
            }
        } catch (e: Exception) {
            true
        }
    }

    /** Gói ứng dụng đang được coi là ở phía trước (để hiện trong app cho dễ kiểm tra). */
    fun foregroundDiag(): String =
        (if (foregroundPkg.isEmpty()) "(chưa có)" else foregroundPkg) +
            "\nGiới hạn TikTok: " + (if (prefs.onlyTarget) "BẬT" else "TẮT") +
            ", hiện tại " + (if (allowed()) "được phép" else "bị chặn")

    private fun isIme(pkg: String): Boolean = try {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .enabledInputMethodList.any { it.packageName == pkg }
    } catch (e: Exception) {
        false
    }

    // -------------------------------------------------------------- con trỏ

    @Suppress("DEPRECATION")
    private fun updateScreenSize() {
        val dm = DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(dm)
        screenW = dm.widthPixels
        screenH = dm.heightPixels
        cx = cx.coerceIn(0f, (screenW - 1).toFloat())
        cy = cy.coerceIn(0f, (screenH - 1).toFloat())
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun onMove(dx: Int, dy: Int) {
        updateScreenSize()
        var gain = prefs.sensitivityPct / 100f * (screenW / 400f)
        if (prefs.accel) {
            val speed = hypot(dx.toFloat(), dy.toFloat())
            gain *= 1f + 0.12f * min(speed, 10f)
        }
        cx = (cx + dx * gain).coerceIn(0f, (screenW - 1).toFloat())
        cy = (cy + dy * gain).coerceIn(0f, (screenH - 1).toFloat())
        showCursor()
        if (dragging) dragPump()
    }

    private fun showCursor() {
        val size = dp(28)
        val existing = cursorView
        if (existing == null) {
            val v = CursorView(this)
            val lp = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = (cx - size / 2f).toInt()
            lp.y = (cy - size / 2f).toInt()
            try {
                wm.addView(v, lp)
            } catch (e: Exception) {
                return
            }
            cursorView = v
            cursorParams = lp
        } else {
            val lp = cursorParams ?: return
            lp.x = (cx - size / 2f).toInt()
            lp.y = (cy - size / 2f).toInt()
            try {
                wm.updateViewLayout(existing, lp)
            } catch (e: Exception) {
                // View đã bị gỡ: sẽ tạo lại ở lần di chuyển sau.
                cursorView = null
            }
        }
        handler.removeCallbacks(hideCursorRunnable)
        if (prefs.cursorHideSec > 0) handler.postDelayed(hideCursorRunnable, prefs.cursorHideSec * 1000L)
    }

    private fun removeCursor() {
        handler.removeCallbacks(hideCursorRunnable)
        val v = cursorView ?: return
        cursorView = null
        cursorParams = null
        try {
            wm.removeView(v)
        } catch (e: Exception) {
        }
    }

    private fun flashCursor() {
        val v = cursorView ?: return
        v.pressedLook = true
        v.invalidate()
        handler.postDelayed({
            v.pressedLook = false
            v.invalidate()
        }, 120)
    }

    // ------------------------------------------------------------ cử chỉ

    private fun clampX(x: Float) = x.coerceIn(1f, (screenW - 2).toFloat())
    private fun clampY(y: Float) = y.coerceIn(1f, (screenH - 2).toFloat())

    private fun pointPath(x: Float, y: Float): Path = Path().apply { moveTo(clampX(x), clampY(y)) }

    private fun linePath(x1: Float, y1: Float, x2: Float, y2: Float): Path = Path().apply {
        moveTo(clampX(x1), clampY(y1))
        lineTo(clampX(x2), clampY(y2))
    }

    private fun tapGesture(x: Float, y: Float, ms: Long = 45): GestureDescription =
        GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(pointPath(x, y), 0, ms))
            .build()

    private fun doubleTapGesture(x: Float, y: Float): GestureDescription =
        GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(pointPath(x, y), 0, 45))
            .addStroke(GestureDescription.StrokeDescription(pointPath(x, y), 140, 45))
            .build()

    private fun swipeGesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): GestureDescription =
        GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(linePath(x1, y1, x2, y2), 0, ms.coerceAtLeast(30)))
            .build()

    private fun enqueue(done: (() -> Unit)? = null, build: () -> GestureDescription?) {
        if (queue.size >= 4) queue.removeFirst()
        queue.addLast(Job(build, done))
        pump()
    }

    private fun pump() {
        if (busy || dragging) return
        val job = queue.removeFirstOrNull() ?: return
        val gesture = try {
            job.build()
        } catch (e: Exception) {
            null
        }
        if (gesture == null) {
            job.done?.invoke()
            pump()
            return
        }
        busy = true
        val accepted = dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                busy = false
                job.done?.invoke()
                pump()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                busy = false
                job.done?.invoke()
                pump()
            }
        }, handler)
        if (!accepted) {
            busy = false
            job.done?.invoke()
            pump()
        }
    }

    // ---------------------------------------------------------------- giữ rồi kéo

    /**
     * Đồng hồ giữ ngón: nếu cử chỉ "giữ" là nhấn giữ tại con trỏ thì bắt đầu một nét chạm
     * kéo dài (theo con trỏ cho tới khi thả), còn không thì chạy chức năng đã gán.
     */
    private fun startDragOrAction() {
        val a = prefs.action("long")
        if (a != Action.LONG_PRESS_CURSOR) {
            perform(a)
            return
        }
        updateScreenSize()
        showCursor()
        if (Build.VERSION.SDK_INT < 26) {
            // Máy cũ không nối được nét chạm: chỉ nhấn giữ.
            flashCursor()
            val x = cx
            val y = cy
            enqueue { tapGesture(x, y, 650) }
            return
        }
        if (dragging) return
        dragging = true
        dragEnding = false
        dragStroke = null
        dragStartAt = SystemClock.uptimeMillis()
        dragLastAt = 0L
        cursorView?.let {
            it.pressedLook = true
            it.invalidate()
        }
        handler.removeCallbacks(dragTick)
        handler.postDelayed(dragTick, 150)
        dragPump()
    }

    /** Đồng hồ thả ngón (hoặc dừng tất cả): thả nét chạm ở vị trí con trỏ. */
    private fun endDrag() {
        if (!dragging) return
        dragEnding = true
        dragPump()
    }

    private fun finishDrag() {
        dragging = false
        dragEnding = false
        dragStroke = null
        handler.removeCallbacks(dragTick)
        cursorView?.let {
            it.pressedLook = false
            it.invalidate()
        }
        pump()
    }

    /** Gửi đoạn tiếp theo của nét kéo khi không có cử chỉ nào đang chạy. */
    private fun dragPump() {
        if (!dragging || busy) return
        if (Build.VERSION.SDK_INT < 26) {
            finishDrag()
            return
        }
        val now = SystemClock.uptimeMillis()
        val tx = clampX(cx)
        val ty = clampY(cy)
        val last = dragStroke
        val ending = dragEnding
        val stroke: GestureDescription.StrokeDescription
        if (last == null) {
            stroke = GestureDescription.StrokeDescription(pointPath(tx, ty), 0, DRAG_SEG_MS, !ending)
        } else {
            val movedEnough = hypot(tx - dragLastX, ty - dragLastY) > 1f
            if (!ending) {
                // Giữ yên một lúc đầu cho ứng dụng nhận ra nhấn giữ, rồi mới cho kéo.
                if (now - dragStartAt < DRAG_HOLD_MS) return
                // Không có gì mới: chỉ nối lại định kỳ để nét chạm không bị bỏ rơi.
                if (!movedEnough && now - dragLastAt < DRAG_KEEPALIVE_MS) return
            }
            val path = if (movedEnough) {
                linePath(dragLastX, dragLastY, tx, ty)
            } else {
                pointPath(dragLastX, dragLastY)
            }
            stroke = last.continueStroke(path, 0, DRAG_SEG_MS, !ending)
        }
        busy = true
        val accepted = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    busy = false
                    dragStroke = stroke
                    dragLastX = tx
                    dragLastY = ty
                    dragLastAt = SystemClock.uptimeMillis()
                    if (ending) finishDrag() else dragPump()
                    pump()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    busy = false
                    finishDrag()
                }
            },
            handler
        )
        if (!accepted) {
            busy = false
            finishDrag()
        }
    }

    private fun jitter(range: Float): Float = (Random.nextFloat() * 2f - 1f) * range

    private fun swipeVideo(up: Boolean) {
        updateScreenSize()
        val len = screenH * prefs.swipeLenPct / 100f
        val x = screenW / 2f + jitter(screenW * 0.04f)
        val mid = screenH * 0.5f + jitter(screenH * 0.02f)
        val y1 = if (up) mid + len / 2 else mid - len / 2
        val y2 = if (up) mid - len / 2 else mid + len / 2
        enqueue { swipeGesture(x, y1, x + jitter(screenW * 0.02f), y2, prefs.swipeMs.toLong()) }
    }

    private fun swipeSide(left: Boolean) {
        updateScreenSize()
        val len = screenW * 0.6f
        val y = screenH * 0.5f + jitter(screenH * 0.03f)
        val x1 = if (left) screenW * 0.5f + len / 2 else screenW * 0.5f - len / 2
        val x2 = if (left) screenW * 0.5f - len / 2 else screenW * 0.5f + len / 2
        enqueue { swipeGesture(x1, y, x2, y + jitter(screenH * 0.01f), prefs.swipeMs.toLong()) }
    }

    /** Lăn con lăn: gom nhiều nấc xoay nhanh thành một cú vuốt tại con trỏ. */
    private fun addScroll(dir: Int) {
        pendingScroll += dir
        handler.removeCallbacks(flushScrollRunnable)
        handler.postDelayed(flushScrollRunnable, 60)
    }

    private fun flushScroll() {
        val n = pendingScroll
        pendingScroll = 0
        if (n == 0) return
        updateScreenSize()
        val sign = if (n > 0) 1 else -1
        // Lăn xuống = nội dung đi lên = ngón tay vuốt từ dưới lên trên.
        val step = screenH * prefs.scrollStepPct / 100f * min(abs(n), 4)
        val y1 = cy + sign * step / 2
        val y2 = cy - sign * step / 2
        val x = cx
        showCursor()
        enqueue { swipeGesture(x, y1, x, y2, prefs.scrollMs.toLong()) }
    }

    // ------------------------------------------------------------ hành động

    fun perform(action: Action) {
        updateScreenSize()
        when (action) {
            Action.NONE -> {}
            Action.TAP_CURSOR -> {
                showCursor()
                flashCursor()
                val x = cx
                val y = cy
                enqueue { tapGesture(x, y) }
            }
            Action.DOUBLE_TAP_CURSOR -> {
                showCursor()
                flashCursor()
                val x = cx
                val y = cy
                enqueue { doubleTapGesture(x, y) }
            }
            Action.LONG_PRESS_CURSOR -> {
                showCursor()
                flashCursor()
                val x = cx
                val y = cy
                enqueue { tapGesture(x, y, 650) }
            }
            Action.TAP_CENTER -> enqueue { tapGesture(screenW / 2f, screenH * 0.45f) }
            Action.LIKE -> enqueue { doubleTapGesture(screenW / 2f, screenH * 0.45f) }
            Action.NEXT_VIDEO -> swipeVideo(true)
            Action.PREV_VIDEO -> swipeVideo(false)
            Action.SWIPE_LEFT -> swipeSide(true)
            Action.SWIPE_RIGHT -> swipeSide(false)
            Action.SCROLL_DOWN_AT_CURSOR -> addScroll(1)
            Action.SCROLL_UP_AT_CURSOR -> addScroll(-1)
            Action.BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            Action.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            Action.VOLUME_UP -> adjustVolume(AudioManager.ADJUST_RAISE)
            Action.VOLUME_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER)
            Action.AUTO_SCROLL_TOGGLE -> setAuto(!autoRunning)
            Action.AUTO_SCROLL_ON -> setAuto(true)
            Action.AUTO_SCROLL_OFF -> setAuto(false)
            Action.AUTO_SCROLL_FASTER -> {
                prefs.autoSec = (prefs.autoSec - 1).coerceAtLeast(2)
                toast("Tự cuộn: ${prefs.autoSec} giây/video")
            }
            Action.AUTO_SCROLL_SLOWER -> {
                prefs.autoSec = (prefs.autoSec + 1).coerceAtMost(120)
                toast("Tự cuộn: ${prefs.autoSec} giây/video")
            }
            Action.BEZEL_NEXT_PROFILE -> cycleProfile()
            Action.CURSOR_CENTER -> {
                cx = screenW / 2f
                cy = screenH / 2f
                showCursor()
            }
            Action.MACRO_1 -> runMacro(0)
            Action.MACRO_2 -> runMacro(1)
            Action.MACRO_3 -> runMacro(2)
        }
    }

    private fun adjustVolume(direction: Int) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    // --------------------------------------------------------------- bezel

    private fun onBezel(steps: Int) {
        if (steps == 0) return
        val dir = if (prefs.bezelInvert) -steps else steps
        val action = if (dir > 0) prefs.bezelCw(profile) else prefs.bezelCcw(profile)
        if (action == Action.SCROLL_DOWN_AT_CURSOR || action == Action.SCROLL_UP_AT_CURSOR) {
            // Con lăn: mỗi nấc xoay đều được tính, được gom lại ở addScroll.
            for (k in 0 until abs(steps)) perform(action)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastBezelAt < prefs.bezelDebounceMs) return
        lastBezelAt = now
        perform(action)
    }

    private fun cycleProfile() {
        profile = (profile + 1) % Prefs.PROFILE_COUNT
        prefs.bezelCurrent = profile
        pushStatus()
    }

    // ------------------------------------------------------------ tự cuộn

    private fun scheduleAuto() {
        val base = prefs.autoSec * 1000.0
        val jit = base * prefs.autoJitterPct / 100.0
        val delay = (base + (Random.nextDouble() * 2.0 - 1.0) * jit).toLong().coerceAtLeast(1500L)
        handler.postDelayed(autoRunnable, delay)
    }

    fun setAuto(on: Boolean) {
        handler.removeCallbacks(autoRunnable)
        autoRunning = on
        if (on) scheduleAuto()
        pushStatus()
    }

    // --------------------------------------------------------------- macro

    fun runMacro(index: Int) {
        val steps = try {
            MacroParser.flatten(MacroParser.parse(prefs.macroScript(index)))
        } catch (e: MacroError) {
            toast("Macro ${index + 1}: ${e.message}")
            return
        }
        updateScreenSize()
        macroToken++
        runSteps(steps, 0, macroToken)
    }

    private fun px(percent: Float): Float = screenW * percent / 100f
    private fun py(percent: Float): Float = screenH * percent / 100f

    private fun runSteps(steps: List<MStep>, i: Int, token: Int) {
        if (token != macroToken || i >= steps.size) return
        val next: () -> Unit = { runSteps(steps, i + 1, token) }
        when (val s = steps[i]) {
            is MStep.Wait -> handler.postDelayed({ next() }, s.ms)
            is MStep.Back -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                handler.postDelayed({ next() }, 300)
            }
            is MStep.Home -> {
                performGlobalAction(GLOBAL_ACTION_HOME)
                handler.postDelayed({ next() }, 300)
            }
            is MStep.Tap -> enqueue(next) { tapGesture(px(s.x), py(s.y)) }
            is MStep.DoubleTap -> enqueue(next) { doubleTapGesture(px(s.x), py(s.y)) }
            is MStep.LongPress -> enqueue(next) { tapGesture(px(s.x), py(s.y), s.ms) }
            is MStep.Swipe -> enqueue(next) { swipeGesture(px(s.x1), py(s.y1), px(s.x2), py(s.y2), s.ms) }
            is MStep.Repeat -> next()
        }
    }

    // ------------------------------------------------------------ trạng thái

    fun stopAll() {
        macroToken++
        queue.clear()
        pendingScroll = 0
        handler.removeCallbacks(flushScrollRunnable)
        handler.removeCallbacks(autoRunnable)
        autoRunning = false
        endDrag()
    }

    private fun statusString(): String {
        val state = if (allowed()) Protocol.ST_READY else Protocol.ST_NOT_TARGET
        return Protocol.encodeStatus(state, prefs.bezelName(profile), autoRunning)
    }

    private fun pushStatus() {
        bt?.send(statusString())
    }

    /** Dòng trạng thái Bluetooth để app điện thoại hiển thị. */
    fun btDiag(): String = bt?.diag ?: ""

}
