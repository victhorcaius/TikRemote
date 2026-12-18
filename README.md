# TikRemote — điều khiển TikTok từ xa bằng Galaxy Watch4 Classic

Hai app dùng chung một mã nguồn Gradle:

- **`wear/`** (chạy trên đồng hồ): màn hình đồng hồ thành touchpad, bezel xoay thành con lăn/công tắc.
- **`phone/`** (chạy trên điện thoại Android): nhận lệnh, vẽ con trỏ, thực hiện chạm/vuốt thật bằng dịch vụ Trợ năng, và có màn hình cài đặt toàn bộ cách vuốt.

Kết nối: **Bluetooth Classic (RFCOMM) trực tiếp** giữa hai app, qua cặp đôi Bluetooth sẵn có của đồng hồ và điện thoại. Điện thoại là máy chủ (chạy trong dịch vụ Trợ năng), đồng hồ tự nối tới. Không cần mạng, Google Play Services hay app Wear OS.

> **Trạng thái: mã nguồn CHƯA được biên dịch hay chạy thử.** Môi trường tôi làm việc không có Android SDK nên tôi chỉ tự rà soát kỹ từng file. Rất có thể còn lỗi biên dịch nhỏ hoặc cần chỉnh khi chạy thật (xem phần "Giới hạn").

## Cách dùng trên đồng hồ

| Thao tác | Chế độ CHUỘT (mặc định) | Chế độ VUỐT |
|---|---|---|
| Trượt 1 ngón | Di chuyển con trỏ trên điện thoại | Vuốt 4 hướng (gán được) |
| Chạm 1 ngón | **Chuột trái** (chạm tại con trỏ) | Chạm giữa màn hình (tạm dừng/phát) |
| Chạm 2 ngón cùng lúc | **Chuột phải** (mặc định: Quay lại) | — |
| Giữ 1 ngón (~0,5 giây), nhấc ra | Nhấn giữ tại con trỏ | — |
| Giữ 1 ngón rồi **trượt** | **Kéo thả**: giữ và kéo con trỏ, nhấc ngón là thả | — |
| Chạm đôi | — | Thả tim |
| Bezel xoay | Theo **hồ sơ bezel** đang chọn | Theo hồ sơ bezel |

Hai nút tròn ở dưới màn hình đồng hồ: **trái = đổi chế độ Chuột/Vuốt**, **phải = đổi hồ sơ bezel**.

### Bezel: con lăn và công tắc
Có 4 hồ sơ, mỗi hồ sơ gán một chức năng cho xoay thuận và xoay ngược (đổi tên và gán lại trong app điện thoại):

1. **Cuộn** (mặc định): xoay như con lăn chuột. Mỗi nấc lăn một đoạn tại vị trí con trỏ; xoay nhanh được gom thành một cú vuốt dài.
2. **Video**: xoay thuận = video tiếp theo, xoay ngược = video trước.
3. **Âm lượng**: tăng/giảm âm lượng.
4. **Tự cuộn**: bezel là công tắc. Xoay thuận = bật tự cuộn, xoay ngược = tắt.

Mỗi hướng xoay gán được **bất kỳ chức năng nào**: nhanh/chậm tự cuộn, thả tim, quay lại, về màn hình chính, đưa con trỏ về giữa, chạy macro 1-3, thậm chí "chuyển hồ sơ kế tiếp" (để bezel tự chuyển hồ sơ).

### Macro (tự động hóa chạm/vuốt tùy chỉnh)
Soạn trong app điện thoại, gán vào cử chỉ hoặc bezel. Tọa độ là **phần trăm** màn hình nên không phụ thuộc độ phân giải:

```
# Xem 5 video, mỗi video 6 giây, rồi thả tim video cuối
REPEAT 5
WAIT 6000
SWIPE 50 75 50 25 180
END
DOUBLE 50 45
```
Lệnh: `TAP x y`, `DOUBLE x y`, `LONG x y [ms]`, `SWIPE x1 y1 x2 y2 [ms]`, `WAIT ms`, `BACK`, `HOME`, `REPEAT n … END` (lồng được). Có nút "Kiểm tra cú pháp" và "Chạy thử".

## Build khi chỉ có điện thoại (Termux / proot Debian)

Gradle của Android tải `aapt2` và build-tools bản **x86_64**, không chạy được trên điện thoại (aarch64). Có hai đường:

### Cách A (khuyên dùng): build trên GitHub Actions
1. Tạo repo GitHub (private cũng được), đẩy cả thư mục `tikremote` lên (có sẵn `.github/workflows/build.yml`).
   Trong Termux: `pkg install git`, rồi `git init && git add . && git commit -m init`, thêm remote và `git push`.
2. Vào tab **Actions** của repo, chờ workflow "Build TikRemote" chạy xong (khoảng 5-10 phút).
3. Tải artifact **TikRemote-apk**: có `phone-debug.apk` và `wear-debug.apk`. Hai app không còn cần cùng chữ ký nữa.
4. Bluetooth kết nối trực tiếp nên không cần Google Play Services.
5. Cài điện thoại: mở file `phone-debug.apk` trực tiếp. Cài đồng hồ: xem bên dưới.

Nếu workflow báo lỗi biên dịch, gửi tôi nguyên văn phần lỗi (dòng có `e: file:///...`) để tôi sửa.

### Cách B: build ngay trong proot (chưa kiểm chứng, dễ vỡ)
Cần: JDK 17 aarch64, Gradle 8.7 (bản `apt` của Debian quá cũ, hãy tải gói zip từ gradle.org), Android cmdline-tools (viết bằng Java nên chạy được), `platforms;android-34`, và `aapt2` bản aarch64 (ví dụ từ dự án `lzhiyong/android-sdk-tools`). Sau đó thêm vào `gradle.properties`:
```
android.aapt2FromMavenOverride=/đường/dẫn/tới/aapt2
```
Gradle ngốn nhiều RAM, nên đặt `org.gradle.jvmargs=-Xmx1g` và dùng `--no-daemon`. Có thể chậm hoặc bị hệ điều hành giết tiến trình.

### Cài APK lên đồng hồ từ Termux (không cần proot)
```
pkg install android-tools
adb pair IP:CỔNG_GHÉP        # nhập mã ghép trên đồng hồ
adb connect IP:CỔNG
adb -s IP:CỔNG install wear-debug.apk
```
Đồng hồ: Cài đặt → Tùy chọn nhà phát triển → Gỡ lỗi qua Wi-Fi. Đây là chính bước bạn đã làm khi chạy công cụ dọn đồng hồ.

## Cài đặt

### 1. Build
Cần **Android Studio Koala (2024.1.1) trở lên** (JDK 17 đi kèm). Mở thư mục `tikremote`, đợi Gradle sync.


### 2. Cài lên điện thoại
Bật Gỡ lỗi USB trên điện thoại, nối cáp, chạy cấu hình **phone** trong Android Studio (hoặc `./gradlew :phone:installDebug`).

### 3. Cài lên đồng hồ
Dùng lại kết nối ADB Wi-Fi bạn đã bật cho công cụ dọn đồng hồ:
```
adb connect IP:CỔNG
./gradlew :wear:assembleDebug
adb -s IP:CỔNG install wear/build/outputs/apk/debug/wear-debug.apk
```
App của bạn tự cài nên **không bị công cụ Watch Optimizer động tới**. Công cụ dọn đồng hồ không động tới Bluetooth.

### 4. Cho phép Trợ năng trên điện thoại
Mở app **TikRemote** trên điện thoại → "Mở cài đặt Trợ năng" → bật dịch vụ **TikRemote điều khiển từ đồng hồ**.
Android 13 trở lên: nếu công tắc bị mờ, vào Thông tin ứng dụng → dấu ba chấm → **Cho phép cài đặt bị hạn chế**, rồi bật lại.

### 5. Dùng
Mở TikTok trên điện thoại, mở TikRemote trên đồng hồ. Dòng trạng thái trên đồng hồ báo **Sẵn sàng** là xong.

## Thoát app trên đồng hồ
Thao tác vuốt từ mép trái sang phải để thoát đã bị tắt (dễ chạm nhầm khi dùng làm touchpad). Muốn thoát, bấm **phím Back** (phím dưới bên phải của Galaxy Watch4 Classic) hoặc phím Home.

## Quyền riêng tư và an toàn
- Dịch vụ Trợ năng **chỉ gửi cử chỉ** (`canPerformGestures`), khai báo `canRetrieveWindowContent=false` nên **không đọc nội dung màn hình**. Nó chỉ nhìn tên app ở phía trước để biết có phải TikTok không.
- Không xin quyền mạng, không có Internet.
- Có tuỳ chọn **chỉ hoạt động khi TikTok đang mở** (mặc định TẮT: dùng được ở mọi app). Bật trong cài đặt điện thoại nếu muốn giới hạn; gói áp dụng: `com.zhiliaoapp.musically` và `com.ss.android.ugc.trill`.
- Rời app đồng hồ (về mặt đồng hồ) thì gửi lệnh dừng macro/tự cuộn.
- Tự cuộn và macro là tự động hóa; nếu dùng quá nhiều TikTok có thể coi là hành vi bất thường. Tự cân nhắc khi dùng.

## Cấu trúc
```
shared/…/Protocol.kt          giao thức văn bản (dùng chung 2 module)
phone/…/ControlService.kt     Trợ năng: con trỏ, chạm/vuốt, bezel, tự cuộn, macro
phone/…/WearReceiver.kt       nhận lệnh từ đồng hồ
phone/…/MainActivity.kt       màn hình cài đặt (dựng bằng mã)
phone/…/Prefs.kt, Action.kt   cài đặt và danh sách chức năng
phone/…/MacroEngine.kt        bộ phân tích macro
wear/…/PadView.kt             touchpad: di chuột, chạm, chạm 2 ngón, vuốt
wear/…/PhoneLink.kt           tìm điện thoại, gửi lệnh, nhận trạng thái
wear/…/MainActivity.kt        đọc bezel (ROTARY_ENCODER) và ghép các phần
```

## Giới hạn và cách xử lý khi gặp sự cố
- **Chưa biên dịch/thử trên thiết bị thật.** Nếu Gradle báo lỗi, gửi nguyên văn lỗi cho tôi để sửa.
- **Bezel xoay ngược chiều?** Bật "Đảo chiều xoay" trong cài đặt điện thoại. Mã giả định xoay cùng chiều kim đồng hồ cho giá trị âm (theo quy ước Wear OS), chưa kiểm chứng trên Galaxy Watch4 Classic.
- **Bezel không phản hồi?** Một số firmware chỉ chuyển sự kiện bezel cho view đang focus; app đã xin focus nhưng cần thử thực tế.
- **Đồng hồ cứ "Đang tìm điện thoại…"**: đọc dòng nhỏ dưới nó.
  - "Hãy cho phép Bluetooth": cấp quyền Thiết bị ở gần/Bluetooth cho app trên đồng hồ (Cài đặt → Ứng dụng → TikRemote → Quyền).
  - "Đồng hồ chưa ghép Bluetooth…": ghép lại đồng hồ với điện thoại.
  - "Không nối được…": mở TikRemote trên điện thoại, cấp quyền Bluetooth, bật dịch vụ Trợ năng (máy chủ Bluetooth chỉ chạy khi Trợ năng đang bật), bật Bluetooth, và tắt tối ưu pin cho TikRemote.
- **"Chưa bật Trợ năng"**: dịch vụ bị hệ điều hành tắt (một số hãng tự tắt app nền). Bật lại và tắt tối ưu pin cho TikRemote.
- Điện thoại ở màn hình khóa: cử chỉ không có tác dụng.
- Con trỏ chỉ là hình vẽ phủ lên; TikTok thấy một cú chạm bình thường tại vị trí đó.
- Pin đồng hồ: app giữ màn hình sáng khi đang mở. Đóng app khi không dùng.
