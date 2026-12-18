package com.tikremote.phone

/** Mọi chức năng có thể gán cho cử chỉ trên đồng hồ hoặc bezel. */
enum class Action(val label: String) {
    NONE("Không làm gì"),
    TAP_CURSOR("Chạm tại con trỏ (chuột trái)"),
    DOUBLE_TAP_CURSOR("Chạm đôi tại con trỏ"),
    LONG_PRESS_CURSOR("Nhấn giữ / kéo thả tại con trỏ"),
    TAP_CENTER("Chạm giữa màn hình (tạm dừng/phát)"),
    LIKE("Thả tim (chạm đôi giữa màn hình)"),
    NEXT_VIDEO("Video tiếp theo (vuốt lên)"),
    PREV_VIDEO("Video trước (vuốt xuống)"),
    SWIPE_LEFT("Vuốt sang trái"),
    SWIPE_RIGHT("Vuốt sang phải"),
    SCROLL_DOWN_AT_CURSOR("Lăn xuống tại con trỏ"),
    SCROLL_UP_AT_CURSOR("Lăn lên tại con trỏ"),
    BACK("Quay lại"),
    HOME("Về màn hình chính"),
    VOLUME_UP("Tăng âm lượng"),
    VOLUME_DOWN("Giảm âm lượng"),
    AUTO_SCROLL_TOGGLE("Tự cuộn: bật/tắt"),
    AUTO_SCROLL_ON("Tự cuộn: BẬT"),
    AUTO_SCROLL_OFF("Tự cuộn: TẮT"),
    AUTO_SCROLL_FASTER("Tự cuộn: nhanh hơn (-1 giây)"),
    AUTO_SCROLL_SLOWER("Tự cuộn: chậm hơn (+1 giây)"),
    BEZEL_NEXT_PROFILE("Chuyển hồ sơ bezel kế tiếp"),
    CURSOR_CENTER("Đưa con trỏ về giữa màn hình"),
    MACRO_1("Chạy macro 1"),
    MACRO_2("Chạy macro 2"),
    MACRO_3("Chạy macro 3");

    companion object {
        fun from(name: String?, default: Action): Action =
            values().firstOrNull { it.name == name } ?: default
    }
}
