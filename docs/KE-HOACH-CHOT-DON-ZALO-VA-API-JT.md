# Kế hoạch: chốt đơn qua Zalo và tự tạo đơn bằng API J&T

**Trạng thái:** kế hoạch đã duyệt ngày 02/12/2026 (chủ dự án: "Duyệt, làm PR 1"). Chưa có mã nào. Đây là phần mở rộng có chủ ý của giai đoạn 2 trong `docs/NGHIEP-VU-HIEN-HANH.md` mục 6, chỉ cho hai việc ở mục 1.

## 1. Yêu cầu của chủ dự án

1. **Tin riêng:** tài khoản Zalo phụ được **chốt đơn** với khách (hỏi món, số lượng, giao đi đâu, xác nhận) rồi **tự tạo đơn trên J&T bằng API**.
2. **Trong nhóm Zalo:** hệ thống **không bán**. Nó chỉ đọc (không gửi gì) và chỉ **tự tạo đơn khi thấy đúng khách đó và mẹ đã chốt đơn thành công**.
3. Dùng **một tài khoản API J&T riêng** (tài khoản ở open.jtexpress.vn của chủ dự án) cho việc AI tạo đơn.

## 2. Hiện trạng trong mã (kiểm tra ngày 02/12/2026)

- adh **chưa có "đơn bán"** và **chưa có bảng sản phẩm, giá**. Bảng `shipment` chỉ chứa đơn nhập từ file nhà vận chuyển (`V1__init.sql`).
- **AI hiện không chốt đơn:** khách hỏi mua thì `ReplyService` chuyển người thật (`KHACH_MUON_MUA`, ngưỡng `BUY_HANDOFF_MIN` 0,9). `docs/NGHIEP-VU-HIEN-HANH.md` ghi "AI không chốt đơn".
- **`ReplyValidator` cấm đúng thứ chốt đơn cần:** chữ "địa chỉ", "số điện thoại", "chuyển khoản", và mọi con số không có trong bảng thông tin cửa hàng.
- **AI chỉ nhận văn bản đã che** (`PiiMasker`): không tên, số điện thoại, địa chỉ, mã Zalo.
- **Cầu nối chỉ đọc tin riêng:** `zalo-bridge/src/zca-adapter.mjs` bỏ mọi tin không phải `ThreadType.User`; `zalo-bridge/test/no-send.test.mjs` khóa việc đó.
- Có sẵn để dùng lại: ba nấc Tắt/Nháp/Tự động (`ReplyService.Mode`), hàng chờ gửi một tin mỗi nhịp (`ZaloReplySender`), `ZaloAccountContext` cho nhiều tài khoản, bảng `zalo_message` (V75, giữ 90 ngày), mỗi khách gắn cố định một tài khoản Zalo.
- Migration cuối hiện tại: `V75`; số tiếp theo `V76`.

## 3. API J&T Open Platform (đã đọc tài liệu công khai)

Tài liệu: `https://open.jtexpress.vn/apiDoc/index` (mặc định tiếng Trung, đổi được sang tiếng Anh và tiếng Việt).

| API | Đường dẫn (host `ylopenapi.jtexpress.vn` là chính thức, `demoopenapi.jtexpress.vn` là môi trường thử) |
|---|---|
| Tạo đơn | `/webopenplatformapi/api/order/addOrder` |
| Hủy đơn | `/webopenplatformapi/api/order/cancelOrder` (chỉ hủy được đơn tạo qua API) |
| Tính cước | `/webopenplatformapi/api/spmComCost/getComCost` |
| In phiếu gửi | `/webopenplatformapi/api/order/printOrder` (và in hàng loạt) |
| Tra hành trình | `/webopenplatformapi/api/logistics/trace` (tối đa 30 vận đơn một lần) |
| Webhook hành trình | J&T gọi về địa chỉ của adh khi trạng thái đổi |

- POST, `application/x-www-form-urlencoded`; header `apiAccount`, `digest`, `timestamp` (mili giây, UTC+7); thân `bizContent` là chuỗi JSON.
- `digest = base64(md5(bizContent + privateKey))`, trong đó md5 lấy dạng mảng byte rồi mới base64.
- Quy trình J&T: đăng ký, đăng ký nhà phát triển, xác thực nhà phát triển, chạy thử trên môi trường thử, J&T mở môi trường chính thức.
- `customerCode` và mật khẩu API do bưu cục hợp tác hoặc nhân viên kinh doanh J&T cấp. Phí gọi API và điều kiện cấp **chưa xác nhận**, phải hỏi J&T.
- **Không có API liệt kê đơn.** Tra hành trình cần biết sẵn mã đơn và mã vận đơn. Vì vậy API thay được việc tạo đơn tay, không thay được việc xuất Excel đơn cũ hay đối soát COD.
- Địa chỉ phải theo mã J&T hoặc danh mục hành chính quốc gia (`selfAddress`); adh đang lưu địa chỉ dạng chữ nên cần bước ghép.

## 4. Quyết định thiết kế

1. **Khóa API J&T chỉ ở `.env` máy chủ** (`apiAccount`, `privateKey`, `customerCode`, mật khẩu API). Chủ dự án tự dán; trợ lý không đọc từ trang quản trị J&T, không đưa vào repo, log hay PR. Tắt mặc định; bắt đầu bằng môi trường thử của J&T.
2. **AI không bao giờ thấy tên, số điện thoại, địa chỉ.** Việc hỏi và ghi nhận do một **máy trạng thái trong mã** làm: câu hỏi mẫu cố định, số điện thoại tách bằng quy tắc, địa chỉ ghép bằng mã. AI chỉ hiểu ý khách và trả lời câu hỏi giá từ bảng giá. Khách cũ đã có tên, số, địa chỉ trong adh nên chỉ hỏi "giao về địa chỉ lần trước nhé?".
3. **Mọi đơn đi qua "đơn nháp":** nháp, xem cước và xác nhận, rồi mới gọi J&T. Ba nấc **Tắt / Chỉ nháp / Tự động**; Tự động chỉ mở sau khi chạy nháp vài ngày.
4. **Trong nhóm:** cầu nối chỉ đọc, chỉ ở các nhóm hệ thống quản lý, chỉ lấy tin của mẹ và của khách thuộc hệ thống, xóa sau 48 giờ nếu không thành đơn. Coi là "chốt xong" khi AI chắc từ 0,9 rằng mẹ đã xác nhận và khách đã đồng ý, và đủ món, số lượng, địa chỉ hợp lệ. Thiếu gì thì tạo việc cho mẹ, không đoán. Có thể thêm một câu khóa mẹ gõ để chắc 100%.
5. **Thanh toán chỉ thu hộ COD qua J&T,** không nhận chuyển khoản. "Miễn ship" nghĩa là shop trả cước (`PP_PM` hoặc `PP_CASH`), khách chỉ trả tiền hàng. Không bao giờ tự giảm giá ngoài bảng giá.
6. **Giữ minh bạch và giới hạn:** trợ lý vẫn nói rõ mình là trợ lý AI, kể cả khi chốt đơn. Hạn mức, khoảng nghỉ 30 giây, cầu dao và phanh khẩn cấp 150 tin mỗi ngày **không nới**; nếu phanh vướng vì một cuộc chốt đơn khoảng 8 tin thì hỏi chủ dự án, không tự nâng.

## 5. Các bước (mỗi bước một PR nhỏ, tắt mặc định)

| PR | Nội dung | Ghi chú |
|---|---|---|
| 1 | **Máy khách API J&T:** ký chữ ký, tạo đơn, hủy, tính cước, in phiếu; test; chạy thử trên môi trường thử | Không chạm dữ liệu khách |
| 2 | **Danh mục hàng và bảng giá** (`V76`): tên, biến thể, giá, giá nhóm, cân nặng, nút "hết hàng"; trang quản trị | Bảng giá là nguồn duy nhất cho giá |
| 3 | **Đơn bán** (`V77`): đơn, dòng hàng, trạng thái, gắn khách và tài khoản Zalo; ghép địa chỉ sang mã hành chính (chọn tay khi không chắc); xem cước, xác nhận, gọi J&T | Cột mới thêm vào `infra/analytics/setup.sql` |
| 4 | **Chốt đơn tin riêng:** máy trạng thái, mở rộng `ReplyService` và `ReplyValidator`; mọi bất thường chuyển mẹ (trả giá, hết hàng, phàn nàn, muốn gặp người thật) | Sửa quy tắc "AI không chốt đơn" |
| 5 | **Đọc tin nhóm (chỉ đọc)** ở cầu nối, nhận diện chốt, tạo đơn nháp | Sửa test khóa của cầu nối có chủ ý |
| 6 | **Webhook hành trình J&T,** nút in phiếu, tài liệu, sửa `CLAUDE.md` | Chạm `CLAUDE.md`: chủ dự án đọc diff và gộp tay |

PR 4 và PR 5 đụng lõi Zalo: review kỹ nhất theo quy trình repo. Độ phức tạp tổng: cao.

## 6. Rủi ro

| Rủi ro | Mức | Cách giảm |
|---|---|---|
| Tạo nhầm đơn thật (sai món, sai địa chỉ) | Cao | Đơn nháp và xác nhận, bắt đầu ở nấc nháp, thiếu sót chuyển mẹ |
| Ghép địa chỉ sai mã J&T | Cao | Không đoán, chọn tay khi không chắc, dùng danh mục hành chính |
| Đọc tin nhóm là dữ liệu của khách khác | Cao | Chỉ mẹ và khách thuộc hệ thống, giữ 48 giờ, có công tắc tắt |
| Zalo thấy nhiều tin hơn nên hạn chế tài khoản | Trung bình | Không nới hạn mức, cầu dao như cũ |
| J&T chưa cấp API hoặc có phí | Trung bình | PR 1 chạy trên môi trường thử; hỏi J&T về phí và điều kiện trước |
| AI hiểu sai lúc "chốt xong" trong nhóm | Trung bình | Ngưỡng 0,9, kiểm tra cứng các trường, chạy nháp trước |

## 7. Mặc định đã chốt và việc còn chờ

Đã chốt (chủ dự án duyệt kế hoạch ngày 02/12/2026): AI không thấy số điện thoại và địa chỉ; bắt đầu ở nấc đơn nháp; chỉ thu COD qua J&T.

Còn chờ chủ dự án: ai nhập bảng giá lúc đầu (mặc định: chủ dự án nhập, trợ lý chỉ dựng trang) và giá trong nhóm có đúng bằng giá TikTok trừ 10% không (cần trước PR 2); `customerCode`, mật khẩu API và việc J&T mở môi trường chính thức (cần trước khi bật chạy thật).
