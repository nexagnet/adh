# Phạm vi repo `adh` (khóa ngày 05/12/2026)

Chủ dự án chốt ngày 05/12/2026:

> Phạm vi chỉ có **mời khách vào nhóm** và **trả lời tin nhắn riêng của khách lúc mời**. Không làm tự tạo đơn J&T ở repo này.

Việc ưu tiên trong khoảng 3 tháng: phần mời nhóm Zalo **chạy ổn**. Người dùng trong 6 tháng: chủ dự án và mẹ. Chưa cần kênh mới.

Khi tài liệu khác (kể cả `CLAUDE.md`, ADR, lộ trình) mâu thuẫn với file này về **việc được làm**, file này thắng. Quy tắc an toàn trong `CLAUDE.md` vẫn giữ nguyên.

## 1. Trong phạm vi

| Việc | Gồm |
|---|---|
| Lấy danh sách khách | Nhập file J&T và Viettel Post, extension nhập đơn J&T, số lần mua, khu vực. Nhóm hàng chính xác bằng file đơn TikTok nhập tay (chỉ mã vận đơn, tên sản phẩm, SKU; chủ dự án duyệt 09/12/2026, xem `HUONG-DAN-NHAP-DON-TIKTOK.md`) |
| Chọn khách và mời | Chiến dịch, bộ lọc, đồng ý và từ chối liên hệ, Tin 1, lời mời và nhận kết bạn |
| Vào nhóm | Thêm vào nhóm, tạo nhóm theo khu vực, phó nhóm, nhóm dùng chung |
| Tin riêng lúc mời | Đọc và lưu tin, nhận ra khách từ chối, trả lời về nhóm và ưu đãi, còn lại chuyển người thật |
| An toàn và vận hành | Hạn mức, cầu dao, chế độ thử, cảnh báo, hai tài khoản phụ, triển khai, sao lưu |

## 2. Đóng băng: giữ nguyên, chỉ sửa lỗi

Mã đã có nhưng không phát triển thêm. Muốn **gỡ** hay đổi hành vi phải được chủ dự án duyệt riêng.

- AI đề xuất chiến dịch (`/advisor`), bản đồ và thời tiết.
- Bảng hiệu quả (`/performance`), nhập đối soát, phân tích dữ liệu.
- Tin nhắc lần 2 và 3, khách từng từ chối quay lại, việc bảo hành và khiếu nại.
- Gói `bot` (trợ lý trong nhóm, chưa nối kênh thật) và đường gửi cũ trong gói `send`.

## 3. Ngoài phạm vi

- Chốt đơn, đơn bán, danh mục hàng, bảng giá, tồn kho, thanh toán.
- Tự tạo, hủy, in đơn bằng API J&T.
- Đọc hoặc trả lời tin trong nhóm Zalo.
- Zalo OA, Facebook, TikTok, chat trên web.
- Tài khoản nhân viên, phân quyền, nhiều shop.
- Tài khoản Zalo phụ thứ ba trở đi.
- RabbitMQ, Redis, Python, LangGraph, Chatwoot, API cho AI agent (trừ API chỉ đọc số tổng ở ghi chú 23/12/2026, mục 6).

Hình "kiến trúc mục tiêu" (cổng kênh, hàng đợi, lõi nghiệp vụ, AI agent) là ý tưởng dài hạn, **không phải việc của repo này lúc này**.

## 4. Kế hoạch làm xong phạm vi (chủ dự án duyệt ngày 05/12/2026)

Coi là xong khi:

1. Mọi tin của khách đã được mời, kể cả ảnh hay nhãn dán, đều được trả lời, chuyển người thật hoặc ghi là không cần đáp.
2. Có việc cần người thật thì mẹ nhận được báo trong 5 phút.
3. 95% tin được lưu trong 5 giây, đo ít nhất 3 ngày.
4. Một cầu nối hỏng không làm tài khoản kia đứng (**đã đạt**: kiểm lại ngày 05/12, có test `offlineSecondBridgeDoesNotBlockNewCustomerOnFirstBridge`).
5. Đã phục hồi thử thành công từ bản sao lưu nằm ngoài máy chủ.
6. Tài liệu khớp với mã.

| Đợt | Việc | Cần duyệt hoặc cần người |
|---|---|---|
| 0 | Đưa file phạm vi và phần dọn tài liệu lỗi thời vào `main` | Chủ dự án gộp tay (sửa `CLAUDE.md`) |
| 1 | Biết thực trạng: quyền thêm khách vào nhóm dùng chung (ghi chú 28/11: hết hạn khoảng 21:29 ngày 04/12), dòng `đếm tin đến:` ở hai cầu nối (PR #264), độ trễ lưu tin (`ROADMAP-KIEN-TRUC-MUC-TIEU.md`, PR-1), công tắc đang bật | Cần đọc trên máy chủ |
| 2a | Khách gửi ảnh, nhãn dán, ghi âm: tạo việc cho mẹ, không tải tệp về (nay cầu nối bỏ qua, chỉ đếm) | **Duyệt riêng:** `no-send.test.mjs` đang khóa bộ lọc này |
| 2b | Báo cho mẹ khi có việc cần người thật, không kèm dữ liệu khách (theo mẫu `WebhookHealthNotifier`) | Mẹ cài ứng dụng nhận báo |
| 3 | **Bỏ, không cần làm.** Kế hoạch ghi nhầm: cầu nối không liên lạc được trả trạng thái `UNREACHABLE` và tài khoản kia vẫn gửi. Zalo cảnh báo vẫn dừng cả hai như cũ (luật an toàn D23) | Không |
| 4 | Ba điểm nhóm dùng chung trong `DIEM-REVIEW-CON-MO.md`; xác minh mẹ là phó nhóm và việc tự thêm ở cả hai tài khoản | Thao tác trên trang `/zalo` |
| 2c | Trợ lý AI không chen vào khi mẹ đã trả lời | **Duyệt riêng:** phải đọc tin do chính tài khoản phụ gửi; thiết kế trước |
| 5 | Sao lưu ra ngoài máy chủ, phục hồi thử, ghi cấu hình thật của máy vào `RUNBOOK.md` | Chủ dự án chọn nơi lưu và tự đặt khóa |
| 6 | Thử AI với câu tiếng Việt giả, xem giao diện trên điện thoại, cập nhật tài liệu, hướng dẫn PDF có ảnh | Chủ dự án xem và xác nhận |

Thứ tự: 0, 1, 2a, 2b, 4, 2c, 5, 6; đợt 5 làm song song được. Ngày 05/12 chủ dự án dặn "tự làm đến hết phạm vi repo, không cần hỏi tôi những câu hỏi nhỏ". Câu đó cho phép viết mã và mở PR, nhưng **không thay cho mục "Duyệt riêng"**: đợt 2a và 2c mở rộng việc đọc tin Zalo, chỉ gộp sau khi chủ dự án đồng ý ở từng PR. PR đụng `infra/`, `.github/` hay `CLAUDE.md` vẫn gộp tay. Mỗi việc một PR nhỏ có test, gộp sau 22:00, không nới hạn mức, khoảng nghỉ, khung giờ hay cầu dao.

Giả định của đợt 2: mẹ trả lời khách bằng điện thoại đăng nhập tài khoản phụ và nhận báo qua một ứng dụng thông báo miễn phí. Khác thì sửa đợt này trước khi làm.

Việc chỉ chủ dự án làm được: đổi tên và ảnh tài khoản Zalo phụ; có tên miền thật rồi mới in giấy A5.

## 5. Đổi phạm vi

Thêm việc ở mục 2 hoặc 3 thì sửa file này trước, ghi ngày và câu chốt của chủ dự án, rồi mới viết mã.

## 6. Ghi chú bổ sung

- **09/12/2026, Jev (TypeSafe AI) làm người đọc thứ hai cho tin đến** (D24, `docs/THIET-KE-JEV-TIN-DEN.md`): nằm trong "đọc và lưu tin, nhận ra khách từ chối, chuyển người thật". Chủ dự án đồng ý gửi chữ tin đã che sang Jev. Mặc định tắt, chỉ được làm chặt hơn, không đổi phạm vi.
- **09/12/2026, nhập đơn TikTok để phân nhóm hàng** (`docs/HUONG-DAN-NHAP-DON-TIKTOK.md`): nằm trong "Lấy danh sách khách" ở mục 1 (chỉ mã vận đơn, tên sản phẩm, SKU, phân loại; không lưu người mua). Phương án C (extension Chrome xuất đơn TikTok) chưa làm, cần chủ dự án duyệt riêng.
- **09/12/2026, Jev gợi ý dữ liệu đơn** (trạng thái lạ, đơn đổi, cột file, đoán tỉnh; PR #281, `docs/THIET-KE-JEV-DU-LIEU-DON.md`): chỉ gợi ý, người xác nhận mới lưu; phục vụ nhập đơn nên thuộc "Lấy danh sách khách". Chủ dự án duyệt gửi cho Jev phần đuôi địa chỉ đã che để đoán tỉnh.
- **10/12/2026, bàn giao cho AI coding khác:** toàn bộ ngữ cảnh gom ở `docs/BAN-GIAO-AI-KHAC.md`; phạm vi không đổi.
- **18/12/2026, danh sách khách và sản phẩm gian hàng TikTok** (chủ dự án yêu cầu: "nhập thêm danh sách khách hàng bên TikTok, không có số điện thoại thì dùng ID TikTok; khách này không dùng mời Zalo mà phục vụ việc khác" và "làm giao diện sản phẩm trên gian hàng TikTok"). **Đổi một phần quyết định 16/12** (khi đó file TikTok bị gỡ khỏi việc tạo khách): nay lưu khách TikTok ở bảng **riêng** `tiktok_buyer`, tùy chọn (người dùng phải tick ở bước chọn cột), nằm trong "Lấy danh sách khách" nhưng **không bao giờ** vào mời, chiến dịch hay tin Zalo; không nối với khách J&T/Viettel Post dù trùng số (test `TikTokBuyerIsolationTest` quét mã nguồn để khóa). Chỉ lưu ID TikTok, số điện thoại khi file có số đầy đủ, mã đơn, mã vận đơn, giờ đặt; không lưu tên, địa chỉ, lời nhắn. Màn `/tiktok/products` (sản phẩm gian hàng, chỉ xem, từ danh mục file đơn) và `/tiktok/buyers`. Việc dùng khách TikTok cho mục đích khác (chưa nêu) là việc mới, cần ghi lại ở đây trước khi làm. Extension Chrome TikTok vẫn bỏ hết cột người mua (chưa đổi).
- **20/12/2026, kiến trúc mới (chủ dự án chốt):** "Chốt làm như tài liệu kiến trúc, nhưng chưa viết lại ứng dụng lõi sang Go, vẫn đúng Java." Phần mới (hộp thư chung nhiều kênh, nghiệp vụ hàng, vành đai Cloudflare, Postgres dùng chung nhiều dự án) làm ở **repo riêng viết bằng Java**, không làm trong repo này. Phạm vi mục 1 đến 3 của repo `adh` **không đổi**. Ngày 23/12/2026 chủ dự án duyệt thêm: bộ nối chuyển cả tin **chữ do chính tài khoản gửi** cho khách đã mời (kể cả gõ trên điện thoại) sang hộp thư, chỉ đọc. Repo `adh` chỉ được thêm hai việc: đẩy bản sao tin đến cho hộp thư mới qua hợp đồng bộ nối, và sao lưu ra ngoài máy chủ (đã nằm ở đợt 5). Tài khoản Zalo phụ thứ ba trở đi, đọc ảnh và nhãn dán vẫn cần chủ dự án duyệt riêng từng việc. Mỗi tài khoản Zalo, tại mỗi thời điểm, chỉ một hệ thống giữ quyền gửi (cờ nằm ở bộ nối).
- **23/12/2026, API chỉ đọc số tổng cho trợ lý Claude trên PC của chủ dự án.** Câu hỏi đã gửi: "Bạn có đồng ý cho số tổng, không có tên hay số điện thoại khách, đi qua Claude không?"; chủ dự án trả lời: "đồng ý". Đây là việc thứ ba repo `adh` được thêm, ngoài hai việc ở ghi chú 20/12. Giới hạn: chỉ GET, token riêng thu hồi được (không dùng tài khoản `admin`), tắt mặc định; chỉ trả số đếm và trạng thái hệ thống, ẩn nhóm dưới 10 khách; **không bao giờ** trả số điện thoại, tên, địa chỉ, mã Zalo, mã vận đơn, nội dung tin hay token; không ghi, không gửi tin, không đổi cấu hình. Chỉ chủ dự án dùng. Nối API TikTok Shop, J&T và sổ lãi lỗ **không** nằm trong ghi chú này. Đề xuất chi tiết: https://claude.ai/artifact/8uCSKAwvgsFnZoh2wqsQJg.
- **23/12/2026, mã đồng bộ tin cũ từ điện thoại sang hộp thư chung (có mã, TẮT, không dùng).** Chủ dự án yêu cầu "làm đồng bộ từ điện thoại" và chọn lấy tin chữ cả hai chiều; cùng ngày đổi lại "đồng bộ qua adh thôi", nên tin cũ của cả Zalo 1 và Zalo 2 được chép từ adh. Giới hạn của mã: chỉ đọc, tắt mặc định (`BRIDGE_PHONE_SYNC_ENABLED`), chỉ tin chữ trong 90 ngày của người đã được mời, dừng khi Zalo từ chối và không tự thử lại, không proxy, không giả thiết bị; tệp wasm của Zalo không nằm trong repo. **Muốn bật phải hỏi lại chủ dự án**, và chỉ thử ở bộ nối 2 trước.
- **23/12/2026, bộ tên hàng mẫu và chấm điểm AI** (trang Nhóm hàng). Theo bước 5 "Hàng" của tài liệu kiến trúc chủ dự án chốt 20/12; chủ dự án dặn 23/12 "tự theo dõi hoàn thành nốt", Claude chọn làm trong `adh` vì phần nhóm hàng đã nằm ở đây (đổi lại được). Thuộc "Lấy danh sách khách" ở mục 1: chỉ kiểm chất lượng việc xếp nhóm hàng, **không** thêm danh mục bán hàng, giá hay tồn kho (vẫn ngoài phạm vi, mục 3).
