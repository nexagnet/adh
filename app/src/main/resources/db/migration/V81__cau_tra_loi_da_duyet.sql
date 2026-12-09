-- Thư viện câu trả lời đã duyệt (D24, ý 2): chủ shop soạn sẵn từng câu kèm mô tả khi nào dùng; Jev CHỌN một câu hoặc "không khớp" (chuyển người thật),
-- thay vì để AI viết tự do. Câu do chủ shop viết nên không có dữ liệu khách. Mới tạo thì active = false: chủ shop đọc từng chữ rồi mới bật.
CREATE TABLE approved_reply (
    id          BIGSERIAL PRIMARY KEY,
    label       TEXT        NOT NULL,
    description TEXT        NOT NULL,
    body        TEXT        NOT NULL,
    active      BOOLEAN     NOT NULL DEFAULT FALSE,
    updated_by  TEXT        NOT NULL DEFAULT 'system',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Ghi vào việc trả lời: câu lấy từ đâu và Jev đã chọn gì (chạy bóng thì câu AI soạn vẫn là câu dùng, lựa chọn của Jev chỉ để đối chiếu).
--   reply_source   COMPOSE = AI soạn tự do (cách cũ), APPROVED = câu đã duyệt do Jev chọn.
--   pick_outcome   PICKED | NO_MATCH | UNSURE | UNAVAILABLE (null = không hỏi Jev).
ALTER TABLE reply_draft ADD COLUMN reply_source TEXT NOT NULL DEFAULT 'COMPOSE' CHECK (reply_source IN ('COMPOSE', 'APPROVED'));
ALTER TABLE reply_draft ADD COLUMN pick_outcome TEXT CHECK (pick_outcome IN ('PICKED', 'NO_MATCH', 'UNSURE', 'UNAVAILABLE'));
ALTER TABLE reply_draft ADD COLUMN pick_reply_id BIGINT REFERENCES approved_reply (id) ON DELETE SET NULL;
ALTER TABLE reply_draft ADD COLUMN pick_probability NUMERIC(4, 3);
