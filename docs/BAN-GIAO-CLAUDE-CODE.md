# Bàn giao cho Claude Code CLI trên máy tính cá nhân · 30/11/2026

> **Cập nhật 10/12/2026:** bản này ghi theo `main` ngày 30/11. Trạng thái mới hơn (PR tới #290, migration tới `V81`, Jev, TikTok, quy tắc gộp PR 09/12) nằm ở [BAN-GIAO-AI-KHAC.md](BAN-GIAO-AI-KHAC.md); phần quy tắc và bẫy bên dưới vẫn đúng.

**Tài liệu này để làm gì.** Phùng Việt muốn tự code trên máy tính (PC) bằng Claude Code CLI. Phiên Claude mới không nhớ cuộc trò chuyện cũ, nên mọi thứ cần biết nằm ở đây và ở [CLAUDE.md](../CLAUDE.md). **Đọc CLAUDE.md và file này trước khi sửa bất cứ thứ gì.** Ghi theo `main` ngày 30/11/2026 (PR tới #226, migration mới nhất `V73`, số mới là `V74`). Chỗ nào ghi "cần xác nhận" là chỗ người viết không tự kiểm được: hỏi Phùng Việt hoặc xem mã, đừng đoán.

**Không có trong file này (và không bao giờ được thêm):** mật khẩu, token, khóa SSH, nội dung `.env`, số điện thoại, tên, mã Zalo của khách hay của tài khoản phụ, địa chỉ IP máy chủ. Máy chủ chỉ gọi bằng nhãn "Tencent" và "MatBao"; địa chỉ thật Phùng Việt tự điền ở máy mình.

---

## 1. Mục tiêu và nghiệp vụ (nói ngắn)

- **Cửa hàng** của bố mẹ Phùng Việt bán **chủ yếu áo điều hòa và phụ kiện áo điều hòa** (trong đó có pin), không chỉ pin. Phần lớn khách mua qua TikTok Shop; hàng gửi bằng Viettel Post (đầu năm) rồi chuyển hẳn sang J&T.
- **Sản phẩm (Phùng Việt xác nhận 30/11):** áo vải mỏng nhẹ, thường chống nắng, cổ/tay/gấu ôm vừa; có **2 quạt nhỏ ở lưng hoặc eo** hút không khí vào, gió luồn làm mồ hôi bay hơi nên mát; **pin sạc 5V cắm USB** để trong túi áo (pin là phụ kiện bán kèm). **Chỉ hữu ích khi trời NÓNG; vùng rét thì không bán được.** Từ 30/11/2026 (Phùng Việt duyệt) "nóng" không chỉ là nhiệt độ mà là **điểm hợp mặc áo điều hòa** (`HeatFit`): nhiệt độ CẢM NHẬN (chỉ số nóng bức từ nhiệt độ cao nhất và độ ẩm lúc nóng nhất) từ 35°C là Rất hợp, từ 31°C là Hợp, dưới đó Chưa hợp; mưa lớn ở nhiều nơi (từ 50% khách ở tỉnh có ngày mưa từ 10 mm) hoặc ẩm từ 90% hạ một bậc; nắng nóng khô (ẩm dưới 60%, mây dưới 50%) lên một bậc; cả khu vực là trung bình các ngày gửi có số liệu; thiếu số liệu thì "Chưa rõ" (không bao giờ xanh), trừ khi thiếu độ ẩm mà nhiệt độ cao nhất dưới 26°C thì chắc chắn Chưa hợp. Ngưỡng chỉnh được: `limits.heat` (biến `APP_ADVISOR_HEAT_VERY_FEELS`, `_FIT_FEELS`, `_HUMID_PERCENT`, `_RAINY_PERCENT`, chưa truyền qua docker-compose.shared.yml). Mọi chỗ AI (đề xuất chiến dịch, trả lời khách, soạn tin) phải coi đây là hàng mùa nóng; **đừng bao giờ dùng "rét/lạnh" làm lý do mời mua**. `ProposalValidator` loại đề xuất có điểm Chưa hợp (thay chốt 30°C của #224); thẻ ghi nhãn và một câu lý do (`campaign_proposal.heat_fit`, `heat_note`, V74; cột `hot_temp` của V73 không còn ghi). Độ ẩm và mây ban ngày lưu trong `weather_forecast.daily` (JSON, hai phần tử cuối mỗi ngày; dự báo lưu từ bản cũ thì null cho tới lần cập nhật kế). Cảnh báo "Lạnh bất thường" trên bản đồ còn câu "cân nhắc chuẩn bị hàng": chưa hỏi Phùng Việt, cần xác nhận trước khi sửa.
- **Adh** là hệ thống quản trị của cửa hàng: nhập đơn J&T/Viettel Post, quản khách, rồi **tài khoản Zalo phụ tự nhắn Tin 1** (một lời mời duy nhất cho mỗi khách đã mua đúng một lần và nhận hàng thành công), **tự gửi lời mời kết bạn**, **tự thêm khách đồng ý vào nhóm Zalo theo khu vực** (Tây Ninh, Bắc, Trung, Nam... xếp theo tỉnh), **tự tạo nhóm** khi cần, và **AI (DeepSeek)** đọc/trả lời tin riêng của khách, đề xuất chiến dịch. Ưu đãi nói với khách: mua trong nhóm giảm 10% so với TikTok, miễn ship.
- **Người dùng cuối:** mẹ (dùng **điện thoại**, là phó nhóm các nhóm Zalo, trả lời khách bằng Zalo thật của mẹ); Phùng Việt là chủ dự án, bật công tắc, duyệt đề xuất AI (**chỉ duyệt trên PC**). Giao diện **100% tiếng Việt**, gọi là "trợ lý AI", không dùng chữ "bot".
- Nghiệp vụ đầy đủ, theo thứ tự thực tế: [NGHIEP-VU-HIEN-HANH.md](NGHIEP-VU-HIEN-HANH.md). Đặc tả gốc: `01_DAC_TA_NGHIEP_VU.md`; quyết định D1 đến D23: `03_DINH_CHINH_KY_THUAT_VA_KE_HOACH.md` và mục 3 của CLAUDE.md.

## 2. Kiến trúc

| Phần | Là gì | Ở đâu |
| --- | --- | --- |
| `app/` | Ứng dụng Java 25 + Spring Boot (gói `vn.shop.crm`), PostgreSQL, giao diện Thymeleaf; CSP cấm script/style nội tuyến | máy Tencent |
| `zalo-bridge/` | Cầu nối Node 20 dùng thư viện `zca-js` (không chính thức, xem [ADR-0002](ADR-0002-bo-noi-zalo-khong-chinh-thuc.md)); mỗi cầu nối giữ MỘT phiên Zalo trong volume riêng | cầu nối 1: Tencent; cầu nối 2: MatBao |
| PostgreSQL | Dữ liệu thật của khách (không đưa lên git) | cùng máy Tencent với app |
| DeepSeek | AI qua API; mọi lượt gọi đi qua `AiGate` (trần lượt, cầu dao); chỉ gửi văn bản đã che, không số điện thoại, địa chỉ, mã Zalo, tên khách | gói `vn.shop.crm.ai` |
| `infra/` | Docker Compose, script deploy, sao lưu, phân tích dữ liệu | [RUNBOOK](RUNBOOK.md) |
| CD | **GitHub Actions** (`.github/workflows/cd.yml`): khi CI và ảnh Docker cùng SHA trên `main` xanh, SSH vào HAI máy (khóa riêng, lệnh bắt buộc `deploy <sha>`), môi trường GitHub `production` chỉ nhận `main`. Máy Tencent đi qua `auto-deploy.sh` (sao lưu, tự lùi); máy MatBao chỉ cập nhật đúng cầu nối adh. Cron 10 phút ở Tencent là dự phòng | RUNBOOK mục 9 |

- **Tencent** (tên máy `VM-0-12-ubuntu`): chạy app, PostgreSQL, cầu nối 1, Caddy (HTTPS qua tên miền tạm `sslip.io`, chưa có tên miền thật). **RAM thật chỉ khoảng 2 GB** (Phùng Việt xác nhận; bản ghi "6 GB" trong tài liệu cũ là NHẦM). Còn có các phiên `claude rc` chạy nền. `deploy.sh` từ chối khi RAM trống dưới 250 MB.
- **MatBao** (tên máy `ubuntu`, RAM ~6 GB, 2 CPU): chạy cầu nối 2 của adh (thư mục `/home/deploy/adh-bridge2`, project Compose `adh-zalo-bridge-2`); app gọi qua đường hầm SSH. **Máy này CÒN CHẠY `legal-office` (dự án production khác): tuyệt đối không đụng.** Chỉ được thao tác đúng container/compose của cầu nối adh, sao lưu trước.
- **Nhiều tài khoản Zalo phụ (D23):** hai tài khoản phụ cố định chạy song song, mỗi cái một cầu nối. Mỗi khách gắn CỐ ĐỊNH một tài khoản lúc Tin 1; hạn mức, nghỉ, khung giờ, cầu dao, phó nhóm, AI đều theo tài khoản; mẹ là phó nhóm ở mọi nhóm. Khi sửa mã Zalo: mọi truy vấn bảng có `account_id` và mọi khóa `app_setting` riêng từng tài khoản phải đi qua `ZaloAccountContext` (`sql()`, `settingKey`). Hướng dẫn: [HUONG-DAN-NHIEU-TAI-KHOAN-ZALO.md](HUONG-DAN-NHIEU-TAI-KHOAN-ZALO.md).
- **Nhóm Zalo dùng chung** (tài khoản 1 thêm khách vào nhóm do tài khoản 2 làm chủ, ví dụ "Tây Ninh - 01"): tắt mặc định, đang thử một cặp đã duyệt. Xem [KE-HOACH-NHOM-ZALO-DUNG-CHUNG.md](KE-HOACH-NHOM-ZALO-DUNG-CHUNG.md).

## 3. Trạng thái hiện tại (30/11/2026)

- `main` ở PR #226. Đợt gần đây: làm lại **thẻ duyệt chiến dịch AI** trên `/advisor` (#220 đến #226: số khách khớp thật, tin sẽ gửi, so với lần trước, bản đồ nhỏ, một bộ lọc duy nhất, nút "Sửa trong form"); chốt thời tiết nóng (#224); sửa cầu dao và nút gửi lại lời mời (#219); giao diện làm lại, dọn luồng nhắn tay (#190, #198 đến #207); phân tích dữ liệu (mục 6).
- **Production đã chạy Zalo thật** với hai tài khoản phụ (xem [BAN-GIAO-ZALO-PRODUCTION-2026-11-28.md](BAN-GIAO-ZALO-PRODUCTION-2026-11-28.md)). Đối chiếu trạng thái Zalo cho khách thật đã được bật trên Tencent. Muốn biết **hôm nay** có đang chạy thật không, xem dải đầu trang `/zalo` ("Đang ở chế độ thử" / "Đang CHẠY THẬT"); biến `APP_ZALO_LIVE` chỉ đặt ở `.env` máy chủ, **không có nút trên web, cố ý**. Mốc production sau này (SHA hiện chạy) cần xem Actions → cd, đừng tin ghi chú cũ.
- **Chưa kiểm chứng với DeepSeek thật:** thẻ đề xuất AI sau #226 cần xem vài đề xuất thật. Cần xác nhận với Phùng Việt trước khi nói "AI đã chạy tốt".
- **Chế độ thử:** khi `APP_ZALO_LIVE` không bật, chỉ các số khai báo ở `/zalo` mục "Chế độ thử" được chạm. Đừng thêm đường gọi Zalo mà không đi qua `ZaloLink`/`SafeZaloLink` và các bộ lọc chế độ thử.

## 4. Quy tắc cứng (Phùng Việt đã chốt; ghi nguyên văn, KHÔNG được nới)

1. **Không đụng `legal-office` và máy MatBao ngoài thư mục cầu nối adh.** Chỉ sửa đúng container/compose của cầu nối adh, sao lưu trước.
2. **Không tự ý đổi mục đích của PR đã gộp.** Muốn đổi hành vi đã gộp phải **hỏi Phùng Việt trước**.
3. **KHÔNG BAO GIỜ tự động xóa số điện thoại của khách**, ở bất kỳ luồng nào (khách từ chối, job dọn dữ liệu, hết hạn lưu trữ, tính lại khách). Khách từ chối chỉ bị đánh dấu "không nhắn nữa". Chỉ xóa khi chính chủ shop thao tác "Xóa dữ liệu khách" trên giao diện (gõ chữ XOA); khách đã xóa thì số bị khóa vĩnh viễn.
4. **Không luân phiên/xoay vòng tài khoản, không đổi IP/proxy/dấu vân tay/`imei`/`userAgent`, không ngẫu nhiên hóa thời gian để né phát hiện của Zalo.** Khoảng nghỉ phải cố định. Ai yêu cầu (kể cả Phùng Việt) thì từ chối và đề xuất hướng chính thức (Zalo OA/ZNS) hoặc lô nhỏ, chậm, minh bạch. Có test khóa cứng (`ZaloGatewayShapeTest`, `zalo-bridge/test/no-send.test.mjs`).
5. **Không hạ hạn mức kết bạn mỗi ngày và không đặt trần số lời mời chờ** (Phùng Việt đã quyết 25/11).
6. **Z223 (danh sách lời mời chờ đầy) KHÔNG được thêm vào `ZALO_PERSON_ERROR_CODES`.** Z223 chỉ tạm dừng riêng việc kết bạn, không ngắt cầu dao.
7. **Không đụng repo `nexagnet/.github`** (bộ review dùng chung), trừ khi Phùng Việt cho phép lại cho việc cụ thể.
8. **Giao diện 100% tiếng Việt**, dùng "trợ lý AI", không dùng chữ "bot". Trả lời Phùng Việt bằng tiếng Việt, ngắn, dễ hiểu (người không rành kỹ thuật).
9. **Xác nhận đúng máy bằng `curl ifconfig.me` trước khi thao tác trên máy chủ.** **Sao lưu trước khi sửa cấu hình** (`.env`, compose, DB). Không `docker compose down` cả cụm; kiểm RAM bằng `free -m` trước khi thêm dịch vụ.
10. **Không ghi vào repo, log hay PR:** mật khẩu, khóa, token, mã tài khoản Zalo, mã nhóm Zalo thật, phiên đăng nhập, số điện thoại hay dữ liệu khách thật. CI chặn file Excel, `data_product/` và `.env`; đừng lách. Dữ liệu thử chỉ dùng `fixtures/` (giả).
11. Việc không đảo ngược được hoặc đụng máy chủ thật (deploy tay, xóa dữ liệu, đổi mật khẩu, sửa `.env`, kill tiến trình) thì **hỏi trước**. Bản thân mọi PR gộp vào `main` (CI xanh) tự lên production trong vài phút.
12. **Tránh deploy trong khung giờ gửi 08:00 đến 22:00** nếu không cần gấp: tạo lại container làm cầu nối nối lại phiên và có thể đứt nhịp gửi/đối chiếu. Cầu nối chỉ kiểm bạn/nhóm trong khung 08:00 đến 20:00. Múi giờ máy chủ là Asia/Shanghai nhưng mã dùng giờ Việt Nam.
13. Hạn mức khách được nhắn Tin 1 mỗi ngày, khoảng nghỉ 120 giây, khung giờ, cầu dao, chế độ thử: **không nới**. Chiến dịch chỉ được đặt giá trị CHẶT hơn trần hệ thống.
14. AI: tắt mặc định; mọi việc ngôn ngữ tự nhiên dùng AI, không so từ khóa; AI trả lời khách xưng "em" gọi "bác", một câu ngắn, không chữ ký, **không bao giờ nhận mình là người**; khách hỏi thẳng thì nói thật là trợ lý AI; không nói về đổi trả của TikTok, không chê nền tảng.

## 5. Bài học và bẫy (đọc trước khi sửa phần Zalo)

- **Mã lỗi Zalo.** Z122: người nhận không nhận tin từ người lạ (lỗi RIÊNG người đó, không dừng cầu dao; `BRIDGE_STRANGER_BLOCKED_CODES`). Z212: không tìm thấy theo số điện thoại (người đó tắt cho tìm bằng số). Z216: số chưa đăng ký/Zalo từ chối ngay, nên tin nhiều khả năng **chưa tới**; cách xử lý Z216 **giữ nguyên**, chưa đổi. Z223: danh sách lời mời đang chờ của tài khoản phụ đầy (~50). Z114 xuất hiện trong nhật ký 26/11 (cần xác nhận ý nghĩa). **Z245: cần xác nhận**, người viết không tìm thấy trong mã. Cầu nối 2 hiện đặt `ZALO_PERSON_ERROR_CODES=225,122,212,216` ở `.env` của nó (đã sao lưu); **không thêm 223**. Mã lỗi thật chỉ tin khi đọc từ nhật ký cầu nối, đừng đoán.
- **DUPLICATE.** Cầu nối ghi mỗi lời mời kết bạn vào sổ chống trùng (`friendLedger`, mỗi người một lần). Gửi lại tới cùng mã Zalo luôn trả `PERSON_ERROR/DUPLICATE`, kể cả sau khi thu hồi. Bản ghi DUPLICATE không được tính vào cầu dao hay tỷ lệ lỗi sức khỏe (#219): trước đó 3 lần DUPLICATE liền đã ngắt oan cầu dao tài khoản 2 hai lần. Nút "Gửi lại lời mời" ở tab "Lệch trạng thái" ẩn khi sổ đã có FRIEND/OK cho khách đó. Muốn đổi luật "mỗi người một lời mời" phải được Phùng Việt duyệt riêng.
- **Cầu dao** (`tripAndStop`): Zalo cảnh báo, lỗi lạ, hoặc nhiều lỗi liên tiếp thì dừng mọi gửi tin và thêm nhóm chờ người mở. Lỗi riêng người, cả nhóm, hệ thống tách ba loại với ngưỡng riêng. Cảnh báo Zalo hạn chế ở một tài khoản thì dừng chung tất cả chờ người xem. Người mở cầu dao sau khi xem nhật ký, không tự mở bằng mã.
- **Đối chiếu tin đã gửi.** Tin 1 kết quả "không rõ" (`UNKNOWN`, `GUI_CHUA_RO`) thì **không bao giờ tự gửi lại**. Đang làm hướng đọc lại lịch sử tin bằng `requestOldMessages` để phân loại, rồi gửi lại **một lần có chặn trùng**; Phùng Việt muốn loại bỏ việc phải làm tay. Mọi cách đối chiếu chỉ ĐỌC, không gửi thử. Tab "Lệch trạng thái" ở `/zalo` (theo từng tài khoản) cho gửi lại lời mời tay đúng một lần sau khi đọc xác nhận `NONE` ít nhất 30 phút. Khách đánh dấu `FRIENDED` bằng tay mà thiếu `zalo_uid` (ví dụ khách #26/#349) từng làm kẹt nhóm: cần xác nhận đã sửa chưa trước khi dựa vào.
- **Phó nhóm.** Zalo chỉ cho đặt phó nhóm với người đang ở trong nhóm; hai đường tự thêm mẹ từng kẹt nhau ở nhóm Tây Ninh - 01 (PR #208 sửa, cần xác nhận kết quả thật). Bố cục `zalo-deputy.html`, `ZaloDeputyReconcileService`.
- **RAM Tencent chỉ ~2 GB.** Phiên `claude --print` cũ có thể chiếm ~600 MB; không thêm dịch vụ nặng, ảnh Docker build sẵn bằng GitHub Actions (`ghcr.io/nexagnet`), không build trên máy. Giai đoạn 1 phải miễn phí; giữ Postgres cục bộ; KHÔNG thêm Redis, Chatwoot, LangChain4j.
- **Migration:** không đổi tên migration đã gộp (máy chủ có thể đã chạy, sai checksum). Hai PR song song dễ lấy trùng số: trước khi mở PR có migration, gộp `main` vào nhánh và `ls app/src/main/resources/db/migration | sort -V | tail` xem số cuối (hiện `V73`). Bảng mới phải thêm vào danh sách TRUNCATE của `AbstractPostgresTest`. **Cột mới phải thêm một dòng vào `infra/analytics/setup.sql`** (`A` hoặc `X`), nếu không `AnalyticsAccessTest` đỏ.
- **Bộ lọc đề xuất AI** lưu ở `campaign_proposal.filter_json` phải là JSON đầy đủ do `CustomerFilter.toJson()` sinh (thiếu khóa boolean thì `fromJson` trả NONE). AI chỉ nhận số liệu ẩn danh (ô dưới 10 khách bị ẩn), không số điện thoại.
- **Khách mua nhiều lần:** mặc định mỗi chiến dịch `max_purchases = 1`; chỉ chiến dịch đặt lớn hơn mới mời được (đã duyệt 25/11). Mẫu có lọc "đơn đổi" đang khóa vì chưa biết đơn đổi ghi thế nào trong file J&T.
- **Mã nhắn tay chạy ngầm** (`SendService.today/markMessaged/exportCsv`, `ManualExportSender`) và giấy in A5/QR (`/n`, `/moi`, `/print`) **GIỮ**, chưa xóa; đừng xóa khi chưa hỏi.
- **Test cần người dùng không phải root** (PostgreSQL nhúng). Trên PC bình thường không gặp vấn đề này.

## 6. Nền phân tích dữ liệu

Chi tiết: [HUONG-DAN-PHAN-TICH-DU-LIEU.md](HUONG-DAN-PHAN-TICH-DU-LIEU.md).

- **`analytics_ro`:** tài khoản Postgres chỉ-đọc, chỉ đọc các cột đánh dấu `A` trong `infra/analytics/setup.sql` (không số điện thoại, tên, địa chỉ, mã Zalo, nội dung tin). Truy vấn: `infra/analytics-psql.sh "SELECT ..."` trên Tencent.
- **Log lâu dài:** `~/adh-logs/` (cron 10 phút, giữ 45 ngày) trên Tencent; log container tự mất khi tạo lại, nên script này lưu trước.
- **Xuất che số 03:40 mỗi đêm:** `~/adh-analytics/<ngày>/` (`latest` trỏ ngày mới nhất), mỗi bảng một `.csv.gz`.
- **Trang Báo cáo sức khỏe** (`HealthReportController`, mẫu `health-report.html`): chỉ đọc; tỉ lệ kết bạn và vào nhóm, tin gửi theo ngày, lỗi theo mã Zalo, khách "không rõ kết quả", nhóm và phó nhóm, cảnh báo đang mở; không có thông tin cá nhân; không tính số thử.
- Phiên Claude trên Tencent (`adh-server`) có thể chạy các truy vấn này khi được nhờ; trên PC bạn không có quyền vào, trừ khi tự SSH (hỏi trước).

## 7. Quy trình PR

1. Mỗi việc một nhánh `claude/project-thread-*` (hoặc `codex/*` nếu dùng Codex) từ `main` mới; sau khi gộp thì khởi lại nhánh từ `main`. PR nhỏ, một việc.
2. **Mở PR dạng THƯỜNG** (không nháp): Claude Action trước đây bỏ qua PR nháp (nay `review_drafts` đã bật, nhưng vẫn mở dạng thường cho chắc). Mô tả theo mẫu `.github/pull_request_template.md`: đánh dấu vùng rủi ro (cổng gửi tin, cầu dao, mã lỗi Zalo, số điện thoại, `.env`/`infra`, chặn trùng, migration). Backend phải review kỹ (đọc diff, chạy test) và **ghi kết quả review vào mô tả PR**.
3. **CHỜ review của Claude Action** (workflow `nexagnet-claude-reviewer`), đọc bình luận, sửa điểm đúng, rồi mới gộp. Chỉ review này là chính thức. **Ngoại lệ 11/12/2026:** Claude Code tự đánh cờ `skip-review: yes` (PR code nhỏ) và/hoặc `skip-ci: yes` (PR chỉ tài liệu) trong mô tả PR TRƯỚC khi đẩy; điều kiện ở CLAUDE.md mục 10. CI phải xanh (`ci`: test Java, test cầu nối; `image`).
4. **PR chỉ tài liệu hoặc code thường:** được tự gộp khi CI xanh, không xung đột và review đạt. **PR đụng `infra/`, `deploy/`, `.github/`, `CLAUDE.md`:** Claude Action chỉ nhận xét để tham khảo, workflow `review-helper` ghi "cần người xem tay"; **Phùng Việt đọc diff và gộp tay**. PR đụng `.claude`, `tools/autopilot`, `.mcp.json`, `.env` thì cổng chặn hẳn.
5. Gộp vào `main` là lên production (CD). Đừng gộp PR đụng Zalo/cầu nối vào lúc 08:00 đến 22:00 nếu không cần.

## 8. Việc đang mở và việc tiếp theo

Đang mở, người dùng đã chốt "để sau" (đừng tự làm): xem [DIEM-REVIEW-CON-MO.md](DIEM-REVIEW-CON-MO.md).

1. **Đối chiếu tin Tin 1 "không rõ" + gửi lại có chặn trùng** (mục 5); phó nhóm Tây Ninh - 01 (#208) và khách thiếu `zalo_uid`: cần xác nhận kết quả thật.
2. **Nhóm dùng chung:** hai điểm đổi hành vi (#188, #189 trong DIEM-REVIEW-CON-MO) để sau, cần duyệt riêng.
3. **Thẻ đề xuất AI:** việc 7 "AI chọn mẫu dựng sẵn" chưa làm, tùy chọn; chạy thử với DeepSeek thật rồi xem đề xuất.
4. `checkMatches` cho mọi đề xuất AI (#177): chờ Phùng Việt xác nhận hành vi mong muốn.
5. Đổi tên và ảnh đại diện tài khoản Zalo phụ trên điện thoại (việc của Phùng Việt, không làm bằng mã). Kênh báo "cần người thật" cho mẹ ngoài trang Adh.
6. `--doi-soat` J&T thật; tên miền thật rồi mới in giấy A5; chốt cách ghi nhận đơn qua nhóm (tiền tố `NHOM-`).
7. Máy chủ: đưa các tối ưu RAM thật (heap Java, tham số Postgres, zram) vào `docs/RUNBOOK.md` (hiện chưa ghi); sao lưu ra ngoài máy chủ; kiểm lần phục hồi trên DB cô lập.
8. **Tài liệu PDF hướng dẫn cấu hình có ảnh chụp, khoanh vùng** và đưa tài liệu nghiệp vụ vào cùng một PDF: Phùng Việt dặn làm **sau khi code ổn định**; chưa giao.
9. Giai đoạn 2 (AI trong nhóm, đội bán hàng, tra nhiều sản phẩm): **chưa làm**, đừng code khi chưa có lời duyệt (PR #150 nháp, tham khảo).

## 9. Tự chạy Claude Code CLI trên PC (từng bước)

Làm một lần. Nếu bước nào lỗi, chụp màn hình rồi hỏi Claude (cứ mở `claude` và dán lỗi). Lệnh cài đặt thay đổi theo thời gian, nên kiểm trang cài đặt chính thức của Claude Code nếu lệnh dưới không chạy (cần xác nhận).

1. **Cài công cụ:** Git (git-scm.com), Node.js 20 trở lên, **JDK 25** (Temurin; nếu chỉ có JDK 21 thì xem bước 5), và Claude Code CLI (theo hướng dẫn trên trang chính thức của Claude Code). Đăng nhập GitHub bằng tài khoản có quyền vào `nexagnet/adh` (lệnh `gh auth login` nếu có GitHub CLI).
2. **Tải mã về:** mở Terminal (PowerShell) rồi gõ:
   ```
   git clone https://github.com/nexagnet/adh.git
   cd adh
   ```
3. **Mở Claude Code trong thư mục đó:** gõ `claude`. Câu đầu tiên nên là: *"Đọc CLAUDE.md và docs/BAN-GIAO-CLAUDE-CODE.md rồi tóm tắt cho tôi, trả lời tiếng Việt."* Claude sẽ tự đọc đủ bối cảnh.
4. **Giao việc:** nói bằng tiếng Việt thường ("sửa chữ ở trang X", "thêm ô lọc Y"). Nhớ dặn: *"làm trên nhánh mới từ main, chạy test, rồi mở PR dạng thường"*.
5. **Chạy test (Claude thường tự chạy):**
   - Java: `cd app` rồi `./mvnw verify` (trên Windows dùng `mvnw.cmd verify`). Chỉ có JDK 21: thêm `-Djava.version=21 -Dmaven.compiler.release=21`. Test dùng PostgreSQL nhúng nên **không chạy bằng quyền root/Administrator đặc biệt**; dùng tài khoản thường.
   - Cầu nối: `cd zalo-bridge`, `npm ci --ignore-scripts`, `npm test`.
   - Chạy thử app với dữ liệu giả: xem `README.md`.
6. **Mở PR:** Claude đẩy nhánh và mở PR; mô tả PR theo mẫu (mục 7). Rồi **chờ Claude Action review**, đọc nhận xét, sửa, CI xanh mới gộp. PR đụng `infra/` hoặc `CLAUDE.md` thì bạn tự đọc và bấm gộp.
7. **Đừng làm trên PC:** không dán mật khẩu, token, `.env` hay dữ liệu khách thật vào cuộc trò chuyện hay file; không SSH vào máy chủ nếu chưa hỏi; không chạy Zalo thật từ máy PC (chỉ máy chủ có cầu nối).

## 10. Tài liệu nên đọc theo nhu cầu

| Việc | Đọc |
| --- | --- |
| Vận hành, deploy, sự cố | [RUNBOOK.md](RUNBOOK.md) (mục 5a, 5c, 9) |
| Zalo thật, hai cầu nối, phó nhóm | [BAN-GIAO-ZALO-PRODUCTION-2026-11-28.md](BAN-GIAO-ZALO-PRODUCTION-2026-11-28.md), [ZALO-BRIDGE-API.md](ZALO-BRIDGE-API.md) |
| Nhiều tài khoản | [NGHIEN-CUU-NHIEU-ZALO-PHU.md](NGHIEN-CUU-NHIEU-ZALO-PHU.md), [HUONG-DAN-NHIEU-TAI-KHOAN-ZALO.md](HUONG-DAN-NHIEU-TAI-KHOAN-ZALO.md) |
| AI đề xuất chiến dịch | [THIET-KE-AI-DE-XUAT-CHIEN-DICH.md](THIET-KE-AI-DE-XUAT-CHIEN-DICH.md), [THIET-KE-CAU-HINH-CHIEN-DICH-LINH-DONG.md](THIET-KE-CAU-HINH-CHIEN-DICH-LINH-DONG.md) |
| AI trả lời khách | [THIET-KE-AI-TRA-LOI.md](THIET-KE-AI-TRA-LOI.md), [THIET-KE-AI-DOC-TIN-DEN.md](THIET-KE-AI-DOC-TIN-DEN.md) |
| Phân tích dữ liệu | [HUONG-DAN-PHAN-TICH-DU-LIEU.md](HUONG-DAN-PHAN-TICH-DU-LIEU.md) |
| Chạy thử có kiểm soát | [HUONG-DAN-CHAY-THU-TOAN-DIEN.md](HUONG-DAN-CHAY-THU-TOAN-DIEN.md) |
| Điểm review còn mở | [DIEM-REVIEW-CON-MO.md](DIEM-REVIEW-CON-MO.md) |
