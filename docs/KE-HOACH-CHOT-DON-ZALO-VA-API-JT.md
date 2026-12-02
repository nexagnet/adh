# Kế hoạch (bản 2): chốt đơn qua Zalo và tự tạo đơn bằng API J&T

**Trạng thái:** bản 2 viết lại ngày 02/12/2026, thay bản 1 (PR #249) sau khi đối chiếu mã và rà lựa chọn công nghệ. **Chưa có mã nào.** Bản 1 đã được chủ dự án duyệt hướng ("Duyệt, làm PR 1"); bản 2 giữ nguyên yêu cầu và các mặc định đã chốt, chỉ đổi cách cắt việc, thứ tự và vài lựa chọn kỹ thuật (mục 9 liệt kê đổi gì). Đây là phần mở rộng có chủ ý của giai đoạn 2 trong `docs/NGHIEP-VU-HIEN-HANH.md` mục 6, chỉ cho hai việc ở mục 1. **Chủ dự án đã duyệt bản 2 ngày 02/12/2026** ("Duyệt, làm A1", sau đó "làm toàn bộ kế hoạch đi"). Mục 12 ghi các điều đã xác minh thêm từ tài liệu J&T; **chỗ nào mục 5, 7, 8, 11 mâu thuẫn thì mục 12 thắng.**

## 1. Yêu cầu của chủ dự án (không đổi)

1. **Tin riêng:** tài khoản Zalo phụ **chốt đơn** với khách (món, số lượng, giao đi đâu, xác nhận) rồi **tạo đơn trên J&T bằng API**.
2. **Trong nhóm Zalo:** hệ thống **không bán, không gửi gì**. Chỉ đọc, và chỉ tạo đơn khi thấy đúng khách đó và mẹ đã chốt thành công.
3. Dùng **một tài khoản API J&T riêng** (tài khoản ở open.jtexpress.vn của chủ dự án) cho việc tạo đơn.

## 2. Nguyên tắc chi phối kế hoạch

- **Tạo đơn J&T không đảo ngược được.** Đơn thật làm shipper đến lấy hàng, và J&T chỉ cho hủy đơn tạo qua API. Vì vậy **mọi đơn đi qua người bấm "Tạo đơn" ở các đợt đầu**. Tự động hoàn toàn là đợt cuối, tùy chọn, chỉ mở sau khi chạy nháp đủ lâu (cùng khuôn ba nấc Tắt / Nháp / Tự động của `ReplyService.Mode`).
- **Mỗi đợt hữu ích một mình và không phụ thuộc J&T cấp khóa.** J&T chậm hay đòi phí thì các đợt A, C vẫn dùng được.
- **Không nới hạn mức Zalo.** Hạn mức khách mỗi ngày, khoảng nghỉ 30 giây cho tin trả lời, khung giờ, cầu dao và phanh khẩn cấp 150 tin mỗi ngày giữ nguyên. Cuộc chốt đơn khoảng 8 tin; nếu phanh vướng thì **hỏi chủ dự án, không tự nâng**.
- **Trợ lý vẫn nói rõ mình là trợ lý AI**, kể cả khi chốt đơn.
- **Không bao giờ tự xóa số điện thoại khách** (CLAUDE.md mục 1, điều 5a): đơn bán giữ bản chụp tên, số, địa chỉ nhận để in phiếu; chỉ chủ shop xóa tay.

## 3. Hiện trạng trong mã (đã kiểm ngày 02/12/2026)

| Có | Dùng cho kế hoạch này |
|---|---|
| `DeepSeekClient` (`ai/DeepSeekClient.java:22-54`): `java.net.http.HttpClient`, bắt buộc https, không chuyển hướng, không ghi khóa và nội dung vào log | Khuôn cho máy khách J&T, không thêm thư viện HTTP |
| `ReplyService`: ba nấc `Mode` (dòng 62), lý do chuyển người `Reason` (dòng 92), nhãn `KHACH_MUON_MUA` với ngưỡng `BUY_HANDOFF_MIN` 0,9 (dòng 54), cửa sổ trả lời 23 giờ (`REPLY_WINDOW_HOURS`) | Điểm vào của khách muốn mua; khuôn ba nấc |
| `ZaloReplySender` (`ZaloTickHook`), `ZaloAccountContext`, mỗi khách gắn cố định một tài khoản | Gửi từng tin một nhịp, đúng tài khoản |
| `zalo_message` (V75, nguyên văn, 90 ngày) | Nguồn ngữ cảnh của cuộc chốt đơn, và xem lại cuộc trò chuyện |
| `AiGate`, `PiiMasker`, `libphonenumber` (đã là thư viện của `app/pom.xml`) | Gọi AI có trần và cầu dao; che dữ liệu; chuẩn hóa số điện thoại |
| `shipment` khóa duy nhất `(carrier, tracking_no)` (`V1__init.sql:74`); đối soát J&T đã đọc cột "Mã đơn KH" (`SettlementImportService`) | Đơn tạo bằng API tự khớp vào dữ liệu hiện có |
| Extension Chrome `tools/jt-chrome-ext` đồng bộ file Đơn hàng hằng ngày | Đơn tạo bằng API nằm trong file xuất, nên trạng thái giao hàng vẫn về `shipment` mà không cần mã mới |
| `VnGeo`: đoán **tỉnh** (danh sách 63 tỉnh cũ, `VnGeo.java:21-27`) | **Không đủ**: không có phường xã, và địa giới đã đổi (mục 5) |
| `zalo-bridge/src/zca-adapter.mjs:79` bỏ mọi tin không phải `ThreadType.User`; `test/no-send.test.mjs:132` khóa điều đó | Phải mở có chủ ý ở đợt D |

**Không có:** đơn bán, sản phẩm, bảng giá, bảng phường xã. AI hiện không chốt đơn, `ReplyValidator` cấm "địa chỉ", "số điện thoại", "chuyển khoản" và mọi con số không có trong bảng thông tin cửa hàng. Migration cuối trước đợt này là `V75` (luôn kiểm lại bằng `ls app/src/main/resources/db/migration | sort -V | tail`).

## 4. Lựa chọn công nghệ (đã rà, có chỗ khác bản 1)

| Việc | Quyết định | Lý do |
|---|---|---|
| Máy khách J&T | **Tự viết**, khoảng 150 dòng, `HttpClient` của JDK | Chỉ có thư viện PHP (Malaysia, Ai Cập) và Go (chỉ tra hành trình, cho J&T Trung Quốc); không có bản Java hay bản Việt Nam. Chữ ký chỉ là `base64(md5(bizContent + privateKey))` |
| Danh mục phường xã | **Dùng dữ liệu mở có sẵn**, nạp vào bảng tham chiếu; **không tự viết bộ tách địa chỉ** | Ứng viên: `thanglequoc/vietnamese-provinces-database`, `benaasia/dvhcvn`, hoặc bảng mã chính thức của Chính phủ (tỉnh 2 chữ số, xã 5 chữ số). **Kiểm giấy phép trước khi đưa vào repo** (chưa kiểm) |
| So khớp địa chỉ | **Trong mã Java**, bỏ dấu bằng `Normalizer` như `VnGeo`, bảng khoảng 3.300 dòng nằm trong bộ nhớ | Không cần `pg_trgm` hay `unaccent`: repo chưa bật phần mở rộng Postgres nào, và máy chủ chỉ có khoảng 2 GB RAM |
| Hiểu ý khách, trả lời câu hỏi giá | **AI (DeepSeek)**, qua `AiGate`, chỉ thấy văn bản đã che | Đúng quy tắc "ngôn ngữ tự nhiên thì dùng AI" |
| Hỏi và ghi tên, số điện thoại, địa chỉ, xác nhận | **Máy trạng thái trong mã**, câu hỏi mẫu cố định, không qua LLM | AI không thấy dữ liệu cá nhân; khỏi phải nới `ReplyValidator` |
| Báo trạng thái giao hàng | **Giữ extension đồng bộ hằng ngày** và, nếu cần nhanh hơn, **tự gọi API tra hành trình** (tối đa 30 mã một lần) | Bỏ webhook của bản 1: webhook phải đăng ký qua nhân viên J&T, cần địa chỉ công khai và kiểm chữ ký, mà đơn API vẫn nằm trong file xuất |
| Chốt trong nhóm | **Câu khóa do mẹ gõ là đường chính**; AI chỉ gợi ý nội dung đơn nháp | Xác định, không phụ thuộc ngưỡng 0,9 của AI trên hội thoại nhiều người |
| Lưu bản ghi hành chính | Dữ liệu nằm trong file tài nguyên của repo (JSON, dữ liệu công khai), nạp bằng migration | CI chỉ chặn Excel, `data_product/` và `.env` |

## 5. Rủi ro lớn nhất: địa chỉ

- Từ 01/07/2025 cả nước còn **34 tỉnh và hơn 3.300 xã phường, chỉ còn hai cấp**. File J&T của chủ dự án đã có dạng "Xã, Tỉnh" (báo cáo `docs/BAO-CAO-JT-TICH-HOP.md` mục 1).
- Menu tài liệu J&T (đã đọc ngày 02/12/2026) chỉ có: tạo đơn, hủy đơn, tính cước, in phiếu, in hàng loạt, tra hành trình, hành trình đẩy về, mã lỗi. **Không có API tra mã địa chỉ.**
- **Chưa biết** API Việt Nam nhận tên hay mã, hai cấp hay ba cấp, và trường `selfAddress` dùng danh mục nào. Phải hỏi J&T (mục 8) **trước khi thiết kế bảng địa chỉ chính thức**.
- Cách giảm rủi ro: khách chỉ cung cấp "số nhà, đường, xã, tỉnh" bằng chữ; mã ghép với bảng tham chiếu và **chỉ tự điền khi khớp duy nhất**; không chắc thì mẹ chọn tỉnh rồi xã bằng danh sách thả xuống ở trang xác nhận. Ở nấc nháp mẹ sẽ phải sửa nhiều, chấp nhận được.

## 6. Cách cắt việc (mỗi PR nhỏ, tắt mặc định)

### Đợt A. Nền dữ liệu và đơn nháp (không cần J&T)

| PR | Nội dung | Ghi chú |
|---|---|---|
| A1 | **Danh mục phường xã** nạp vào bộ nhớ từ tệp tài nguyên (không migration), bộ so khớp địa chỉ trong mã, test | Không đụng khách. Giữ bảng đổi "tỉnh cũ" sang tỉnh mới để khớp khách cũ |
| A2 | **Danh mục hàng và bảng giá** (`V76`): tên, biến thể, giá, giá nhóm, cân nặng, hết hàng; trang quản trị | Bảng giá là nguồn duy nhất cho giá. Cần trước: chủ dự án nhập giá, và giá nhóm có đúng bằng giá TikTok trừ 10% không |
| A3 | **Đơn bán nháp** (`V77`): đơn, dòng hàng, trạng thái, gắn khách và tài khoản Zalo; trang "Tạo đơn nhanh" cho mẹ dùng trên điện thoại | Đã có giá trị khi chưa có API: mẹ nhập đơn từ nhóm hay tin nhắn vào một màn thay vì gõ trên J&T. Cột mới thêm vào `infra/analytics/setup.sql` (`X` cho tên, số, địa chỉ nhận) và danh sách TRUNCATE của `AbstractPostgresTest` |

### Đợt B. Nối J&T

| PR | Nội dung | Ghi chú |
|---|---|---|
| B1 | **Máy khách J&T**: ký, tạo đơn, hủy, tính cước, in phiếu, tra hành trình; một cổng duy nhất `JtGateway`; chế độ thử | Không chạm dữ liệu khách; test khóa số chỗ gọi tạo đơn như `ZaloGatewayShapeTest` |
| B2 | **Nút "Tạo đơn trên J&T"** ở đơn nháp: xem cước, xác nhận, tạo, hủy, in phiếu; tra hành trình theo lịch | `txlogisticId` = mã đơn bán của adh; lưu `billCode` trả về và liên kết sang `shipment` qua `(carrier, tracking_no)`, **không sao chép trạng thái** |

Đợt B chỉ chạy thật khi J&T cấp khóa. Trước đó chạy với môi trường thử hoặc cổng giả.

### Đợt C. Chốt đơn tin riêng

| PR | Nội dung | Ghi chú |
|---|---|---|
| C1 | **Gói `order` riêng** với máy trạng thái chốt đơn, mặc định TẮT, nấc **Chỉ nháp**: hỏi món và số lượng, giao đi đâu, xác nhận; mọi bất thường chuyển người thật (trả giá, hết hàng, phàn nàn, muốn gặp người thật, quá 23 giờ) | **Không sửa `ReplyValidator`.** `ReplyService` chỉ nhường khi khách đang có phiên chốt đơn mở. Đơn tạo ra là đơn nháp ở A3 |
| C2 | Nấc **Tự động** cho tin riêng | Chỉ mở sau khi chạy nháp vài ngày và có tick xác nhận. **Vẫn cần người bấm "Tạo đơn" trên J&T** cho đến khi chủ dự án duyệt riêng việc tạo đơn tự động |

### Đợt D. Đọc nhóm (chỉ đọc)

| PR | Nội dung | Ghi chú |
|---|---|---|
| D1 | Cầu nối đọc tin nhóm **chỉ ở các nhóm hệ thống quản lý**, chỉ tin của mẹ và của khách thuộc hệ thống, xóa sau 48 giờ nếu không thành đơn; nhận "chốt xong" bằng câu khóa mẹ gõ | Sửa test khóa của cầu nối **có chủ ý**. Cần chủ dự án quyết riêng vì đổi nguyên tắc "cầu nối chỉ đọc tin riêng". AI chỉ gợi ý nội dung đơn nháp, không quyết định |

### Cuối: tài liệu

Cập nhật `CLAUDE.md` và `docs/NGHIEP-VU-HIEN-HANH.md` (sửa quy tắc "AI không chốt đơn", bộ nối thêm đọc nhóm). PR chạm `CLAUDE.md` do chủ dự án đọc diff và gộp tay.

PR C1 và D1 đụng lõi Zalo: review kỹ nhất theo quy trình repo. Độ phức tạp tổng: cao.

## 7. Thiết kế chi tiết các chỗ dễ sai

**Chữ ký và chế độ thử J&T.** `digest = base64(md5(bizContent + privateKey))`, md5 lấy dạng mảng byte rồi mới base64; thân gửi dạng `application/x-www-form-urlencoded`, header `apiAccount`, `digest`, `timestamp` (mili giây, UTC+7). Mặc định trỏ môi trường thử `demoopenapi.jtexpress.vn`; môi trường chính `ylopenapi.jtexpress.vn` chỉ khi có biến môi trường riêng (cùng khuôn `APP_ZALO_LIVE`, không có nút trên web). Mật khẩu API có thể phải băm MD5 chữ hoa mỗi lần gọi như bản Malaysia: **chưa xác minh cho Việt Nam**.

**Idempotency khi tạo đơn.** Không có API "xem đơn theo mã". Nếu lỗi mạng hoặc hết giờ chờ mà không rõ J&T đã nhận chưa thì đơn chuyển trạng thái `CHUA_RO`, **không tự gọi lại**, người thật kiểm trên cổng J&T rồi nhập mã vận đơn hoặc bấm tạo lại. Cùng tinh thần luật "không rõ đã gửi chưa thì không gửi lại" của Zalo.

**Phiên chốt đơn và cửa sổ 23 giờ.** Cầu nối chỉ cho trả lời người vừa nhắn trong 24 giờ. Khách im lặng giữa chừng quá 23 giờ thì phiên chuyển người thật kèm phần đã thu thập; hệ thống **không nhắn khách trước để nhắc**.

**Dữ liệu cá nhân.** Số điện thoại bắt bằng quy tắc (`libphonenumber`) trước khi văn bản tới AI; địa chỉ ghép bằng mã; tên, số, địa chỉ chỉ nằm trong bảng đơn bán. Khách cũ đã có tên, số, địa chỉ trong adh nên chỉ hỏi "giao về địa chỉ lần trước nhé?".

**Thanh toán.** Chỉ thu hộ COD qua J&T, không nhận chuyển khoản. "Miễn ship" nghĩa là shop trả cước (`PP_PM` hoặc `PP_CASH`), khách chỉ trả tiền hàng. Không bao giờ tự giảm giá ngoài bảng giá.

**Số tin của một cuộc chốt đơn.** Ước tính 8 tin; tin trả lời không tính vào hạn mức khách mỗi ngày nhưng có tính vào phanh 150. Đếm thật khi chạy nháp rồi báo chủ dự án.

**Test khóa mới.** Chỉ một nơi gọi tạo đơn J&T; không dùng `Random` ở đường gọi J&T; không có khóa API trong log hay mã; câu hỏi của máy trạng thái là hằng số, không do AI sinh.

## 8. Việc phải hỏi và chờ

**Hỏi J&T (nhân viên kinh doanh hoặc bưu cục, tổng đài 1900 1088):**

1. Điều kiện cấp `customerCode`, mật khẩu API và việc mở môi trường chính thức; **phí gọi API**.
2. Trường địa chỉ khi tạo đơn: nhận tên hay mã; hai cấp hay ba cấp (sau sáp nhập); `selfAddress` dùng danh mục nào và có bảng mã để tải không.
3. Mật khẩu API có phải băm MD5 chữ hoa mỗi lần gọi không.
4. Có cách xem lại một đơn đã tạo (theo `txlogisticId`) để xử lý trường hợp lỗi mạng không?
5. Webhook hành trình: có áp dụng cho shop cá nhân không (chỉ cần nếu sau này muốn thay việc tra theo lịch).
6. Cổng khách hàng có **nhập đơn hàng loạt bằng file mẫu** không (phương án dự phòng khi API chưa có: adh xuất file, mẹ tải lên). **Chưa kiểm chứng cổng có tính năng này.**

**Chờ chủ dự án:**

1. Ai nhập bảng giá lúc đầu (mặc định: chủ dự án nhập, trợ lý chỉ dựng trang) và giá trong nhóm có đúng bằng giá TikTok trừ 10% không (cần trước A2).
2. Duyệt bản 2 (đặc biệt: đợt C2 vẫn cần người bấm tạo đơn; D1 là đổi nguyên tắc cầu nối).
3. `customerCode`, mật khẩu API: **chủ dự án tự dán vào `.env` máy chủ**, trợ lý không đọc từ trang quản trị J&T, không đưa vào repo, log hay PR. Đang tắt mặc định.

## 9. Bản 2 khác bản 1 ở đâu

- **Cắt theo giá trị, không theo lớp:** bản 1 để mọi giá trị đợi PR 1 (J&T cấp khóa) và PR 4; bản 2 cho đợt A dùng được ngay (đơn nháp, bảng giá, địa chỉ).
- **Địa chỉ nâng thành rủi ro lớn nhất**, có PR riêng và dùng dữ liệu mở, hỏi J&T trước khi chốt thiết kế.
- **Không sửa `ReplyService` và `ReplyValidator`** để chốt đơn; làm gói `order` riêng.
- **Bỏ webhook hành trình**, dùng đồng bộ sẵn có và tra hành trình theo lịch.
- **Chốt trong nhóm bằng câu khóa**, AI chỉ gợi ý.
- **Tự động hóa việc tạo đơn tách khỏi tự động hóa việc nhắn tin:** người vẫn bấm "Tạo đơn" cho đến khi duyệt riêng.
- **Thêm** xử lý lỗi không rõ khi tạo đơn, cửa sổ 23 giờ, liên kết với `shipment` và đối soát qua "Mã đơn KH", danh sách câu hỏi cho J&T.

## 10. Rủi ro

| Rủi ro | Mức | Cách giảm |
|---|---|---|
| Tạo nhầm đơn thật (sai món, sai địa chỉ) | Cao | Đơn nháp, người bấm tạo, môi trường thử trước, thiếu sót chuyển mẹ |
| Ghép địa chỉ sai | Cao | Chỉ tự điền khi khớp duy nhất; mẹ chọn bằng danh sách; hỏi J&T cách nhận địa chỉ |
| Lỗi mạng khi tạo đơn, không rõ đã tạo chưa | Cao | `CHUA_RO`, không tự gọi lại, người kiểm trên cổng J&T |
| Đọc tin nhóm là dữ liệu của khách khác | Cao | Chỉ mẹ và khách thuộc hệ thống, giữ 48 giờ, có công tắc tắt, chờ chủ dự án duyệt riêng |
| Zalo thấy nhiều tin hơn nên hạn chế tài khoản | Trung bình | Không nới hạn mức, cầu dao như cũ, đếm số tin thật khi chạy nháp |
| J&T chưa cấp API hoặc có phí | Trung bình | Đợt A và C không phụ thuộc J&T; hỏi J&T sớm; phương án file nhập hàng loạt (chưa kiểm chứng) |
| Dữ liệu địa giới đổi tiếp | Thấp | Bảng tham chiếu có phiên bản, nạp lại được |
| Giấy phép bộ dữ liệu phường xã | Thấp | Kiểm trước khi đưa vào repo; nếu không hợp thì dùng bảng mã chính thức của Chính phủ |

## 11. Kiểm chứng và việc chưa kiểm chứng

**Đã kiểm chứng ngày 02/12/2026:** các điểm ở mục 3 (đọc trực tiếp mã và migration); menu và cách ký của tài liệu J&T Việt Nam; không có thư viện Java hay Việt Nam cho API này; từ 01/07/2025 địa giới còn hai cấp.

**Chưa kiểm chứng:** nội dung trường địa chỉ của API Việt Nam, phí và điều kiện cấp khóa, mật khẩu API, giấy phép các bộ dữ liệu phường xã, cổng J&T có nhập hàng loạt bằng file không.

Cách chạy test và quy trình PR theo `CLAUDE.md` mục 5 và mục 10. Mô tả PR dùng mẫu `.github/pull_request_template.md`.

## 12. Đã xác minh thêm từ tài liệu J&T (02/12/2026, đọc trong tài khoản đã đăng nhập)

Chỉ đọc trang tài liệu và trung tâm hỗ trợ; **không đọc khóa riêng hay mật khẩu của tài khoản**, không ghi giá trị nào vào repo (tài liệu có công bố một cặp khóa môi trường thử dùng chung; chủ dự án tự đặt vào `.env` nếu muốn dùng).

**Địa chỉ (gỡ rủi ro lớn nhất).**
- Trường `selfAddress`: `0` dùng danh mục địa chỉ của J&T (dạng "Tên-mã"), **`1` dùng danh mục hành chính quốc gia** (danhmuchanhchinh.gso.gov.vn). Dùng `1`.
- Địa chỉ hai cấp mới thì **để trống `city`**: gửi `prov`, `area` (xã phường), `address` (số nhà, đường).
- Còn phải kiểm khi chạy môi trường thử: J&T nhận đúng tên như danh mục của bộ A1 ("Phường Ba Đình", tên tỉnh) hay đòi dạng khác.

**Chữ ký và mật khẩu.**
- `digest = base64(md5(bizContent + privateKey))`, md5 lấy 16 byte. `timestamp` mili giây (UTC+7).
- Trường `password` trong `bizContent` = **MD5 viết hoa (32 ký tự) của `mật khẩu + "jadada369t3"`**. Đã tính lại đúng ví dụ trên trang hỗ trợ.
- `privateKey` chỉ có ở tài khoản nhà phát triển đã xác thực.

**Tạo đơn (`/webopenplatformapi/api/order/addOrder`).** Dành cho khách đã ký hợp đồng; `customerCode` và mật khẩu do IT hoặc kinh doanh J&T cấp. Bắt buộc: `txlogisticId`, `orderType` (1), `serviceType` (1 lấy tận nơi), `deliveryType` (1), `payType` (`PP_PM` cuối tháng, `PP_CASH` trả trước, `CC_CASH` người nhận trả), `productType` (`EXPRESS`), `goodsType` (`bm000010`), `sender` (tên, điện thoại, tỉnh, xã, địa chỉ của shop), `receiver`, `packageInfo.weight` (kg), `isInsured`, `goodsValue` (0 đến 30.000.000). Tùy chọn: `codMoney`, `items` (mỗi dòng cần `itemName`, `englishName`, `number`, `itemValue`), `remark` (200 ký tự). Trả về `billCode`, `txlogisticId`, `sortLine`, các loại phí.

**Hủy** `cancelOrder`: `txlogisticId`, `reason`. **Cước** `getComCost`: cân nặng, `sender`, `receiver`, `selfAddress`, loại hàng. **In phiếu** `printOrder`: theo `txlogisticId`, `templateSize` (`A6`, `A5`, `K80`...), trả PDF base64. **Tra hành trình** `logistics/trace`: `billcodes` cách nhau dấu phẩy, tối đa 30.

**Idempotency (đổi mục 7).** Mã lỗi `145003204`: trùng `txlogisticId`. Vì vậy gửi lại **cùng một `txlogisticId`** không thể tạo đơn thứ hai. Khi `CHUA_RO`, trước tiên hỏi `printOrder` theo `txlogisticId`: có `billCode` thì đơn đã tạo; không có thì người thật mới được bấm "Thử lại" với đúng mã cũ. Vẫn không tự gọi lại.

**Còn chưa biết:** phí gọi API, trạng thái xác thực nhà phát triển của tài khoản, `customerCode` và mật khẩu API, J&T có mở môi trường chính thức không, tên địa chỉ nào J&T chấp nhận trong môi trường thử.

