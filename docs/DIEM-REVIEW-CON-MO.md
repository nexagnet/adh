# Điểm review còn mở (29/11/2026)

Các điểm Claude Action nêu ở PR đã gộp mà chưa xử lý. **Chưa đổi hành vi nào**; chủ dự án chốt (29/11) để sau vì nhóm Zalo dùng chung đang tắt mặc định. Khi làm, mỗi điểm một PR nhỏ kèm test, không làm hệ thống gửi thêm tin hay tự gửi lại lời mời.

## Nhóm Zalo dùng chung (tắt mặc định, chưa pilot thật)

| PR | Mức | Điểm | Rủi ro nếu bật |
| --- | --- | --- | --- |
| #188 | minor | `bridge.mjs` (đoạn tự tham gia nhóm qua link): khi chưa tra được link (`actual == null`) mà chủ nhóm đã xác minh, cầu nối tham gia dựa vào lần đọc cũ của chủ. Nếu link vừa bị đặt lại, tài khoản có thể vào nhầm nhóm; kiểm tra sau khi vào chỉ trả UNKNOWN. | Vào nhầm nhóm rồi mới biết |
| #188 | minor | `ZcaBridgeGateway`: phản hồi không phải 200 hoặc 409 `account_unverified` bị lưu UNKNOWN dù chưa gửi gì, nên dòng đó không `start()` lại được và phải xác minh tay. Nên ánh xạ từ chối trước khi gửi sang NOT_DISPATCHED. | Phải xử lý tay |
| #188 | minor | `ZaloSharedGroupJoin.start()`: `settleVerified` nằm ngoài try/catch như đường `verifyJob`; nếu `storeApproval` ném lỗi (ví dụ trùng link), lỗi lên người dùng và dòng kẹt DISPATCHED tới khi bộ đối chiếu chạy. | Lỗi hiện ra, tự phục hồi sau |
| #189 | minor | `ZaloSharedGroupJoin`: khi `resolveGroupInviteLink` trả null (lỗi cầu nối, hết giờ, cầu nối cũ), mã âm thầm quay về mã nhóm của chủ, đúng lỗi lệch mã ban đầu và chỉ hỏng lúc tham gia. Nên báo lỗi sớm, hoặc ít nhất ghi log. | Lệch mã nhóm không ai biết |

## AI đề xuất chiến dịch

| PR | Mức | Điểm |
| --- | --- | --- |
| #177 | minor | `AdvisorService.checkMatches` nay áp dụng cho mọi đề xuất, kể cả không có bộ lọc: không khớp khách nào thì bỏ, khớp ít hơn lô thì kẹp lô xuống. Trước đây đề xuất chỉ dùng núm cũ được giữ nguyên. Mô tả PR không nhắc và chưa có test riêng cho đề xuất không bộ lọc. Cần chủ dự án xác nhận hành vi mong muốn. |

## Đã xử lý (để khỏi hỏi lại)

- #184: hai điểm minor (mục lỗi lặp làm kẹt tài khoản, cầu dao ngắt thì đốt hàng chờ) đã sửa ngay trong #184, có test `aRepeatedExceptionDoesNotBlockTheNextInvitation` và `waitsForTheAccountToRecoverWithoutConsumingTheBatch`.
- #176: tin trả lời AI không rõ đã tới khách chưa nay ghi `GUI_CHUA_RO` (#207).
- #190: dải "Đang CHẠY THẬT" trở lại màu đỏ (#202).
