# ADR-0003: Tách việc đọc, hiểu và gửi Zalo thành ba làn trong cùng một ứng dụng

Ngày: 02/12/2026. Trạng thái: **đã chấp nhận, chưa code.** Người quyết: Phùng Việt (duyệt 02/12/2026); Claude đề xuất. Căn cứ chi tiết: `docs/DE-XUAT-TAI-CAU-TRUC.md`.

## 1. Bối cảnh

- Mọi việc định kỳ chạy trên một luồng. Việc đọc tin khách đứng sau kết bạn, thêm nhóm và gửi tin (`ZaloAutoScheduler.tickOne`).
- Đọc tin phụ thuộc AI: tắt AI thì không ghi tin nào.
- Kế hoạch chốt đơn qua Zalo (từ bước R1) cần đọc gần thời gian thực.
- Máy chính chỉ có 2 GB RAM. Máy thứ hai chạy dự án khách và chỉ nhờ thêm cầu nối 2.
- Theo mã, hạn mức gửi không trực tiếp chặn việc đọc. Độ trễ thật chưa đo.

## 2. Quyết định

Giữ một ứng dụng, một cơ sở dữ liệu và hai máy như hiện nay, chia việc Zalo thành ba làn:

| Làn | Việc | Không được làm |
|---|---|---|
| **Đọc** (riêng từng tài khoản) | Giữ yêu cầu chờ tin (long-poll) tới cầu nối, lưu tin ngay | Gọi AI, ghi lên Zalo, chờ hạn mức |
| **Hiểu** | Lấy tin đã lưu, phân loại bằng AI, tạo việc | Ghi lên Zalo |
| **Gửi** (một luồng) | Nơi duy nhất ghi lên Zalo | Nới hạn mức, khoảng nghỉ, khung giờ hay cầu dao |

Quyết định này **đổi mục 6 của `KE-HOACH-CHOT-DON-ZALO-VA-API-JT.md` bản 3** (PR #251): bước R1 dùng long-poll từ ứng dụng thay cho cầu nối đẩy tin.

## 3. Phương án đã cân nhắc

| Phương án | Được | Mất | Vì sao không chọn |
|---|---|---|---|
| Chỉ tăng số luồng hẹn giờ | Sửa một dòng | Đọc vẫn nằm trong cùng chuỗi, sau việc gửi | Không sửa đúng chỗ nghẽn, lại cho các việc khác chạy song song khi chưa kiểm |
| Tách dịch vụ riêng, thêm Redis hay hàng đợi | Ranh giới rõ | Tốn RAM, thêm thứ phải vận hành | Máy 2 GB; giai đoạn 1 không thêm dịch vụ nặng |
| Cầu nối đẩy tin sang ứng dụng | Trễ thấp | Cần mở chiều gọi mới từ máy thứ hai, vẫn phải có đường lấy bù | Long-poll đạt gần như vậy và dùng đường hầm sẵn có |
| Chuyển ứng dụng sang máy 6 GB | Dư RAM | Đụng máy đang chạy dự án khách | Rủi ro cho dự án khác, trái quy tắc hiện có |
| Viết lại từ đầu | Mã sạch | Mất các chốt an toàn đã có test | Chi phí và rủi ro quá lớn |

## 4. Hệ quả

### Được

- Tin khách không còn chờ việc gửi hay AI.
- AI tắt hoặc chậm vẫn không mất tin.
- Không tăng số lần gọi Zalo, vì đọc chỉ lấy từ bộ đệm của cầu nối.

### Mất

- Thêm một bảng tin đến, tức là thêm migration và quy định thời gian lưu.
- Cần thêm một dòng ở `infra/analytics/setup.sql`, nên PR đó phải gộp tay.
- Nhiều luồng hơn, khó kiểm hơn.

### Rủi ro và cách chặn

| Rủi ro | Cách chặn |
|---|---|
| Khách vừa xin ngừng mà làn gửi vẫn gửi | Làn gửi kiểm "khách này còn tin chưa xử lý" trước khi gửi; có test |
| Luồng mới quên đặt tài khoản Zalo, rơi về tài khoản 1 | Mọi việc chạy qua `ZaloAccountContext.run`; test hai tài khoản |
| Luồng mới bỏ qua chốt khóa sau khôi phục dữ liệu | Kiểm `ZaloRestoreFence` ở mọi làn |
| Thả tim đang được gọi thẳng từ chỗ đọc tin | Chuyển sang làn gửi |
| PR #253 và #254 đang giữ V76, V77 | Gộp chúng trước, bảng mới lấy V78 |

## 5. Thứ tự làm

Mỗi bước một PR nhỏ, nền `main`:

1. Ghi nhật ký thời gian mỗi vòng và độ trễ từ lúc khách nhắn tới lúc ứng dụng nhận.
2. Tách làn đọc khỏi làn gửi.
3. Lưu tin đến ngay, làn hiểu xử lý sau từ cơ sở dữ liệu.
4. Long-poll giữa ứng dụng và cầu nối.

## 6. Chưa quyết trong ADR này

1. Có lưu tin của người chưa nhận Tin 1 không.
2. Có đọc tin do chính tài khoản phụ gửi (mẹ trả lời trên điện thoại) không.
3. Hết giờ chờ ở một tài khoản có được chỉ dừng tài khoản đó không.
4. Chia lại gói `zalo` (làm sau khi ba làn chạy ổn).

## 7. Không đổi

Hạn mức, khoảng nghỉ cố định, khung giờ, cầu dao, chế độ thử, không né phát hiện, không luân phiên tài khoản, không tự xóa số điện thoại khách.
