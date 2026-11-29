-- Gửi lại Tin 1 cho khách "không rõ đã gửi chưa" (29/11/2026, chủ shop duyệt): chỉ do người bấm, mỗi khách đúng MỘT lần.
--   tin1_retry_requested_at: lúc người bấm xếp gửi lại (khóa chống bấm hai lần).
--   tin1_retry_at:           lúc nhịp tự gửi giành chỗ gọi Zalo (không rõ kết quả thì giữ nguyên, KHÔNG tự gửi lại).
--   tin1_retry_by:           người bấm (để truy vết).
ALTER TABLE invitation ADD COLUMN tin1_retry_requested_at TIMESTAMPTZ;
ALTER TABLE invitation ADD COLUMN tin1_retry_at TIMESTAMPTZ;
ALTER TABLE invitation ADD COLUMN tin1_retry_by TEXT;
--   tin1_history_state:      kết quả đối chiếu lịch sử tin đã gửi (chỉ ĐỌC từ Zalo): SENT = có tin của tài khoản phụ trong khoảng giờ gửi,
--                            NONE = đã đọc đủ lịch sử mà không thấy, UNREADABLE = chưa đọc tới khoảng giờ đó. Chỉ NONE mới được xếp gửi lại.
--   tin1_history_checked_at: lúc đối chiếu gần nhất.
ALTER TABLE invitation ADD COLUMN tin1_history_state TEXT CHECK (tin1_history_state IN ('SENT', 'NONE', 'UNREADABLE'));
ALTER TABLE invitation ADD COLUMN tin1_history_checked_at TIMESTAMPTZ;
