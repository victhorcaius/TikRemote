package com.tikremote.phone

import android.content.Context
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Toàn bộ cài đặt người dùng, lưu trong SharedPreferences. */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("tikremote", Context.MODE_PRIVATE)

    private inner class IntP(private val key: String, private val def: Int) : ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): Int = sp.getInt(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            sp.edit().putInt(key, value).apply()
        }
    }

    private inner class BoolP(private val key: String, private val def: Boolean) : ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): Boolean = sp.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            sp.edit().putBoolean(key, value).apply()
        }
    }

    private inner class StrP(private val key: String, private val def: String) : ReadWriteProperty<Any?, String> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): String = sp.getString(key, def) ?: def
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) {
            sp.edit().putString(key, value).apply()
        }
    }

    // Con trỏ
    var sensitivityPct by IntP("sens", 100)
    var accel by BoolP("accel", true)
    var cursorHideSec by IntP("cursor_hide", 4)

    // Giới hạn app
    var onlyTarget by BoolP("only_target", false)
    var targetApps by StrP("targets", "com.zhiliaoapp.musically,com.ss.android.ugc.trill")

    // Vuốt / lăn
    var swipeLenPct by IntP("swipe_len", 44)
    var swipeMs by IntP("swipe_ms", 180)
    var scrollStepPct by IntP("scroll_step", 18)
    var scrollMs by IntP("scroll_ms", 110)

    // Bezel
    var bezelDebounceMs by IntP("bezel_deb", 300)
    var bezelInvert by BoolP("bezel_inv", false)
    var bezelCurrent by IntP("bz_cur", 0)

    // Tự cuộn
    var autoSec by IntP("auto_sec", 8)
    var autoJitterPct by IntP("auto_jit", 25)

    fun action(key: String): Action =
        Action.from(sp.getString("act_$key", null), DEFAULTS[key] ?: Action.NONE)

    fun setAction(key: String, a: Action) {
        sp.edit().putString("act_$key", a.name).apply()
    }

    fun bezelName(i: Int): String = sp.getString("bz${i}_name", null) ?: BZ_NAMES[i]
    fun setBezelName(i: Int, v: String) { sp.edit().putString("bz${i}_name", v).apply() }
    fun bezelCw(i: Int): Action = Action.from(sp.getString("bz${i}_cw", null), BZ_CW[i])
    fun bezelCcw(i: Int): Action = Action.from(sp.getString("bz${i}_ccw", null), BZ_CCW[i])
    fun setBezelCw(i: Int, a: Action) { sp.edit().putString("bz${i}_cw", a.name).apply() }
    fun setBezelCcw(i: Int, a: Action) { sp.edit().putString("bz${i}_ccw", a.name).apply() }

    fun macroName(i: Int): String = sp.getString("macro${i}_name", null) ?: "Macro ${i + 1}"
    fun setMacroName(i: Int, v: String) { sp.edit().putString("macro${i}_name", v).apply() }
    fun macroScript(i: Int): String = sp.getString("macro${i}_src", null) ?: MACRO_EXAMPLES[i]
    fun setMacroScript(i: Int, v: String) { sp.edit().putString("macro${i}_src", v).apply() }

    companion object {
        const val PROFILE_COUNT = 4

        /** Mặc định cho từng cử chỉ. Khóa dùng trong act_<khóa>. */
        val DEFAULTS: Map<String, Action> = mapOf(
            "lclick" to Action.TAP_CURSOR,        // chạm 1 ngón (chế độ chuột)
            "rclick" to Action.BACK,              // chạm 2 ngón (chế độ chuột)
            "long" to Action.LONG_PRESS_CURSOR,   // giữ 1 ngón (chế độ chuột)
            "tap" to Action.TAP_CENTER,           // chạm (chế độ vuốt)
            "double" to Action.LIKE,              // chạm đôi (chế độ vuốt)
            "su" to Action.NEXT_VIDEO,            // vuốt lên trên đồng hồ
            "sd" to Action.PREV_VIDEO,            // vuốt xuống
            "sl" to Action.SWIPE_LEFT,
            "sr" to Action.BACK
        )

        val BZ_NAMES = listOf("Cuộn", "Video", "Âm lượng", "Tự cuộn")
        val BZ_CW = listOf(
            Action.SCROLL_DOWN_AT_CURSOR, Action.NEXT_VIDEO, Action.VOLUME_UP, Action.AUTO_SCROLL_ON
        )
        val BZ_CCW = listOf(
            Action.SCROLL_UP_AT_CURSOR, Action.PREV_VIDEO, Action.VOLUME_DOWN, Action.AUTO_SCROLL_OFF
        )

        val MACRO_EXAMPLES = listOf(
            "# Video kế tiếp rồi thả tim\nSWIPE 50 75 50 25 180\nWAIT 700\nDOUBLE 50 45",
            "# Xem 5 video, mỗi video 6 giây\nREPEAT 5\nWAIT 6000\nSWIPE 50 75 50 25 180\nEND",
            "# Chạm vào vị trí tương đối trên màn hình (phần trăm)\nTAP 90 55"
        )
    }
}
