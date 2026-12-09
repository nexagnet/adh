# Jev đọc tin đến và chọn câu trả lời (D24, 09/12/2026)

Nguồn: nghiên cứu Jev ngày 09/12/2026 (thư mục dự án `jev/nghien-cuu-jev-cho-adh-2026-12-09.md`) và lời chủ dự án cùng ngày: "làm toàn bộ đề xuất trong nghiên cứu", kèm danh sách ý 1 đến 8.

## 1. Quyết định của chủ dự án (09/12/2026)

- Cho phép gửi **chữ tin nhắn khách ĐÃ CHE** (qua `AiGate`-tương-đương và `PiiMasker`) sang Jev (TypeSafe AI, máy chủ ở Mỹ). **Tuyệt đối không gửi** tên, số điện thoại, địa chỉ, mã vận đơn, mã Zalo. Hãng không dùng prompt để huấn luyện nhưng không nêu thời hạn lưu và không có chế độ xóa ngay; chủ dự án chấp nhận.
- Cho phép đổi hành vi D20 theo ý 2 (chọn câu đã duyệt thay vì để AI viết tự do) **bằng công tắc**, mặc định tắt cho tới khi so sánh xong.
- Thứ tự làm: ý 1 (người đọc thứ hai), ý 2 (thư viện câu đã duyệt), ý 8 (mức gấp cho việc cần người thật), ý 7 chỉ khi còn cần.
- Phạm vi khóa 05/12 giữ nguyên: đây vẫn là "đọc tin, nhận ra khách từ chối, trả lời lúc mời, chuyển người thật". Không đụng quy tắc không né phát hiện của Zalo, cầu dao, hạn mức, khung giờ.

## 2. Jev là gì, dùng ra sao

Jev nhận một đoạn chữ cùng vài câu hỏi có kiểu (`choice`, `noul` đúng/sai, `score`) và trả xác suất; **không viết chữ**. Một lần gọi hỏi nhiều câu. Giá $0,042 mỗi triệu token vào, token ra miễn phí (một tin khoảng 900 token, dưới 2 đô mỗi tháng ở quy mô này).

Điểm yếu đã biết và cách chặn trong thiết kế:

| Điểm yếu | Cách chặn |
|---|---|
| Tiếng Việt chưa có số đo; đọc sát chữ nên phủ định ("không cần", "thôi khỏi", "đừng nhắn nữa") dễ sai | Chạy **bóng** trước, đo bằng bộ 143 câu giả có nhãn (`app/src/test/resources/jev/cau-thu-tin-den.tsv`, nhiều câu phủ định hai chiều); mô tả từng phương án có ví dụ phủ định; chỉ được làm chặt hơn |
| Dễ bị tiêm lệnh (chữ trong tin khẳng định điều có lợi cho người viết) | Jev **không bao giờ là chốt chặn duy nhất và không bao giờ nới**: tiêm lệnh chỉ gây thêm một lần dừng thừa. Bộ thử có câu tiêm lệnh |
| Câu không có đáp án đúng vẫn cho độ chắc cao | Luôn có phương án `KHONG_RO` |
| Xác suất đổi theo phiên bản | **Ghim** phiên bản (`jev-1.14.0` qua TypeSafe, `typesafe/jev-1.14` qua OpenRouter); từ chối `jev-latest` ngay lúc khởi động; ghi phiên bản và `prompt_version` vào mỗi dòng đo; đổi bản thì chạy lại bộ thử và chỉnh ngưỡng |
| Nhà cung cấp mới, không cam kết thời gian chạy | Cổng riêng `DecisionGate`: công tắc, trần lượt mỗi ngày, cầu dao (5 lỗi liên tiếp nghỉ 15 phút); Jev hỏng thì hệ thống chạy y như hôm nay |

## 3. Ý 1: người đọc thứ hai cho tin đến (PR đầu)

Mã: gói `vn.shop.crm.ai.decision` (`DecisionClient`, `JevClient`, `DecisionGate`, `JevProperties`) và `inbox.InboundSecondReader`, nối vào `ZaloInboxService` (tuyến ACTIVE và JOINED, **không** nối vào tuyến khách quay lại).

Mỗi tin khách, **một** lần gọi Jev với năm câu: `y_dinh` (choice: TU_CHOI, KHIEU_NAI, MUON_MUA, CAU_HOI, DONG_Y, KHAC, KHONG_RO), `muon_ngung` (noul), `can_nguoi_that` (noul), `nguy_co_an_toan` (noul: pin nóng, phồng, khét, chập, cháy), `muc_gap` (score 0 đến 2). Chữ đưa cho Jev là đúng chữ đã che đưa DeepSeek, cộng một đoạn bối cảnh cố định, không thêm dữ liệu cá nhân.

Chế độ `APP_JEV_INBOX_MODE`:
- `OFF` (mặc định): không gọi.
- `SHADOW`: chỉ ghi vào bảng `inbox_second_reading` (V80) cạnh nhãn DeepSeek đã gắn cho cùng tin. Không đổi hành vi. Chạy vài tuần rồi so.
- `TIGHTEN`: Jev **chỉ được làm chặt hơn** khi DeepSeek không chặn:
  - `muon_ngung` từ `APP_JEV_STOP_THRESHOLD` (mặc định 0,9): tuyến ACTIVE thì **tạm dừng khách và báo người** (đường `refusal_review`, lý do `AI_KHONG_CHAC`, nhãn `JEV_MUON_NGUNG`; không bao giờ tự ghi từ chối); tuyến JOINED thì chuyển người thật (`KHACH_TU_CHOI`).
  - `nguy_co_an_toan` từ `APP_JEV_SAFETY_THRESHOLD` (mặc định 0,9): chuyển người thật với lý do mới `NGUY_CO_AN_TOAN`, trợ lý không trả lời.
  - Nếu DeepSeek đã gắn TU_CHOI hay đã tạm dừng thì đường cũ chạy y nguyên: Jev không bao giờ gỡ hay làm nhẹ một quyết định chặn (có test).

Bảng `inbox_second_reading` chỉ có số: xác suất từng nhãn, ba xác suất nhị phân, mức gấp, độ trễ, `acted`. Không có chữ khách. Xóa theo dòng tin (90 ngày hoặc xóa khách). Cột đã khai ở `infra/analytics/setup.sql` (đều `A`).

### Cách so sánh (dùng `analytics_ro` hoặc SQL tay)

```sql
-- Jev nghe ra muốn ngừng (>=0,9) mà DeepSeek không gắn TU_CHOI: những tin cần xem tay
SELECT count(*) FROM inbox_second_reading WHERE p_stop >= 0.9 AND coalesce(deepseek_label, '') <> 'TU_CHOI';
-- Ngược lại
SELECT count(*) FROM inbox_second_reading WHERE p_stop < 0.5 AND deepseek_label = 'TU_CHOI';
-- Hai bên đồng ý về ý định
SELECT jev_intent = deepseek_label AS dong_y, count(*) FROM inbox_second_reading GROUP BY 1;
-- Tin nhắc nguy cơ an toàn
SELECT count(*) FROM inbox_second_reading WHERE p_safety >= 0.9;
```

Chỉ chuyển `SHADOW` sang `TIGHTEN` sau khi người xem các dòng bất đồng (đọc chữ trong `/zalo/chat`, không có trong bảng) và thấy Jev bắt thêm nhiều hơn báo nhầm.

### Đo trước khi bật

`JevLiveEvalTest` (bỏ qua khi không có khóa) chạy 143 câu giả qua Jev thật, in và ghi `target/jev-eval.md`: khớp ý định theo nhãn, recall và báo nhầm của `muon_ngung`, `nguy_co_an_toan`, `can_nguoi_that` ở các ngưỡng 0,5 đến 0,95, riêng nhóm câu có phủ định, và (nếu có khóa DeepSeek) so cùng bộ câu:

```
APP_JEV_API_KEY=... APP_AI_API_KEY=... APP_AI_MODEL=... ./mvnw -Dtest=JevLiveEvalTest test
```

Phiên Claude trên cloud **không có khóa Jev** (khóa nằm ở `.env` máy chủ) nên chưa có số đo nào; đừng viết "Jev đạt X%" khi chưa chạy.

## 4. Bật trên máy chủ

Khóa nằm ở `infra/.env` là `JEV_API_KEY` (hoặc `APP_JEV_API_KEY`); compose đã lấy cái nào có. Khóa OpenRouter (bắt đầu `sk-or-`) tự đi `https://openrouter.ai/api/alpha/decisions`, khóa TypeSafe đi `https://api.typesafe.ai/v1/systemone`.

```
APP_JEV_ENABLED=true
APP_JEV_INBOX_MODE=SHADOW   # sau vài tuần mới cân nhắc TIGHTEN
```

Rồi tạo lại container app. Cần cả ba cờ đọc tin riêng như DeepSeek (`APP_AI_ENABLED`, `APP_ZALO_INBOX_ENABLED`, `BRIDGE_INBOX_ENABLED`) vì Jev chỉ chạy bên cạnh đường DeepSeek.

## 5. Ý 2: câu đã duyệt do Jev chọn (V81)

**Quyết định (người dùng chốt, ghi là D24, đổi cách D20):** thay vì để AI viết câu trả lời tự do, chủ shop soạn sẵn một thư viện câu (khoảng 15 đến 30 câu) kèm mô tả "khi nào dùng"; Jev dùng câu hỏi `choice` để **chọn một câu hoặc `KHONG_KHOP`**. Khác với ý 1, đây là công tắc đổi hành vi, nên mặc định TẮT.

**Chuỗi mới (chỉ khi nấc `ON`):** DeepSeek vẫn phân loại phạm vi (ngoài phạm vi thì chuyển người thật như cũ) → Jev chọn câu → `ReplyValidator` kiểm lại câu ngay lúc dùng (bảng thông tin cửa hàng có thể đã đổi) → nháp hoặc hàng chờ gửi như cũ. Bước AI viết câu và hồ sơ khách **không còn chạy** ở nấc này. Không câu nào khớp, Jev phân vân (xác suất câu chọn dưới 0,85 hoặc xác suất "không khớp" trên 0,3) hay Jev lỗi thì chuyển người thật (lý do `KHONG_CO_CAU_DA_DUYET` hoặc `AI_LOI`), không tự viết bù.

| Nấc (`reply.pick.mode`) | Việc xảy ra |
| --- | --- |
| `OFF` (mặc định) | Y như cũ, không gọi Jev ở đường trả lời. |
| `SHADOW` | Cách cũ vẫn chạy; Jev chọn song song, kết quả ghi vào `reply_draft.pick_*` để đối chiếu, không ảnh hưởng khách. |
| `ON` | Chỉ trả lời bằng câu đã duyệt do Jev chọn. |

**Chốt chặn bật `ON`:** đã chạy `SHADOW`, Jev đang bật ở máy chủ, có ít nhất 3 câu đang bật, và người bấm tick xác nhận đã đọc bảng so sánh. Câu mới hoặc câu vừa sửa chữ luôn ở trạng thái tắt cho tới khi chủ shop đọc lại và bấm Bật (tối đa 30 câu bật cùng lúc, 40 câu trong thư viện). Câu không được có `{...}`; câu nào cũng phải qua `ReplyValidator` (số, link, số điện thoại, lời hứa, đổi trả...). Có nút "Thêm các câu mẫu" (10 câu, chưa bật) để chủ shop sửa cho đúng shop.

**Gửi gì cho Jev:** chữ khách đã che qua `PiiMasker`, vài tin gần nhất (đã che) và mô tả các câu; không tên, số điện thoại, địa chỉ, mã vận đơn hay mã Zalo.

**Trang:** `/zalo/reply?tab=cau-duyet` (Câu đã duyệt): chỉnh nấc, thư viện, bảng so sánh 20 việc gần nhất (tin khách, câu AI viết, câu Jev chọn, xác suất) và số lần theo kết quả trong 30 ngày. Dữ liệu ở `reply_draft.reply_source` (`COMPOSE` hoặc `APPROVED`), `pick_outcome`, `pick_reply_id`, `pick_probability`; bảng `approved_reply`. Cột `label`, `description`, `body` của `approved_reply` là `X` ở `infra/analytics/setup.sql`.

**Chưa có số đo:** không có khóa Jev trên cloud, nên chưa biết Jev chọn đúng bao nhiêu phần trăm với tiếng Việt thật. Việc đo là chạy `SHADOW` vài ngày trên máy chủ rồi đọc bảng so sánh.

## 6. Ý 8: mức gấp và loại tin ở "Việc cần xử lý" (không migration)

Dùng lại lần đọc của ý 1, **không gọi Jev thêm**: với mỗi việc "cần trả lời" ở `/handoffs`, nếu tin gần nhất của việc (`reply_draft.last_message_id`) có dòng ở `inbox_second_reading` thì hiện thêm nhãn **Gấp** (điểm `muc_gap` từ 1,5) hoặc **Khá gấp** (từ 0,75), và một dòng "Jev đọc tin này: <loại tin>, mức <...>. Chỉ để tham khảo." Việc gấp xếp lên trước, trong cùng mức thì việc mới hơn trước. Chỉ xếp thứ tự và nhắc người thật; **không gửi, không chặn, không đổi trạng thái việc**. Việc không có dòng đọc (Jev tắt, chế độ `OFF`, tin chưa được đọc lần hai) hiện như cũ. Mã: `ReplyService.hints`, `BotController`, `handoffs.html`. Điểm gấp của Jev chưa được đo với tiếng Việt thật; xem nhãn "Gấp" là gợi ý, không phải quy tắc.

## 7. Ý 7: kiểm lần hai câu AI viết

Không làm: ý 2 (nấc `ON`) thay hẳn câu AI viết bằng câu đã duyệt nên không còn câu tự do cần lưới phụ; ở các nấc `OFF` và `SHADOW`, `ReplyValidator` vẫn là chốt chặn như cũ. Nếu sau này vẫn muốn một lưới phụ cho câu AI viết thì chỉ được là lưới CHẶN (Jev không bao giờ cho phép thêm).
