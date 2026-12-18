package com.tikremote.shared

/**
 * Giao thức văn bản rất gọn giữa đồng hồ và điện thoại, gửi qua Bluetooth Classic (RFCOMM)
 * trực tiếp giữa hai máy đã ghép. Mỗi dòng (kết thúc bằng '\n') là một lệnh hoặc một trạng thái.
 * File này được dùng chung cho cả hai module (xem sourceSets trong build.gradle.kts).
 */
object Protocol {
    /** UUID dịch vụ RFCOMM: điện thoại lắng nghe, đồng hồ kết nối tới. */
    const val BT_UUID = "7b6b1e0e-4f3c-4c58-9a0e-7a7d6f8f2b11"
    const val BT_NAME = "TikRemote"

    // Đồng hồ -> điện thoại
    const val HELLO = "H"                  // nhịp tim: hỏi trạng thái
    const val LEFT_CLICK = "C L"           // chạm 1 ngón
    const val RIGHT_CLICK = "C R"          // chạm 2 ngón cùng lúc
    const val LONG_PRESS = "C P"           // giữ 1 ngón không di chuyển
    const val DOUBLE_TAP = "C D"           // chạm đôi (chế độ vuốt)
    const val TAP = "T"                    // chạm (chế độ vuốt)
    const val CYCLE_PROFILE = "P"          // chuyển hồ sơ bezel
    const val STOP_ALL = "X"               // dừng macro / tự cuộn / hàng đợi
    const val DRAG = "G"                   // giữ rồi kéo: "G 1" bắt đầu giữ, "G 0" thả
    const val DRAG_START = "G 1"
    const val DRAG_END = "G 0"

    fun move(dx: Int, dy: Int): String = "M $dx $dy"
    fun swipe(dir: Char): String = "S $dir"          // U D L R
    fun bezel(steps: Int): String = "B $steps"        // dương = xoay cùng chiều kim đồng hồ

    // Điện thoại -> đồng hồ
    const val ST_READY = "READY"
    const val ST_NO_ACCESS = "NO_ACCESS"      // chưa bật dịch vụ Trợ năng
    const val ST_NOT_TARGET = "NOT_TARGET"    // TikTok chưa ở phía trước

    data class Status(val state: String, val profile: String, val auto: Boolean)

    fun encode(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)

    fun decode(b: ByteArray): String = String(b, Charsets.UTF_8)

    fun encodeStatus(state: String, profile: String, auto: Boolean): String =
        state + "|" + profile.replace('|', ' ') + "|" + (if (auto) "1" else "0")

    fun decodeStatus(s: String): Status {
        val p = s.split('|')
        return Status(p.getOrElse(0) { ST_READY }, p.getOrElse(1) { "" }, p.getOrElse(2) { "0" } == "1")
    }
}
