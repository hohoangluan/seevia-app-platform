# Contract Matrix

Context cô đọng cho Phase P0. Matrix này chỉ tổng hợp contract đã công bố trong
`project_context.md` và timeout trong `architeture.md`; không tự chốt các điểm
đang mở.

Decision ID `D-01` đến `D-13` tương ứng với mục 1 đến 13 trong
[`CONTRACT_DECISIONS.md`](../CONTRACT_DECISIONS.md). Giá trị ở cột **Blocker**
phải được xử lý qua Decisions log trước khi dùng để bổ sung hành vi chưa có
trong source contract.

## Quy ước chung

- Base path function: `/api/v1/service`.
- Public auth: `Authorization: Bearer <client_token>`.
- Mọi POST dùng `Content-Type: application/json` và có hai trường chung:
  `device_id: string` (ID kính), `request_id: UUID string` do client sinh.
- Mọi function endpoint trả `HTTP 202`:
  `{status:"ok",data:{request_id,operation,request_state:"processing",status_url,accepted_at}}`.
- Synchronous error envelope:
  `{status:"error",error:{code,message,details}}`.
- Synchronous HTTP/code: `400 INVALID_REQUEST`, `401 UNAUTHORIZED`,
  `403 FORBIDDEN`, `404 REQUEST_NOT_FOUND`, `409 REQUEST_ID_CONFLICT`,
  `500 INTERNAL_ERROR`, `503 TARGET_UNAVAILABLE`.
- Exact validation policy còn bị chặn bởi `D-07`; semantics của
  `TARGET_UNAVAILABLE` bị chặn bởi `D-03`; timestamp `accepted_at` của duplicate
  idempotent request bị chặn bởi `D-10`; Public timeout error code bị chặn bởi
  `D-13` (`REPORT_TIMEOUT` hiện chỉ là internal blueprint reason).

Ký hiệu schema: `common` = `{device_id:string, request_id:uuid}`; `?` = trường
optional/conditional theo mô tả; literal được đặt trong dấu nháy; `A | B` là
union đã được contract nêu rõ.

## Public function endpoints

| Method + endpoint | Operation | Action | Timeout | Request schema (ngoài `common`) | Terminal `data.result` khi succeeded | Async error codes | Blocker Decision ID |
|---|---|---|---:|---|---|---|---|
| `POST /api/v1/service/ride/quote` | `ride_quote` | `ride_quote` | 60s | `current_location:{lat:number[-90..90],lng:number[-180..180]}`; `destination:{address?:string,lat?:number,lng?:number}`; address bắt buộc nếu không có coordinates, lat/lng phải đi cùng nhau | `{quote_id:string,product_type:string,price_estimate:{currency:string (ISO 4217),amount:number},eta_minutes:integer,expires_at:datetime}` | `INVALID_LOCATION`, `INVALID_DESTINATION`, `RIDE_ACCOUNT_NOT_CONNECTED`, `NO_RIDE_AVAILABLE`, `RIDE_PROVIDER_ERROR` | `D-07`, `D-11` |
| `POST /api/v1/service/ride/confirm` | `ride_confirm` | `ride_confirm` | 90s | `quote_id:string`; `confirm:boolean` | Confirm: `{quote_id:string,ride_id:string,ride_status:"requested"}`; cancel: `{quote_id:string,ride_id:null,ride_status:"cancelled"}` | `QUOTE_NOT_FOUND`, `QUOTE_EXPIRED`, `QUOTE_ALREADY_USED`, `RIDE_CONFIRM_FAILED` | `D-07` |
| `POST /api/v1/service/music/match` | — | — | HTTP 200 đồng bộ | `song:string` | `{spotify_uri:string|null}`, xác minh tên bài và ca sĩ khi có | `INVALID_REQUEST` | Tra bài |
| `POST /api/v1/service/music/play` | `music_play` | `music_play` | 45s | `song:string`; `volume?:integer[0..100]` | `{track_id:string,title:string,artist:string,playback_state:"playing",volume:integer}` | `SONG_NOT_FOUND`, `MUSIC_ACCOUNT_NOT_CONNECTED`, `SUBSCRIPTION_INACTIVE`, `PLAYBACK_FAILED` | `D-07` |
| `POST /api/v1/service/music/stop` | `music_stop` | `music_stop` | 30s | Không có trường riêng | `{playback_state:"stopped"}` | `NO_ACTIVE_PLAYBACK`, `PLAYBACK_STOP_FAILED` | `D-07` |
| `POST /api/v1/service/music/volume` | `music_volume` | `music_volume` | 30s | Chính xác một trong `direction:"up"/"down"` hoặc `level:integer[0..100]`; không gửi đồng thời | `{volume_state:"changed"/"unchanged",level:integer,before_step?,after_step?,max_step?}` | `INVALID_VOLUME`, `VOLUME_CHANGE_FAILED` | `D-07` |
| `POST /api/v1/service/navigation/start` | `navigation_start` | `navigation_start` | 90s | `destination:{address?:string,lat?:number,lng?:number}`; address khi không gửi coordinates, lat/lng phải đi cùng nhau; travel mode cố định `walking` | `{navigation_id:string,navigation_state:"navigating",travel_mode:"walking",destination:{address:string|null,lat:number,lng:number}}` | `CURRENT_LOCATION_UNAVAILABLE`, `INVALID_DESTINATION`, `LOCATION_PERMISSION_DENIED`, `NAVIGATION_PROVIDER_ERROR`, `NAVIGATION_START_FAILED` | `D-07`, `D-11` |
| `POST /api/v1/service/navigation/stop` | `navigation_stop` | `navigation_stop` | 45s | `navigation_id:string` | `{navigation_id:string,navigation_state:"stopped"}` | `NAVIGATION_NOT_FOUND`, `NAVIGATION_ALREADY_STOPPED`, `NAVIGATION_STOP_FAILED` | `D-07` |
| `POST /api/v1/service/emergency/call` | `emergency_call` | `emergency_call` | 21m; demo clock rút ngắn | Không có trường riêng | `{emergency_state:enum (chưa liệt kê; example "completed"),attempt:integer,answered:boolean,cycle:"calling_5min"/"paused_10min"/"stopped",contact:string (masked),sms_sent:boolean}` | `EMERGENCY_CONTACT_NOT_CONFIGURED`, `CURRENT_LOCATION_UNAVAILABLE`, `CALL_PERMISSION_DENIED`, `SMS_PERMISSION_DENIED`, `CALL_FAILED`, `SMS_FAILED` | `D-07`, `D-08` |
| `POST /api/v1/service/contact/call` | `contact_call` | `contact_call` | 60s | `name:string` không rỗng, `number_tail` tuỳ chọn (ví dụ `***123`) | `{call_state:"calling",contact_name:string,phone_number:string (masked)}` | `CONTACT_NOT_FOUND`, `MULTIPLE_CONTACTS_FOUND`, `CONTACT_PERMISSION_DENIED`, `CALL_PERMISSION_DENIED`, `CALL_FAILED`; `MULTIPLE_CONTACTS_FOUND.details={candidates:[{name,phone_number(masked)}]}` | `D-07` |
| `POST /api/v1/service/contact/sms` | `contact_sms` | `contact_sms` | 60s | `name:string` không rỗng, `text:string` không rỗng (≤320 ký tự), `number_tail` tuỳ chọn | `{contact_name:string,sms_sent:true}` | `CONTACT_NOT_FOUND`, `MULTIPLE_CONTACTS_FOUND`, `CONTACT_PERMISSION_DENIED`, `SMS_PERMISSION_DENIED`, `SMS_SEND_FAILED`; `MULTIPLE_CONTACTS_FOUND.details={candidates:[{name,phone_number(masked)}]}` | `D-07` |
| `POST /api/v1/service/messages/sms/read` | `sms_read` | `sms_read` | 20s | Chỉ `device_id` và `request_id` | `{messages:[{id:string,from:string,text:string,received_at:datetime UTC}]}`, gộp SMS và thông báo ứng dụng, tối đa 20 tin mới nhất trước. Trường tùy chọn: `app`, `title`, `group`, `number_tail` | `SMS_READ_PERMISSION_DENIED`, `SMS_READ_FAILED` | — |
| `POST /api/v1/service/location/get` | `location_get` | `location_get` | 30s | Chỉ các trường `common` | `{lat,lng,address,captured_at}` | `LOCATION_PERMISSION_DENIED`, `CURRENT_LOCATION_UNAVAILABLE` | — |
| `POST /api/v1/service/capabilities` | `capabilities_get` | `capabilities_get` | 30s | Chỉ các trường `common` | `{capabilities:{...}}` (xem [API cho VH](../docs/external-client-api.md#611-post-apiv1servicecapabilities--quyền-và-cài-đặt-trên-điện-thoại)) | — | — |
| `POST /api/v1/service/call/answer` | `call_answer` | `call_answer` | 20s | Chỉ các trường `common` | `{call_state:"answered"}` | `NO_INCOMING_CALL`, `CALL_PERMISSION_DENIED`, `CALL_CONTROL_UNSUPPORTED`, `CALL_CONTROL_FAILED` | — |
| `POST /api/v1/service/call/reject` | `call_reject` | `call_reject` | 20s | Chỉ các trường `common` | `{call_state:"rejected"}` | `NO_INCOMING_CALL`, `CALL_PERMISSION_DENIED`, `CALL_CONTROL_UNSUPPORTED`, `CALL_CONTROL_FAILED` | — |

## Danh bạ care links cho VH

| Method + endpoint | Quyền | Query | Phản hồi |
|---|---|---|---|
| `GET /api/v1/service/messages/contacts` | Public Bearer, `calls:manage` | `glasses_device_id` bắt buộc, `user_id` tùy chọn | `200 {status:"ok",data:{contacts:[{display_name,aliases}]}}`. Care link `active` của chủ kính, sắp theo ưu tiên. Thiếu ID: 400. Thiếu/sai token: 401. Thiếu scope: 403. Kính chưa ghép hoặc sai chủ kính: 404 `GLASSES_DEVICE_NOT_LINKED`. |

Gọi, SMS và SOS qua SIM sử dụng các action điện thoại trong bảng trên. `call/answer` và
`call/reject` là các action cho cuộc gọi SIM đến.

## Danh bạ SIM của điện thoại chủ kính

| Endpoint | Xác thực | Hợp đồng |
|---|---|---|
| `PUT /api/v1/device/contacts` | Device Bearer | `{user_id,device_id,contacts:[{name,number_tails:["***123"]}],hash}`. Hash SHA-256 hex của danh sách ổn định. Chỉ nhận điện thoại active thuộc user. `200 {status:"ok",data:{synced_at,hash}}` kể cả gửi lại cùng hash. Body sai 400. Sai chủ hoặc thiết bị 404. |
| `GET /api/v1/service/phone-contacts` | Public Bearer, `calls:manage` | Query `glasses_device_id`, `known_hash` tuỳ chọn. `200 {status:"ok",data:{contacts,synced_at,hash}}` chỉ theo bản ghép kính active. Chưa đồng bộ: cả ba trường null. Cùng hash: `contacts:null`. Danh bạ đã đồng bộ nhưng rỗng: `contacts:[]`. Kính chưa ghép 404. |
| `POST /api/v1/service/phone-contacts/sync` | Public Bearer, `calls:manage` | Query `glasses_device_id`. Gửi FCM data `{action:"contacts_sync",known_hash}` đến điện thoại active (hash rỗng khi chưa có bản). `200 {status:"ok",data:{requested:true}}` xác nhận gửi thông báo. Thiếu ghép hoặc thiếu điện thoại 404. Gửi thất bại 503. |

Tên và đuôi ba số được mã hoá với `FIELD_ENCRYPTION_KEY`. Với lệnh gọi/SMS, điện thoại luôn tra
tên đúng như đã lưu, sau đó lọc theo `number_tail` nếu có. Đuôi vẫn trùng thì yêu cầu chọn lại.
Mã SIM hết đổ chuông `NO_INCOMING_CALL` của Android cũ và `NO_RINGING_CALL` của mô phỏng có cùng ý nghĩa.

## Public Status và Internal Device API

| Scope | Method + endpoint | Auth | Request schema | Success response | Contract rules | Blocker Decision ID |
|---|---|---|---|---|---|---|
| Public | `GET /api/v1/requests/{request_id}` | Bearer client token; operation phải thuộc authenticated `client_id` | Path `request_id:uuid`; không có body | `HTTP 200 {status:"ok",data:{request_id:uuid,operation:string,request_state:"processing"/"succeeded"/"failed"/"timed_out",result:object-or-null,error:{code,message,details}-or-null,created_at:datetime,updated_at:datetime}}` | Processing: `result=null`; succeeded: result theo action; failed/timed_out: error có giá trị. Không expose internal delivery state. | `D-06`, `D-07`, `D-12`, `D-13` |
| Internal Android | `POST /api/v1/device/register` | `Authorization: Bearer <app_access_token>`; token/user/device scope chưa chốt | `{user_id:string,device_id:string,platform:"android",push_token:string}` | `HTTP 200 {status:"ok",data:{device_id:string,registered:true}}` | Register/update device; revoked device không được register; một active device/user là prototype scope nhưng enrollment/reassignment chưa được định nghĩa đầy đủ. | `D-04`, `D-05`, `D-07` |
| Internal Android | `POST /api/v1/device/report` | App bearer token; authenticated device phải khớp `user_id` và `device_id` | `{user_id:string,device_id:string,request_id:uuid,action:string,execution_state:"succeeded"/"failed",result:object-or-null,error:{code,message,details}-or-null,timestamp:datetime}` | `HTTP 200 {status:"ok",data:{request_id:uuid,report_received:true}}` | Request phải tồn tại; user/device/action/result schema phải khớp operation; exact duplicate payload hash trả 200 không đổi state; chỉ operation `processing` được chuyển terminal. | `D-04`, `D-07`, `D-09` |

## Related unresolved contract surfaces

Các mục sau không được tự suy ra từ matrix:

- Internal command wire format: `D-01`.
- Callback top-level body và retry semantics: `D-02`.
- Public device-unavailable sync/async behavior: `D-03`.
- Callback và Status API dùng cùng terminal representation: `D-12`.
- Public stable timeout error code (`REPORT_TIMEOUT` hiện là internal blueprint
  reason): `D-13`.

## Source consistency check

- Bảng ánh xạ 15 function endpoint sang operation và action theo [actions.py](../server/src/app/actions.py).
- Request/result/error code giữ nguyên `project_context.md`; matrix không thêm
  enum, field hoặc error code mới.
- Public Status, Device register và Device report giữ nguyên envelope/status code
  đã công bố.
- Các điểm hai tài liệu không thống nhất hoặc chưa đủ rõ chỉ được gắn Decision
  ID, không được coi là đã quyết định.
