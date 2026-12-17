# Bàn giao cho AI coding khác · 10/12/2026

**Để làm gì.** Phùng Việt (chủ dự án) sẽ dùng một AI coding khác (không phải phiên Claude đang làm việc cùng họ) để code tiếp `adh`. AI mới không nhớ gì về các cuộc trò chuyện cũ, nên file này gom những gì các phiên Claude trước đã biết: nghiệp vụ, quyết định, hạ tầng, trạng thái PR và việc đang dở. Ghi theo `main` ngày 10/12/2026 (commit `11d7112`, PR tới #290, migration mới nhất `V81`).

**Thứ tự đọc.** (1) File này. (2) [CLAUDE.md](../CLAUDE.md), nhớ rằng nhiều ghi chú ngày 24/11 đến 30/11 trong đó là ảnh chụp cũ; khi mâu thuẫn thì mục 10 của CLAUDE.md, [PHAM-VI.md](PHAM-VI.md) và file này thắng. (3) [BAN-GIAO-CLAUDE-CODE.md](BAN-GIAO-CLAUDE-CODE.md) (ghi theo `main` ngày 30/11, vẫn đúng về quy tắc, bẫy Zalo và cách chạy trên PC; các con số PR và migration trong đó đã cũ). (4) [BAN-GIAO-ZALO-PRODUCTION-2026-11-28.md](BAN-GIAO-ZALO-PRODUCTION-2026-11-28.md). Rồi tra theo việc ở mục 12.

**Không có trong file này và không bao giờ được thêm:** mật khẩu, khóa API, token, khóa SSH, nội dung `.env`, số điện thoại, tên, mã Zalo của khách hay của tài khoản phụ, mã nhóm Zalo thật, địa chỉ IP máy chủ. Máy chủ chỉ gọi bằng nhãn "Tencent" và "MatBao". Chỗ nào ghi "chưa kiểm" là chỗ người viết không tự kiểm được từ môi trường cloud: hỏi Phùng Việt hoặc xem mã, đừng đoán.

---

## 1. Người dùng và cách làm việc

- **Phùng Việt** là chủ dự án; bố mẹ họ là chủ cửa hàng. Mẹ dùng **điện thoại**, là phó nhóm các nhóm Zalo và là người trả lời khách thật. Phùng Việt bật công tắc, duyệt đề xuất AI (chỉ trên PC), và không rành kỹ thuật.
- **Trả lời bằng tiếng Việt**, ngắn, dễ hiểu, câu đầy đủ. Giao diện web **100% tiếng Việt**, dùng "trợ lý AI", không dùng chữ "bot". Họ hay trả lời tắt, ví dụ "có", "làm luôn"; câu trả lời đó là quyết định thật, nhưng chỉ cho đúng việc đang hỏi.
- Họ đã dặn: "đừng làm việc nhỏ cũng hỏi tôi". Việc đảo ngược được thì cứ làm rồi báo; việc không đảo ngược được, đụng máy chủ thật, nhà cung cấp mới, hay vùng đóng băng/ngoài phạm vi thì **hỏi trước** (mục 5).
- Họ có một **PC Windows** (tên máy `VietPT`) có Edge đã đăng nhập sẵn TikTok Seller Center, J&T và adh. Các phiên Claude trước điều khiển Edge qua cổng gỡ lỗi cục bộ (DevTools) để xuất đơn TikTok và soi giao diện. AI mới chỉ làm vậy khi họ cho phép từng việc; gặp captcha, OTP hay yêu cầu xác minh thì dừng và báo, không né.

## 2. Hệ thống là gì (rất ngắn)

Cửa hàng bán **áo điều hòa** (áo vải mỏng có 2 quạt nhỏ ở lưng/eo, pin sạc 5V cắm USB để trong túi là phụ kiện bán kèm) và phụ kiện. **Chỉ bán được khi trời nóng**; AI không bao giờ dùng "rét/lạnh" làm lý do mời. Phần lớn khách mua qua TikTok Shop; hàng gửi Viettel Post đầu năm (file đơn đến 23/06) rồi chuyển hẳn sang J&T (Viettel Post từ chối giao pin; khoảng trống tháng 1 đến 2 của Viettel Post là bình thường).

**Adh** nhập đơn J&T/Viettel Post, quản khách, rồi cho **tài khoản Zalo phụ**: gửi **Tin 1** (một lời mời duy nhất cho mỗi khách đã mua đúng một lần và nhận hàng thành công), **gửi lời mời kết bạn**, **thêm khách đồng ý vào nhóm Zalo theo khu vực** (tự tạo nhóm khi cần, mẹ là phó nhóm), và **AI đọc/trả lời tin riêng của khách lúc mời**. Ưu đãi nói với khách: mua trong nhóm giảm 10% so với TikTok, miễn ship.

Nghiệp vụ theo thứ tự thực tế: [NGHIEP-VU-HIEN-HANH.md](NGHIEP-VU-HIEN-HANH.md). Đặc tả gốc `01_DAC_TA_NGHIEP_VU.md`; quyết định D1 đến D23 ở `03_DINH_CHINH_KY_THUAT_VA_KE_HOACH.md` và CLAUDE.md mục 3.

## 3. Phạm vi (khóa 05/12/2026, đọc [PHAM-VI.md](PHAM-VI.md))

Chủ dự án chốt: *"Phạm vi chỉ có mời khách vào nhóm và trả lời tin nhắn riêng của khách lúc mời. Không làm tự tạo đơn J&T ở repo này."* Ưu tiên 3 tháng: phần mời nhóm Zalo **chạy ổn**. Người dùng trong 6 tháng: chủ dự án và mẹ.

- **Trong phạm vi:** lấy danh sách khách (nhập J&T, Viettel Post, extension J&T, **file đơn TikTok để phân nhóm hàng**), chiến dịch và bộ lọc, Tin 1, lời mời kết bạn, vào nhóm, tạo nhóm, phó nhóm, nhóm dùng chung, đọc và lưu tin riêng, nhận ra khách từ chối, trả lời về nhóm và ưu đãi, chuyển người thật, hạn mức, cầu dao, chế độ thử, cảnh báo, hai tài khoản phụ, triển khai, sao lưu.
- **Đóng băng (chỉ sửa lỗi; muốn gỡ hay đổi hành vi phải được duyệt):** `/advisor` (AI đề xuất chiến dịch), bản đồ và thời tiết, `/performance`, nhập đối soát, phân tích dữ liệu, tin nhắc lần 2 và 3, khách từng từ chối quay lại, bảo hành và khiếu nại, gói `bot`, đường gửi cũ trong gói `send`.
- **Ngoài phạm vi:** chốt đơn, đơn bán, kho, bảng giá, thanh toán; tự tạo/hủy/in đơn bằng API J&T; đọc hay trả lời tin trong nhóm Zalo; Zalo OA, Facebook, TikTok, chat web; phân quyền, nhiều shop; tài khoản Zalo thứ ba; RabbitMQ, Redis, Python, LangGraph, Chatwoot.
- Muốn thêm việc ở mục đóng băng hay ngoài phạm vi: **sửa PHAM-VI.md trước** (ghi ngày và câu chốt của chủ dự án), rồi mới viết mã.

## 4. Dòng thời gian quyết định (để hiểu vì sao mã như vậy)

| Ngày | Quyết định |
| --- | --- |
| 21/11 | Dùng **tài khoản Zalo cá nhân phụ** (không bao giờ dùng Zalo của bố mẹ); ai đồng ý kết bạn thì thêm vào nhóm theo khu vực; mỗi khách đúng **một Tin 1**. J&T không có API chính thức. |
| 23/11 | **D18**: bỏ nguyên tắc "không tự gửi tin"; tự gửi có hạn mức công khai, nghỉ cố định, khung giờ, cầu dao. Tên nhóm mẫu "Áo điều hòa ADH - Khu vực - 01". **KHÔNG BAO GIỜ tự xóa số điện thoại khách.** **D19**: một tài khoản Zalo cho mời + nhóm + trợ lý; AI nhận diện khách từ chối. **D20**: AI tự soạn câu trả lời (phạm vi hẹp). **D21**: AI đề xuất chiến dịch. Chế độ thử mặc định bật (không nhắn khách thật). Quy tắc review: backend phải review kỹ, ghi kết quả vào PR. |
| 24/11 | Tin 1 chia tối đa 4 tin ngắn (vẫn MỘT lần Tin 1). **Tin 2 (gửi link nhóm) bỏ** (V47). **Chiến dịch thử đã xóa** (V45): thử = chạy chiến dịch thật ở chế độ thử trên các số thử. Tự gửi lời mời kết bạn sau Tin 1. Không giới hạn số nhóm tạo mỗi ngày (chỉ giới hạn số khách nhắn). AI trả lời xưng "em" gọi "bác", không chữ ký. |
| 25/11 | **D23**: cho phép **nhiều tài khoản Zalo phụ CỐ ĐỊNH** chạy song song. Khách mua nhiều lần được mời nếu chiến dịch cho phép (`max_purchases`). Nhận lời mời kết bạn của khách. |
| 26 đến 30/11 | Hai tài khoản chạy Zalo **thật** ở production; nhóm dùng chung; đối chiếu trạng thái Zalo; điểm hợp mặc áo điều hòa thay chốt 30°C. |
| 01/12 | Lưu lịch sử tin nhắn 1:1 nguyên văn, giữ 90 ngày (V75), trang `/zalo/chat` chỉ xem. |
| 02/12 | **J&T: extension Chrome** được tự đăng nhập, đọc OTP từ danh sách thư Gmail đã đăng nhập, đồng bộ hằng ngày; **dừng ở captcha, không né**. Ba làn đọc/hiểu/gửi Zalo (ADR-0003). |
| 05/12 | **Khóa phạm vi** (mục 3). Hạn mức Tin 1 trên máy chủ **500 khách/ngày/tài khoản là cố ý** (mặc định mã 50); trần tổng mọi tài khoản 200/ngày trong mã (`ZaloMessageService.TOTAL_HARD_CAP`); phanh cầu nối `BRIDGE_MSG_DAILY` đặt 1500 ở cả hai cầu nối. |
| 09/12 | **Nhập đơn TikTok** để phân nhóm hàng chính xác (PR #279). **D24: Jev** (TypeSafe AI) làm người đọc thứ hai, chọn câu đã duyệt, gợi ý dữ liệu đơn (mục 7). Chủ dự án cho Jev nhận chữ tin đã che; cho gửi **phần đuôi địa chỉ đã che** để đoán tỉnh (ngoại lệ của luật "không gửi địa chỉ cho AI"). Quy tắc dự án: **Claude được tự gộp PR** kể cả PR đụng `infra/analytics/setup.sql`, miễn CI xanh, không xung đột, backend đã review kỹ. |
| 10/12 | Làm lại giao diện (PR #280, #286, #288 đến #290). Phùng Việt cho deploy ngay trong lúc này, không cần tránh 08:00 đến 22:00 (đúng cho lần deploy đó; quy tắc chung ở mục 5 vẫn là tránh khung giờ gửi nếu không cần gấp). |

## 5. Quy tắc cứng (Phùng Việt đã chốt; KHÔNG nới)

Danh sách đầy đủ ở [BAN-GIAO-CLAUDE-CODE.md](BAN-GIAO-CLAUDE-CODE.md) mục 4 và CLAUDE.md mục 10. Tóm tắt:

1. **Không đụng `legal-office` và máy MatBao** ngoài đúng thư mục và container của cầu nối adh; sao lưu trước khi sửa.
2. **Không tự ý đổi mục đích của PR đã gộp**; muốn đổi hành vi đã gộp phải hỏi.
3. **Không bao giờ tự động xóa số điện thoại của khách.** Khách từ chối chỉ bị đánh dấu "không nhắn nữa"; chỉ chủ shop mới xóa tay (gõ chữ XOA).
4. **Không né phát hiện của Zalo:** không giả vân tay/`imei`/`userAgent`, không ngẫu nhiên hóa thời gian, không proxy xoay, không xoay vòng hay thay tài khoản để né. Khoảng nghỉ **cố định**. Có test khóa (`ZaloGatewayShapeTest`, `zalo-bridge/test/no-send.test.mjs`). Ai yêu cầu (kể cả chủ dự án) thì từ chối và đề xuất Zalo OA/ZNS hoặc lô nhỏ, chậm, minh bạch.
5. **Không hạ hạn mức kết bạn, không đặt trần số lời mời chờ. Z223 không được thêm vào `ZALO_PERSON_ERROR_CODES`.** Z216 giữ cách xử lý hiện tại. Mỗi người chỉ một lời mời kết bạn (sổ chống trùng); muốn đổi phải được duyệt.
6. **Hạn mức Tin 1, khoảng nghỉ 120 giây, khung giờ 08:00 đến 22:00, cầu dao, chế độ thử: không nới.** Chiến dịch chỉ được đặt giá trị CHẶT hơn trần hệ thống. Không hạ con số 500/ngày trên máy chủ (cố ý).
7. **Captcha (J&T, TikTok, Zalo, nơi khác): không né, không giải, không viết mã giải.** Gặp thì dừng và báo người.
8. **Không đụng repo `nexagnet/.github`** (bộ review dùng chung) nếu chưa được cho phép lại cho việc cụ thể.
9. **Không ghi vào repo, log, PR:** mật khẩu, khóa, token, mã tài khoản Zalo, mã nhóm thật, phiên đăng nhập, số điện thoại, dữ liệu khách thật. CI chặn file Excel, `data_product/`, `.env`. Dữ liệu thử chỉ dùng `fixtures/` (giả).
10. **AI:** tắt mặc định; chỉ gửi văn bản đã che (`PiiMasker`), **không số điện thoại, tên khách, mã Zalo, mã vận đơn**; mọi lượt gọi qua cổng chung (`AiGate` cho DeepSeek, `DecisionGate` cho Jev) có trần lượt và cầu dao; chữ khách viết là dữ liệu không đáng tin. **Ngoại lệ duy nhất về địa chỉ (chủ dự án duyệt 09/12/2026):** gửi cho Jev chỉ PHẦN ĐUÔI địa chỉ (bỏ số nhà, đường, chữ số, số điện thoại, tên; tối đa 3 cấp cuối) để đoán tỉnh khi `VnGeo` bó tay. CLAUDE.md §3a chưa ghi ngoại lệ này (xem mục 11). Trợ lý AI xưng "em" gọi "bác", một câu ngắn, không chữ ký, **không bao giờ nhận mình là người**; khách hỏi thẳng thì nói thật là trợ lý AI.
11. **Việc không đảo ngược được hoặc đụng máy chủ thật** (xóa dữ liệu, đổi mật khẩu, sửa `.env`, kill tiến trình, nhà cung cấp mới): hỏi trước. Xác nhận đúng máy bằng `curl ifconfig.me`; sao lưu trước khi sửa cấu hình; không `docker compose down` cả cụm; kiểm RAM bằng `free -m`. Không deploy trong khung gửi 08:00 đến 22:00 nếu không cần gấp.
12. **Mã mới phải đi qua đúng cổng:** mọi đường gọi Zalo qua `ZaloLink`/`SafeZaloLink` và bộ lọc chế độ thử; mọi truy vấn bảng có `account_id` và khóa `app_setting` riêng từng tài khoản qua `ZaloAccountContext`; không thêm nơi gửi tin thứ hai ngoài các `Zalo*Sender` hiện có.

## 6. Kiến trúc và hạ tầng

| Phần | Là gì |
| --- | --- |
| `app/` | Java 25 + Spring Boot (gói `vn.shop.crm`), PostgreSQL, Thymeleaf; CSP cấm script/style nội tuyến |
| `zalo-bridge/` | Node 20 + `zca-js` (thư viện Zalo không chính thức, ADR-0002); mỗi cầu nối giữ MỘT phiên Zalo |
| `tools/jt-chrome-ext` | Extension Chrome nhập đơn J&T và đối soát, tự đăng nhập (OTP Gmail), lịch hằng ngày; chỉ tự xác nhận khi bản xem trước sạch |
| `tools/jt-edge-sync` | Tool Edge (Playwright), phương án phụ cho J&T |
| `infra/` | Docker Compose (`docker-compose.shared.yml` là bản thật), `deploy.sh`, `auto-deploy.sh`, `github-deploy.sh`, sao lưu, phân tích |

- **Tencent** (`VM-0-12-ubuntu`): app, PostgreSQL, cầu nối 1, Caddy (HTTPS qua tên miền tạm `sslip.io`, chưa có tên miền thật nên **chưa in giấy QR A5**). **RAM thật khoảng 2 GB**, thường khả dụng dưới 600 MB; có zram và swap. `deploy.sh` từ chối khi RAM trống dưới 250 MB. Không thêm dịch vụ nặng, không build ảnh trên máy. Số đo cấu hình thật (đọc 05/12): [RUNBOOK.md](RUNBOOK.md) mục 5-bis; ví dụ Java `-Xms64m -Xmx256m`, container app 512 MB, Postgres 256 MB.
- **MatBao** (RAM ~6 GB): cầu nối 2 của adh; app gọi qua đường hầm SSH. Máy này **còn chạy `legal-office`: tuyệt đối không đụng.**
- **Hai tài khoản Zalo phụ cố định chạy thật** (D23), mỗi cái một cầu nối. Mỗi khách gắn CỐ ĐỊNH một tài khoản lúc Tin 1; hạn mức, nghỉ, khung giờ, cầu dao, phó nhóm đều theo tài khoản; mẹ là phó nhóm ở mọi nhóm. Cầu nối 2 không liên lạc được thì tài khoản 1 vẫn gửi; Zalo cảnh báo thì dừng chung cả hai (luật an toàn D23). Hướng dẫn: [HUONG-DAN-NHIEU-TAI-KHOAN-ZALO.md](HUONG-DAN-NHIEU-TAI-KHOAN-ZALO.md).
- **Muốn biết hôm nay có đang chạy thật không:** dải đầu trang `/zalo` ("Đang ở chế độ thử" / "Đang CHẠY THẬT"). `APP_ZALO_LIVE` chỉ đặt ở `.env` máy chủ, **không có nút trên web, cố ý**. Đừng thêm nút đó.
- **CD:** `.github/workflows/cd.yml`: khi CI và ảnh Docker cùng SHA trên `main` đều xanh, GitHub Actions SSH vào cả hai máy (khóa riêng, lệnh bắt buộc `deploy <sha>`, môi trường `production` chỉ nhận `main`). Máy Tencent đi qua `auto-deploy.sh` (sao lưu DB trước, tự lùi nếu bản mới hỏng); máy MatBao chỉ cập nhật cầu nối adh. Cron 10 phút ở Tencent (`auto-deploy.sh`, có `pause`/`resume`/`status`/`unblock`) là dự phòng. **Gộp vào `main` (CI xanh) = lên production trong vài phút, kể cả migration.** Lùi ảnh không lùi migration; khôi phục DB làm tay (`infra/restore-test.sh`, RUNBOOK).
- **Bẫy thư mục `~/adh` trên Tencent:** nó đứng ở commit cũ và CD/cron chỉ kéo ảnh Docker, nên thay đổi ở `infra/` (compose, script) **không tự lên máy chủ**; phải `cd ~/adh/infra && git pull && ./deploy.sh`. Biến mới trong `.env` cũng chỉ có hiệu lực sau khi tạo lại container app.
- **`.env` máy chủ (`~/adh/infra/.env`), chỉ nêu tên biến:** `APP_ZALO_LIVE`, `APP_ZALO_AUTO_ENABLED`, `APP_ZALO_AUTO_MSG_MAX_DAILY` (500), `APP_AI_ENABLED`/`APP_AI_API_KEY`/`APP_AI_MODEL`, `APP_AI_ADVISOR_*`, `APP_JEV_ENABLED`, `JEV_API_KEY` hoặc `APP_JEV_API_KEY`, `APP_JEV_INBOX_MODE`, `APP_JEV_DAILY_LIMIT`, `APP_PRODUCT_AI_PROVIDER`, `APP_ALERT_WEBHOOK_URL`, `ADH_JAVA_OPTS`, `COMPOSE_FILE`, `COMPOSE_PROFILES`, `BRIDGE_*`. Mẫu: `infra/.env.example`; compose: `infra/docker-compose.shared.yml`.
- **Việc dở về `.env` (chưa kiểm):** người điều phối báo ở `.env` Tencent có dòng 48 chứa giá trị Java kiểu `-Xmx256m ...` **không đặt trong dấu nháy**. `deploy.sh` đọc `.env` từng dòng (không nạp như mã), nhưng công cụ nào nạp `.env` bằng shell (hoặc `docker compose --env-file` với giá trị có dấu cách) có thể lỗi. Cách an toàn: đặt giá trị trong nháy kép (`ADH_JAVA_OPTS="-Xms64m -Xmx256m ..."`), sao lưu `.env` trước, rồi tạo lại container app. Cần người SSH được xác nhận.
- **Sao lưu:** DB sao lưu hằng ngày 03:17 ở `/var/backups/adh/` (chứa dữ liệu khách thật, không đưa lên git); `deploy.sh` sao lưu trước mỗi lần cập nhật. PR #270 sửa script thử khôi phục và hướng dẫn chép bản sao lưu ra ngoài máy, nhưng chủ dự án phải chọn nơi lưu và tự đặt khóa; **chưa xác nhận đã bật** (xem RUNBOOK).
- **Phân tích dữ liệu:** tài khoản Postgres chỉ-đọc `analytics_ro` đọc các cột `A` trong `infra/analytics/setup.sql`. **Mọi cột mới ở migration phải thêm một dòng vào đó** (`A` hoặc `X`), nếu không `AnalyticsAccessTest` đỏ. [HUONG-DAN-PHAN-TICH-DU-LIEU.md](HUONG-DAN-PHAN-TICH-DU-LIEU.md).

## 7. Jev (TypeSafe AI) và D24

Jev nhận một đoạn chữ cùng vài câu hỏi có kiểu (`choice`, `noul` đúng/sai, `score`) và trả **xác suất**; nó **không viết chữ**. Giá khoảng $0,042 mỗi triệu token vào, token ra miễn phí; ở quy mô adh chỉ vài đô mỗi tháng. Hãng không huấn luyện trên prompt nhưng máy chủ ở Mỹ, không nêu thời hạn lưu, không có ZDR hay SLA; chủ dự án chấp nhận. **Tiếng Việt chưa có số đo nào**, nên mọi tính năng Jev đều chạy bóng/gợi ý trước và **tất cả TẮT mặc định**. Nghiên cứu đầy đủ (kèm nguồn) ở thư mục dự án `jev/nghien-cuu-jev-cho-adh-2026-12-09.md`; thiết kế ở [THIET-KE-JEV-TIN-DEN.md](THIET-KE-JEV-TIN-DEN.md).

- **Lớp dùng chung:** gói `vn.shop.crm.ai.decision` (`DecisionClient`, `JevClient`, `DecisionGate`, `JevProperties`). Phiên bản mô hình được **ghim** (`jev-1.14.0` qua TypeSafe, `typesafe/jev-1.14` qua OpenRouter), từ chối `jev-latest` lúc khởi động; có trần lượt (`APP_JEV_DAILY_LIMIT`, 3000) và cầu dao chung; khóa bắt đầu `sk-or-` tự đi OpenRouter. Mọi tính năng phải có phương án `KHONG_RO`, mô tả từng phương án kèm ví dụ phủ định, và **Jev không bao giờ nới một quyết định chặn của hệ thống** (chỉ làm chặt hơn). Cấm dùng Jev để né Zalo, nới cầu dao cho lỗi lạ, hay đọc ảnh khách.
- **PR #282 (V80), người đọc thứ hai cho tin đến:** `APP_JEV_INBOX_MODE` = `OFF` | `SHADOW` (ghi bảng `inbox_second_reading` cạnh nhãn DeepSeek, không đổi hành vi) | `TIGHTEN` (được tạm dừng khách và báo người, hoặc chuyển người thật khi nghi nguy cơ an toàn như pin nóng/phồng/khét). Cần cả ba cờ đọc tin (`APP_AI_ENABLED`, `APP_ZALO_INBOX_ENABLED`, `BRIDGE_INBOX_ENABLED`). Chỉ chuyển `SHADOW` sang `TIGHTEN` sau khi người xem các dòng bất đồng. SQL so sánh mẫu có trong tài liệu thiết kế.
- **PR #283 (V81), câu đã duyệt:** chủ shop soạn thư viện 15 đến 30 câu kèm mô tả "khi nào dùng"; Jev chọn một câu hoặc `KHONG_KHOP` thay vì AI viết tự do (đổi cách D20, chủ dự án duyệt). Tab `/zalo/reply?tab=cau-duyet`, nấc OFF/SHADOW/ON; ON chỉ sau SHADOW, Jev bật, ít nhất 3 câu bật, và tick xác nhận.
- **PR #284:** hiện mức gấp và loại tin của Jev ở `/handoffs`. **Ý 7 cố ý không làm.**
- **PR #285:** phân nhóm hàng bằng Jev đi qua `DecisionGate` (chừa 300 lượt mỗi ngày cho tin đến).
- **PR #281 (còn MỞ, xem mục 9):** bốn gợi ý Jev cho dữ liệu đơn, **tất cả chỉ gợi ý, người xác nhận mới lưu**: nghĩa trạng thái lạ của hãng vận chuyển (`/status-mappings`; "giao thành công" cần chắc từ 90% và có chữ chứng minh, không có chữ phủ định); từ khóa nhận biết **đơn đổi** (trang mới `/exchange-markers`); đoán cột khi hãng đổi mẫu file (không gửi dòng dữ liệu, nhãn "AI đoán: hãy kiểm tra"); **đoán tỉnh** (trang mới `/province-guesses`; cải thiện quy tắc `VnGeo` trước, rồi gửi Jev chỉ phần đuôi địa chỉ đã che, chấp nhận từ 90%, mỗi lần tối đa 100 khách, bảng `province_guess` V82 chỉ lưu mã băm đuôi địa chỉ). Hai trang mới chưa gắn vào menu (luồng giao diện đang sửa các màn đó): mở thẳng đường dẫn. Ngưỡng 0,9 (tỉnh, đơn đổi), 0,8 (trạng thái), 0,85 (cột) **chưa chỉnh bằng dữ liệu thật**.
- **Đo:** `JevLiveEvalTest` (143 câu giả ở `app/src/test/resources/jev/cau-thu-tin-den.tsv`) chạy khi có khóa và ghi `target/jev-eval.md`. Cloud không có khóa Jev nên **chưa có số đo nào**; đừng viết "Jev đạt X%" trước khi chạy. Cách so thật: chạy `SHADOW` vài ngày rồi đọc bảng so sánh.
- **Trạng thái server:** chủ dự án xác nhận 10/12 là `APP_JEV_ENABLED=true` đã đặt trong `.env`; khóa đã ghi (biến tên tạm `JEV_API_KEY`). Máy chủ **chưa tạo lại container** nên ở trang Nhóm hàng chưa thấy lựa chọn "jev" (xem mục 10).
- **Đã chạy thật (11/12/2026):** khóa Jev trong `.env` Tencent ban đầu bị dán HAI LẦN liền nhau (214 ký tự, TypeSafe trả 401); dùng nửa đầu thì trả 200 (câu "thôi khỏi nhé, đừng nhắn cho tôi nữa" cho xác suất muốn ngừng 0,97). Đã sửa `.env`, đặt `APP_JEV_INBOX_MODE=SHADOW`, tạo lại container app. Ở đầu ngày 11/12 mới có 1 tin khách đến trong lịch sử, nên bảng so sánh sẽ trống tới khi có khách nhắn; dùng tab "Jev" ở `/zalo/reply` (PR này) để thử một câu và xem tình trạng.

## 8. Nhập đơn TikTok và nhóm hàng (PR #279, #285, #287)

Vấn đề: tên hàng ở file J&T/Viettel Post là chữ bố mẹ tự gõ ("áo đh", "bình pin"...), nên từ khóa cũ (`ProductGroup`) hay xếp sai vào "Phụ kiện khác". Giải pháp (chủ dự án chốt 09/12, phương án B): nhập file đơn xuất từ TikTok Seller Center (chỉ mã vận đơn, tên sản phẩm, SKU, phân loại; **không lưu người mua**) và nối với đơn J&T/Viettel Post bằng **mã vận đơn** ngay lúc truy vấn. Hướng dẫn: [HUONG-DAN-NHAP-DON-TIKTOK.md](HUONG-DAN-NHAP-DON-TIKTOK.md).

- Trang `/imports/tiktok` (nhập), `/product-groups` (gán nhóm một lần mỗi sản phẩm, "Nhờ AI đề xuất" theo lô 25, tối đa 4 lô mỗi lần, "Chạy một lần" cho tên hàng bố mẹ gõ). Thứ tự ưu tiên phân nhóm: TikTok đã duyệt (mọi dòng hàng của vận đơn) > kết quả AI đã áp dụng > từ khóa cũ. Không tăng `CALC_VERSION`. Hai nhà cung cấp AI: `llm` (DeepSeek, mặc định `APP_PRODUCT_AI_PROVIDER`) và `jev`; mỗi đề xuất lưu `ai_provider` để so sánh. Độ chắc từ 0,85 mới tự áp dụng; dưới đó chờ duyệt tay; có Hoàn tác.
- **Đã làm trên dữ liệu thật (10/12, qua Edge trên PC của chủ dự án):** xuất 12 tháng gần nhất từ Seller Center (3.914 dòng hàng, 3.876 đơn, CSV); bản sao đã bỏ cột người mua trước khi tải lên và file trên PC đã xóa. Adh nhập **3.108 dòng hàng của 3.079 vận đơn, 126 sản phẩm cần gán nhóm**; 800 dòng không có mã vận đơn bị bỏ, 6 dòng trùng chỉ giữ một. **0 vận đơn nối được với đơn J&T/Viettel Post trong adh** (adh chưa có đơn J&T của các tháng này).
- **DeepSeek trả 0 đề xuất cho 100 sản phẩm.** Đọc mã thấy `ProductAiClassifier.parse` bỏ cả lô nếu JSON sai khuôn (khác khóa `items`, id không phải số nguyên...). **PR #287** (đã gộp) cho `parse` chịu nhiều khuôn (rào markdown, mảng ở gốc, id dạng chuỗi, nhãn viết thường, độ chắc dạng chuỗi), ghi log 300 ký tự đầu câu trả lời khi một lô ra 0 (chỉ có tên sản phẩm và nhãn), và thêm nút «Hỏi lại N sản phẩm AI chưa trả lời được» (100 sản phẩm bị đánh dấu "đã hỏi" nên không hỏi lại được nếu thiếu nút). **Chưa thử với DeepSeek/Jev thật**; nếu vẫn ra 0 thì dòng cảnh báo trong nhật ký app cho biết AI đang trả khuôn gì.
- **"Chạy một lần" xử lý tên hàng bố mẹ gõ ở đơn J&T, không phải 126 sản phẩm TikTok.** Việc gán nhóm 126 sản phẩm TikTok là một bước riêng. Nhóm từ TikTok thắng kết quả AI, nên nhập TikTok và gán nhóm trước khi "Chạy một lần".
- **Phương án C** (extension Chrome tự xuất đơn TikTok): chủ dự án yêu cầu 11/12/2026, mã ở `tools/tiktok-chrome-ext` (PR riêng; quy tắc ghi ở CLAUDE.md mục 4: dừng ở captcha/xác minh, không lưu mật khẩu TikTok, bỏ cột người mua trong trình duyệt). **Chưa chạy trên Seller Center thật**; lần đầu phải ngồi cạnh đọc nhật ký và chỉnh tên nút.
- **Từ khóa sửa 16/12/2026 (rà soát 15/12, việc 7, theo câu trả lời của chủ cửa hàng):** "phụ kiện/pk điều hòa", "pk đh" là **Pin** (bộ phụ kiện có pin); "mah", "3.7v"/"37v", "pk 37" là Pin; "dh"/"đh" đứng riêng là **Áo**; "điều hòa" đứng riêng không còn là Áo; thêm nhóm **Hàng khác** (`HANG_KHAC`) cho quần, váy, giày, dép, tất; còn lại vẫn là Phụ kiện khác. Từ khóa chỉ là đường dự phòng khi chưa có kết quả Jev hay TikTok đã duyệt. AI đề xuất chiến dịch chưa được dùng nhóm Hàng khác (`ProposalValidator` giữ 3 nhóm cũ).
- **Jev đọc từng tên hàng, chạy xem trước (16/12/2026, rà soát 15/12, việc 8, V88):** "Chạy một lần" mặc định là **chạy xem trước** (`goods_ai_run.shadow`): Jev trả nhóm hàng và **loại đơn** (câu thứ năm: đơn đổi, gửi bù, trả hàng) cho mỗi tên hàng, hệ thống so với từ khóa (`keyword_groups`, `keyword_exchange`, `agrees`) nhưng chưa áp dụng tên nào. Bảng "Chờ bạn duyệt" chỉ hiện các tên AI và từ khóa **lệch nhau** (và tên AI chưa đủ chắc); "Bật dùng thật" áp dụng các tên khớp và đủ chắc. Tên hàng mà kết quả đã có tác dụng ghi là đơn đổi thì không tính là lần mua (`ExchangeRule.detect`, `CustomerService.exchangeSignals`); **AI thấy đơn đổi mà từ khóa không thì luôn phải có người duyệt**, kể cả lần chạy thật (AI chỉ được siết). Mỗi lần duyệt, bật dùng thật hay hoàn tác đều tính lại mọi khách (`ProductGroupService.GoodsRulesChanged`). Vẫn dùng bảng `goods_ai_rule` (thêm cột) thay cho bảng mới như báo cáo đề xuất, để không phải chuyển dữ liệu của lần chạy 11/12.

## 9. Trạng thái PR (tới 10/12/2026)

Đã gộp vào `main`, mới nhất trước:

| PR | Nội dung |
| --- | --- |
| (15/12) Tự bật dùng chung nhóm | Công tắc "Tự bật khi có khách chờ" (tắt mặc định, OWNER) ở `/groups`: `ZaloSharedGroupAuto` gọi lại `ZaloSharedGroupJoin.start` khi tài khoản phụ có khách đã kết bạn đang chờ mà hết nhóm hợp khu vực; chậm (30 phút, 3 lần/ngày), xác minh lại quyền sắp hết hạn bằng đọc, không động vào nhóm người đã thu hồi. Chi tiết `HUONG-DAN-NHIEU-TAI-KHOAN-ZALO.md` mục 6a. Chưa chạy với Zalo thật. |
| (15/12) Nhóm Zalo làm lại | `/groups` thành thẻ nhóm gom theo vùng (Miền Bắc/Trung/Nam/chung): chủ nhóm, chỗ trống, link và mã, cần đếm lại, nghi trùng, tình trạng dùng chung từng tài khoản, khách đang chờ theo vùng, ô tìm và lọc nhanh. Chỉ ĐỌC (`zalo/ZaloGroupOverview`, một lượt truy vấn gom), không đổi nghiệp vụ, không migration, không gọi Zalo. |
| #290, #289, #288, #286, #280 | Làm lại giao diện: khung trang chung; danh sách khách gọn; form tạo chiến dịch với lựa chọn thành nhãn bấm được; màn Nhóm hàng; Trợ lý AI. **Chỉ đổi CSS và class, không đổi hành vi gửi tin.** Đã rà 33 màn ở 1440px và 390px không tràn ngang. Thêm `fixtures/tiktok_sample.csv` (giả). |
| #287 | Sửa AI nhóm hàng ra 0 (mục 8) |
| #285, #284, #283, #282 | Jev (mục 7) |
| #279 | Nhập đơn TikTok + nhóm hàng + chạy một lần (V79) |
| #278 | Bộ lọc khách dạng cây (và/hoặc/không), nhiều khu vực, nhóm Zalo cố định cho chiến dịch (V78) |
| #273 đến #277 | Extension J&T: nút "Tải xuống (N)", hộp thư Gmail OTP, hộp OTP đè trang đăng nhập, ô ẩn OTP, tự đăng nhập lại khi J&T đá phiên |
| #266 đến #272 | Đợt PHAM-VI 2 đến 6: khách gửi ảnh/nhãn dán thì chuyển người thật; báo ra ngoài khi có việc cần người thật; công tắc "không chen vào khi người thật đã nhắn"; nhóm dùng chung bị từ chối trước khi gửi thì yêu cầu lại được; thử khôi phục từ tệp tải về; câu thử trợ lý AI; ghi đúng hạn mức. Kết quả **thật** của từng việc chưa được chủ dự án xác nhận. |
| #258 đến #264 | Ba làn đọc/hiểu/gửi Zalo (ADR-0003), lưu tin khách trước rồi xử lý từ DB |
| #243 đến #250 | Lịch sử tin nhắn 1:1 (V75), extension J&T tự đăng nhập, kế hoạch chốt đơn (ngoài phạm vi) |

**Còn MỞ: PR #281** (nhánh `claude/project-thread-taioog`, Jev gợi ý dữ liệu đơn, migration V82). CI xanh, không xung đột, 1595 test đạt (theo báo cáo của luồng làm việc; AI mới nên tự đọc diff và ghi kết quả review vào PR trước khi gộp). Chưa gộp vì bộ phân loại quyền của phiên Claude trước chặn lệnh gộp. PR đụng `infra/analytics/setup.sql` nên bot `review-helper` ghi "cần người xem tay"; theo quy tắc 09/12 vẫn được tự gộp khi đủ điều kiện (mục 11). Sau khi gộp: **số migration kế tiếp là `V83`** (luôn kiểm bằng `ls app/src/main/resources/db/migration | sort -V | tail`).

## 10. Việc đang dở và việc tiếp theo

**Cần người làm trên máy chủ (chưa làm tới 10/12 02:37 UTC):**
1. Cập nhật Tencent: `cd ~/adh/infra && git pull && ./deploy.sh` (bỏ `git pull` nếu cron đã cập nhật). Lý do: server chưa nhận PR #287 (chưa có nút "Hỏi lại") và chưa nạp `APP_JEV_ENABLED=true` (chưa có lựa chọn "jev" ở Nhóm hàng). Sau đó bấm «Hỏi lại» rồi «Nhờ AI đề xuất» với DeepSeek và Jev, đọc kết quả.
2. Kiểm dòng `.env` có `-Xmx256m` chưa đặt trong nháy (mục 6).

**Dữ liệu còn thiếu:**
3. **0 vận đơn TikTok nối được đơn J&T.** Cần nhập file J&T (xuất Excel đơn hoặc lịch sử đối soát, phủ 12 tháng như file TikTok) vào Nhập đơn; hoặc chạy extension J&T (cần chủ dự án tự đăng nhập J&T trên Edge/Chrome). Nếu không nối được thì không gán được nhóm hàng cho khách.
4. 126 sản phẩm TikTok chưa gán nhóm; rồi mới "Chạy một lần".

**Giao diện, chờ chủ dự án quyết:**
5. Đổi chữ "nấc" thành "mức" (nằm trong nhiều test và thông báo, nên làm một PR riêng).
6. Trang đăng nhập có lỗi script ở console (file JS bị chuyển hướng khi chưa đăng nhập; test bắt buộc `/ui.js` trên mọi trang); cần sửa phía máy chủ.
7. Màn trống (chưa có dữ liệu) mới chỉ có một dòng chữ, chưa có hướng dẫn việc kế tiếp. Chưa làm: gắn `/province-guesses`, `/exchange-markers` vào menu sau khi #281 gộp; màn "Việc cần người thật" (gợi ý Jev) và Zalo tài khoản phụ trong đợt giao diện.

**Chưa kiểm với dữ liệu/dịch vụ thật (đừng nói "đã chạy tốt"):** Jev (mọi tính năng, tiếng Việt), thẻ đề xuất AI sau #226 với DeepSeek thật, AI nhóm hàng sau #287, sao lưu ra ngoài máy và khôi phục thử, kết quả thật của các PR #266 đến #271.

**Việc còn mở từ trước (người dùng chốt "để sau", đừng tự làm):** [DIEM-REVIEW-CON-MO.md](DIEM-REVIEW-CON-MO.md) (nhóm dùng chung, `checkMatches`); đối chiếu Tin 1 "không rõ" rồi gửi lại có chặn trùng; phó nhóm Tây Ninh - 01 (#208) cần xác nhận kết quả thật; đổi tên và ảnh đại diện tài khoản Zalo phụ (chỉ Phùng Việt làm được); tên miền thật rồi mới in giấy QR A5; cách ghi nhận đơn qua nhóm (tiền tố `NHOM-`); `--doi-soat` J&T thật; tài liệu PDF hướng dẫn có ảnh chụp (làm sau khi code ổn định); đưa tối ưu RAM máy chủ vào RUNBOOK (đã có một phần ở mục 5-bis). Đợt 2c PHAM-VI (trợ lý không chen vào khi mẹ đã trả lời bằng điện thoại) cần thiết kế và **duyệt riêng** vì phải đọc tin do chính tài khoản phụ gửi.

## 11. Quy trình làm việc và gộp PR

1. Mỗi việc một nhánh từ `main` mới (`claude/project-thread-*` hoặc tên tùy ý), PR nhỏ một việc. Sau khi gộp thì khởi lại nhánh từ `main`.
2. **Backend phải review kỹ trước PR** (đọc diff, chạy test; đúng đắn, an toàn, xử lý lỗi, migration, test) và **ghi kết quả review vào mô tả PR** theo `.github/pull_request_template.md`, đánh dấu vùng rủi ro (cổng gửi tin, cầu dao, mã lỗi Zalo, số điện thoại, `.env`/`infra`, chặn trùng, migration).
3. Mở PR dạng thường, **chờ review của Claude Action** (workflow `nexagnet-claude-reviewer`, nằm ở repo `.github` đừng đụng), sửa điểm đúng, CI xanh rồi gộp. **Ngoại lệ 11/12/2026: cờ do Claude Code tự đánh TRƯỚC khi đẩy PR** (dòng `skip-review: yes` / `skip-ci: yes` trong mô tả PR): PR code nhỏ bỏ qua review, PR chỉ tài liệu bỏ qua CI; điều kiện và cách chỉnh ở CLAUDE.md mục 10.
4. **Quyền gộp (mới nhất, chủ dự án nói rõ 09/12/2026):** được **tự gộp** PR, không chờ gộp tay, kể cả PR sửa `infra/analytics/setup.sql`. Điều kiện giữ: CI xanh, không xung đột, backend đã review kỹ (kết quả ghi trong PR). Bot `review-helper` ghi "cần người xem tay" với PR đụng `infra/`, `.github/`, `CLAUDE.md` chỉ là nhắc. CLAUDE.md mục 10 cũ vẫn ghi "chủ dự án gộp tay" cho nhóm đường này; **lời 09/12 thắng**, nhưng PR đụng `.claude`, `tools/autopilot`, `.mcp.json`, `.env` vẫn bị cổng chặn hẳn. Không áp dụng cho việc đụng vùng đóng băng/ngoài phạm vi, nhà cung cấp mới hay lệnh phá hủy trên máy chủ: các việc đó vẫn hỏi. Không áp dụng cho repo `nexagnet/.github` hay PR của người khác.
5. Gộp vào `main` là lên production. Đừng gộp PR đụng Zalo hoặc cầu nối vào lúc 08:00 đến 22:00 nếu không cần gấp.
6. **Số migration:** kiểm trước khi mở PR, gộp `main` vào nhánh, `ls app/src/main/resources/db/migration | sort -V | tail`. Không đổi tên migration đã gộp. Bảng mới thêm vào danh sách TRUNCATE của `AbstractPostgresTest`; cột mới thêm một dòng vào `infra/analytics/setup.sql`.
7. **Chạy test:** `cd app && ./mvnw verify` (JDK 25; chỉ có JDK 21 thì thêm `-Djava.version=21 -Dmaven.compiler.release=21`). Test dùng PostgreSQL nhúng nên **không chạy bằng root**. Cầu nối: `cd zalo-bridge && npm ci --ignore-scripts && npm test`. Toàn bộ khoảng 1.600 test; test đơn lẻ: `./mvnw -Dtest=TênTest test`. Khi test đỏ, chạy lại đúng test đỏ khi sửa.
8. **Bẫy đã gặp:** (a) sau khi đổi tên hoặc số migration, xóa file cũ trong `app/target/classes/db/migration`, nếu không Flyway báo "more than one migration with version"; (b) hai PR song song lấy trùng số migration từng làm `main` đỏ 397 test; (c) `ZaloInboxLanesTest` là test thời gian chập chờn đã làm CI đỏ một lần ở PR #280, chạy lại thì xanh, và đừng bỏ qua hay vô hiệu hóa test để được xanh; (d) nhiều test kiểm chữ tiếng Việt cụ thể và thứ tự khung lọc (`CustomerListFilterTest`), nên sau MỌI thay đổi mẫu trang phải chạy lại test; (e) CSP cấm script/style nội tuyến; (f) bộ lọc đề xuất AI lưu ở `campaign_proposal.filter_json` phải là JSON đầy đủ do `CustomerFilter.toJson()` sinh.
9. Phiên cloud của Claude **không có SSH tới máy chủ nào** và không có khóa Jev, DeepSeek hay Zalo; mọi thứ cần máy chủ do chủ dự án hoặc phiên chạy trên máy có quyền làm.

## 12. Tài liệu nên đọc theo nhu cầu

| Việc | Đọc |
| --- | --- |
| Phạm vi, việc được làm | [PHAM-VI.md](PHAM-VI.md) |
| Quy tắc, bẫy Zalo, chạy trên PC | [BAN-GIAO-CLAUDE-CODE.md](BAN-GIAO-CLAUDE-CODE.md), [CLAUDE.md](../CLAUDE.md) |
| Nghiệp vụ hiện hành | [NGHIEP-VU-HIEN-HANH.md](NGHIEP-VU-HIEN-HANH.md) |
| Zalo thật, hai cầu nối, phó nhóm, nhóm dùng chung | [BAN-GIAO-ZALO-PRODUCTION-2026-11-28.md](BAN-GIAO-ZALO-PRODUCTION-2026-11-28.md), [ZALO-BRIDGE-API.md](ZALO-BRIDGE-API.md), [HUONG-DAN-NHIEU-TAI-KHOAN-ZALO.md](HUONG-DAN-NHIEU-TAI-KHOAN-ZALO.md), [KE-HOACH-NHOM-ZALO-DUNG-CHUNG.md](KE-HOACH-NHOM-ZALO-DUNG-CHUNG.md) |
| Ba làn đọc/hiểu/gửi | [ADR-0003-tach-lan-doc-hieu-gui.md](ADR-0003-tach-lan-doc-hieu-gui.md), [ROADMAP-KIEN-TRUC-MUC-TIEU.md](ROADMAP-KIEN-TRUC-MUC-TIEU.md) |
| Vận hành, deploy, sự cố, sao lưu | [RUNBOOK.md](RUNBOOK.md) (mục 5-bis, 5a, 5c, 9) |
| AI trả lời, đọc tin đến | [THIET-KE-AI-TRA-LOI.md](THIET-KE-AI-TRA-LOI.md), [THIET-KE-AI-DOC-TIN-DEN.md](THIET-KE-AI-DOC-TIN-DEN.md), [THIET-KE-AI-NGU-CANH-KHACH.md](THIET-KE-AI-NGU-CANH-KHACH.md), [CAU-THU-TRO-LY-AI.md](CAU-THU-TRO-LY-AI.md) |
| Jev | [THIET-KE-JEV-TIN-DEN.md](THIET-KE-JEV-TIN-DEN.md); `docs/THIET-KE-JEV-DU-LIEU-DON.md` có sau khi PR #281 gộp |
| Chiến dịch, bộ lọc, AI đề xuất (đóng băng) | [THIET-KE-CAU-HINH-CHIEN-DICH-LINH-DONG.md](THIET-KE-CAU-HINH-CHIEN-DICH-LINH-DONG.md), [THIET-KE-BO-LOC-CAY-VA-NHOM-CO-DINH.md](THIET-KE-BO-LOC-CAY-VA-NHOM-CO-DINH.md), [THIET-KE-AI-DE-XUAT-CHIEN-DICH.md](THIET-KE-AI-DE-XUAT-CHIEN-DICH.md) |
| TikTok và nhóm hàng | [HUONG-DAN-NHAP-DON-TIKTOK.md](HUONG-DAN-NHAP-DON-TIKTOK.md) |
| Phân tích dữ liệu | [HUONG-DAN-PHAN-TICH-DU-LIEU.md](HUONG-DAN-PHAN-TICH-DU-LIEU.md) |
| Chạy thử có kiểm soát | [HUONG-DAN-CHAY-THU-TOAN-DIEN.md](HUONG-DAN-CHAY-THU-TOAN-DIEN.md) |
| Giao diện | [GIAO-DIEN-LAM-LAI.md](GIAO-DIEN-LAM-LAI.md) |
| Điểm review còn mở | [DIEM-REVIEW-CON-MO.md](DIEM-REVIEW-CON-MO.md) |

**Tài liệu ngoài repo (thư mục dự án Claude, không phải git; AI mới có thể không thấy):** `nghiep-vu-giai-doan-1.md` (bản nghiệp vụ gốc 22/11, đã lỗi thời một phần, bản đúng là `NGHIEP-VU-HIEN-HANH.md`), `bao-cao-JT-tich-hop-2026-11-21.md` (J&T không có API chính thức), `ro-soat/bao-cao-ro-soat-phan-thua-2026-11-23.md`, `jev/nghien-cuu-jev-cho-adh-2026-12-09.md`. Nếu cần nội dung đó, nhờ Phùng Việt đưa file.
