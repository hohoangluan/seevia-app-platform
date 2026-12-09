# Kiểm tra liên lạc qua SIM và danh bạ SeeVia

AB gửi lệnh gọi, nhắn và khẩn cấp cho điện thoại đã ghép với kính. Điện thoại thực hiện qua
SIM và gửi report về AB. Tin đến có thể là SMS hoặc thông báo ứng dụng được hỗ trợ.
Xem [giao thức app](../../docs/MOBILE_APP_PROTOCOL.md#7-liên-lạc-qua-sim-và-danh-bạ-người-thân).

## Kiểm tra bằng môi trường thử

Dùng [PostgreSQL thử của AB](../../server/README.md#kiểm-thử) và các report giả lập.
Chỉ cấp dữ liệu tổng hợp cho máy chủ thử. Các ca bên dưới không cần điện thoại hay SIM thật.

| Luồng | Kiểm tra |
|---|---|
| Gọi và nhắn SIM | Gửi lệnh `contact_call` hoặc `contact_sms` cho kính đã ghép. Kiểm `202`, điện thoại giả nhận đúng action, báo kết quả và AB trả trạng thái cuối. |
| SOS SIM | Gửi `emergency_call`, để điện thoại giả báo thành công, thiếu quyền hoặc không báo. Kiểm trạng thái cuối và thống kê SOS. |
| Tin đến và đọc tin | Gửi `device/event` với dữ liệu SMS/tin app. Xác minh callback đúng kính. Lệnh `sms_read` trả hộp rỗng hoặc các tin gần đây từ điện thoại giả. |
| Danh bạ | Mời và chấp nhận bằng hai tài khoản thử. Xác minh danh bạ kính có tên và alias khi liên kết hoạt động, rồi bỏ tên khi thu hồi. |
| Android | Chạy `testDebugUnitTest assembleDebug lintDebug`. Màn hình Người thân hiển thị liên kết và lời mời. Lệnh thoại điện thoại giữ trạng thái kính, mở mục và xác nhận SOS. |
