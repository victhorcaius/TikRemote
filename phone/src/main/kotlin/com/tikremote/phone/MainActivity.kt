package com.tikremote.phone

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

/** Màn hình cài đặt: cách vuốt, ánh xạ cử chỉ, hồ sơ bezel, macro. Giao diện dựng bằng mã, không dùng XML. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var statusView: TextView
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        title = getString(R.string.app_name)

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        setContentView(ScrollView(this).apply { addView(root) })
        build()
        // Android 12+: cần quyền BLUETOOTH_CONNECT để nhận kết nối từ đồng hồ.
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val svc = ControlService.instance
        val a11y = if (svc != null) {
            "Trợ năng: ĐANG BẬT. Đồng hồ có thể điều khiển điện thoại."
        } else {
            "Trợ năng: CHƯA BẬT. Hãy bật dịch vụ \"TikRemote điều khiển từ đồng hồ\" trong Cài đặt > Trợ năng."
        }
        val bt = if (svc != null) "\nBluetooth: " + svc.btDiag() else ""
        val fg = if (svc != null) "\nỨng dụng phía trước gần nhất: " + svc.foregroundDiag().ifEmpty { "(chưa có)" } else ""
        val log = if (svc != null && svc.seenLog().isNotEmpty()) "\nCửa sổ vừa thấy (mới nhất ở trên):\n" + svc.seenLog() else ""
        statusView.text = a11y + bt + fg + log
    }

    private fun build() {
        root.addView(heading("TikRemote"))
        statusView = text("")
        root.addView(statusView)
        root.addView(button("Mở cài đặt Trợ năng") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(text("Android 13 trở lên: nếu công tắc Trợ năng bị mờ vì ứng dụng cài ngoài cửa hàng, hãy mở Thông tin ứng dụng, bấm dấu ba chấm ở góc trên và chọn \"Cho phép cài đặt bị hạn chế\", rồi bật lại."))
        root.addView(button("Mở Thông tin ứng dụng") {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        })

        // ---- Phạm vi
        root.addView(heading("Phạm vi"))
        root.addView(check("Chỉ hoạt động khi TikTok đang mở", prefs.onlyTarget) { prefs.onlyTarget = it })
        root.addView(text("Tên gói app được phép (cách nhau bằng dấu phẩy). TikTok toàn cầu: com.zhiliaoapp.musically, TikTok châu Á/Việt Nam: com.ss.android.ugc.trill"))
        root.addView(edit(prefs.targetApps, false) { prefs.targetApps = it })

        // ---- Con trỏ
        root.addView(heading("Con trỏ chuột (chế độ Chuột)"))
        root.addView(seek("Độ nhạy", 30, 300, prefs.sensitivityPct, "%") { prefs.sensitivityPct = it })
        root.addView(check("Tăng tốc con trỏ khi vuốt nhanh", prefs.accel) { prefs.accel = it })
        root.addView(seek("Tự ẩn con trỏ sau (0 = không ẩn)", 0, 20, prefs.cursorHideSec, " giây") { prefs.cursorHideSec = it })

        // ---- Cử chỉ chuột
        root.addView(heading("Cử chỉ trên đồng hồ: chế độ Chuột"))
        root.addView(actionSpinner("Chạm 1 ngón (chuột trái)", prefs.action("lclick")) { prefs.setAction("lclick", it) })
        root.addView(actionSpinner("Chạm 2 ngón cùng lúc (chuột phải)", prefs.action("rclick")) { prefs.setAction("rclick", it) })
        root.addView(actionSpinner("Giữ 1 ngón không di chuyển", prefs.action("long")) { prefs.setAction("long", it) })

        // ---- Cử chỉ vuốt
        root.addView(heading("Cử chỉ trên đồng hồ: chế độ Vuốt"))
        root.addView(actionSpinner("Vuốt lên", prefs.action("su")) { prefs.setAction("su", it) })
        root.addView(actionSpinner("Vuốt xuống", prefs.action("sd")) { prefs.setAction("sd", it) })
        root.addView(actionSpinner("Vuốt trái", prefs.action("sl")) { prefs.setAction("sl", it) })
        root.addView(actionSpinner("Vuốt phải", prefs.action("sr")) { prefs.setAction("sr", it) })
        root.addView(actionSpinner("Chạm 1 lần", prefs.action("tap")) { prefs.setAction("tap", it) })
        root.addView(actionSpinner("Chạm đôi", prefs.action("double")) { prefs.setAction("double", it) })

        // ---- Cách vuốt trên điện thoại
        root.addView(heading("Cách vuốt trên điện thoại"))
        root.addView(seek("Độ dài cú vuốt video", 20, 80, prefs.swipeLenPct, "% chiều cao") { prefs.swipeLenPct = it })
        root.addView(seek("Thời gian cú vuốt video", 60, 600, prefs.swipeMs, " ms") { prefs.swipeMs = it })
        root.addView(seek("Mỗi nấc lăn cuộn", 5, 50, prefs.scrollStepPct, "% chiều cao") { prefs.scrollStepPct = it })
        root.addView(seek("Thời gian cú lăn", 50, 400, prefs.scrollMs, " ms") { prefs.scrollMs = it })
        root.addView(button("Thử vuốt video tiếp theo") { test(Action.NEXT_VIDEO) })
        root.addView(button("Thử lăn xuống tại con trỏ") { test(Action.SCROLL_DOWN_AT_CURSOR) })

        // ---- Bezel
        root.addView(heading("Bezel xoay"))
        root.addView(text("Mỗi hồ sơ gán một chức năng cho xoay thuận và xoay ngược chiều kim đồng hồ. Trên đồng hồ, chạm nút phải ở dưới màn hình để đổi hồ sơ. Hồ sơ \"Cuộn\" hoạt động như con lăn chuột; \"Tự cuộn\" dùng bezel như công tắc bật/tắt."))
        root.addView(check("Đảo chiều xoay", prefs.bezelInvert) { prefs.bezelInvert = it })
        root.addView(seek("Chống lặp (chỉ áp dụng cho chức năng khác lăn)", 100, 1500, prefs.bezelDebounceMs, " ms") { prefs.bezelDebounceMs = it })
        for (i in 0 until Prefs.PROFILE_COUNT) {
            root.addView(text("Hồ sơ ${i + 1}").apply { setPadding(0, dp(12), 0, 0) })
            root.addView(edit(prefs.bezelName(i), false) { prefs.setBezelName(i, it) })
            root.addView(actionSpinner("Xoay thuận chiều kim đồng hồ", prefs.bezelCw(i)) { prefs.setBezelCw(i, it) })
            root.addView(actionSpinner("Xoay ngược chiều kim đồng hồ", prefs.bezelCcw(i)) { prefs.setBezelCcw(i, it) })
        }

        // ---- Tự cuộn
        root.addView(heading("Tự cuộn"))
        root.addView(seek("Thời gian giữa hai video", 2, 120, prefs.autoSec, " giây") { prefs.autoSec = it })
        root.addView(seek("Ngẫu nhiên hóa thời gian", 0, 60, prefs.autoJitterPct, "%") { prefs.autoJitterPct = it })
        root.addView(button("Bật tự cuộn thử") { ControlService.instance?.setAuto(true) ?: needService() })
        root.addView(button("Tắt tự cuộn") { ControlService.instance?.setAuto(false) ?: needService() })

        // ---- Macro
        root.addView(heading("Macro (tự động hóa chạm/vuốt)"))
        root.addView(text("Tọa độ là phần trăm màn hình (0-100). Lệnh: TAP x y, DOUBLE x y, LONG x y [ms], SWIPE x1 y1 x2 y2 [ms], WAIT ms, BACK, HOME, REPEAT n ... END. Dùng ; hoặc xuống dòng để ngăn cách, # để ghi chú. Gán macro vào cử chỉ hoặc bezel ở các mục trên."))
        for (i in 0 until 3) {
            root.addView(text("Macro ${i + 1}").apply { setPadding(0, dp(12), 0, 0) })
            root.addView(edit(prefs.macroName(i), false) { prefs.setMacroName(i, it) })
            root.addView(edit(prefs.macroScript(i), true) { prefs.setMacroScript(i, it) })
            root.addView(row(
                button("Kiểm tra cú pháp") { checkMacro(i) },
                button("Chạy thử") { ControlService.instance?.runMacro(i) ?: needService() }
            ))
        }
    }

    // ------------------------------------------------------------ hành vi

    private fun test(action: Action) {
        val svc = ControlService.instance
        if (svc == null) needService() else svc.perform(action)
    }

    private fun needService() {
        toast("Hãy bật dịch vụ Trợ năng của TikRemote trước.")
    }

    private fun checkMacro(i: Int) {
        try {
            val steps = MacroParser.flatten(MacroParser.parse(prefs.macroScript(i)))
            toast("Cú pháp hợp lệ: ${steps.size} bước.")
        } catch (e: MacroError) {
            toast(e.message ?: "Lỗi cú pháp")
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    // ----------------------------------------------------------- dựng view

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun heading(t: String): TextView = TextView(this).apply {
        text = t
        textSize = 20f
        setPadding(0, dp(24), 0, dp(8))
    }

    private fun text(t: String): TextView = TextView(this).apply {
        text = t
        textSize = 14f
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        for (v in views) {
            addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun check(label: String, value: Boolean, onChange: (Boolean) -> Unit): CheckBox =
        CheckBox(this).apply {
            text = label
            isChecked = value
            setOnCheckedChangeListener { _, checked -> onChange(checked) }
        }

    private fun edit(value: String, multiline: Boolean, onChange: (String) -> Unit): EditText =
        EditText(this).apply {
            setText(value)
            if (multiline) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 4
                gravity = android.view.Gravity.TOP
            } else {
                inputType = InputType.TYPE_CLASS_TEXT
                setSingleLine(true)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    onChange(s?.toString() ?: "")
                }
            })
        }

    private fun seek(label: String, min: Int, max: Int, value: Int, unit: String, onChange: (Int) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val caption = text("$label: $value$unit")
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = progress + min
                    caption.text = "$label: $v$unit"
                    if (fromUser) onChange(v)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        box.addView(caption)
        box.addView(bar)
        return box
    }

    private fun actionSpinner(label: String, current: Action, onPick: (Action) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(text(label))
        val all = Action.values()
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                all.map { it.label }
            )
            setSelection(current.ordinal)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    onPick(all[position])
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        box.addView(spinner)
        return box
    }
}
