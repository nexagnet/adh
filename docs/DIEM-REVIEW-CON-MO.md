# Điểm review còn mở (29/11/2026)

Các điểm Claude Action nêu ở PR đã gộp mà chưa xử lý. Nhóm Zalo dùng chung tắt mặc định trong mã nhưng **đang bật trên máy chủ** (xem ngày 05/12/2026). Khi làm, mỗi điểm một PR nhỏ kèm test, không làm hệ thống gửi thêm tin hay tự gửi lại lời mời.

## Nhóm Zalo dùng chung (tắt mặc định, chưa pilot thật)

| PR | Mức | Điểm | Rủi ro nếu bật |
| --- | --- | --- | --- |
| #188 | minor | `bridge.mjs` (đoạn tự tham gia nhóm qua link): khi chưa tra được link (`actual == null`) mà chủ nhóm đã xác minh, cầu nối tham gia dựa vào lần đọc cũ của chủ. Nếu link vừa bị đặt lại, tài khoản có thể vào nhầm nhóm; kiểm tra sau khi vào chỉ trả UNKNOWN. | Vào nhầm nhóm rồi mới biết |
| #188 | minor | `ZaloSharedGroupJoin.start()`: `settleVerified` nằm ngoài try/catch như đường `verifyJob`; nếu `storeApproval` ném lỗi (ví dụ trùng link), lỗi lên người dùng và dòng kẹt DISPATCHED tới khi bộ đối chiếu chạy. | Lỗi hiện ra, tự phục hồi sau |

Hai điểm còn lại ở trên cố ý chưa đổi (05/12/2026): đường tham gia khi `actual == null` là đường duy nhất khi tài khoản chưa tra được link, chưa thử được với Zalo thật cách thay; lỗi ở `start()` đã hiện cho người và bộ đối chiếu tự phục hồi.

## AI đề xuất chiến dịch

| PR | Mức | Điểm |
| --- | --- | --- |
| #177 | minor | `AdvisorService.checkMatches` nay áp dụng cho mọi đề xuất, kể cả không có bộ lọc: không khớp khách nào thì bỏ, khớp ít hơn lô thì kẹp lô xuống. Trước đây đề xuất chỉ dùng núm cũ được giữ nguyên. Mô tả PR không nhắc và chưa có test riêng cho đề xuất không bộ lọc. Cần chủ dự án xác nhận hành vi mong muốn. |

## Đã xử lý (để khỏi hỏi lại)

- #188: cầu nối từ chối trước khi gọi Zalo (401, 404, 409) nay ghi `NOT_DISPATCHED` để yêu cầu lại được, thay vì `UNKNOWN`.
- #189: không tra được mã nhóm qua link nay có dòng cảnh báo trong nhật ký.
- #184: hai điểm minor (mục lỗi lặp làm kẹt tài khoản, cầu dao ngắt thì đốt hàng chờ) đã sửa ngay trong #184, có test `aRepeatedExceptionDoesNotBlockTheNextInvitation` và `waitsForTheAccountToRecoverWithoutConsumingTheBatch`.
- #176: tin trả lời AI không rõ đã tới khách chưa nay ghi `GUI_CHUA_RO` (#207).
- #190: dải "Đang CHẠY THẬT" trở lại màu đỏ (#202).
