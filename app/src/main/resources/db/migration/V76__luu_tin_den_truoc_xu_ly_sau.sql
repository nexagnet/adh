-- Ba làn, bước 3 (ADR-0003 mục 3 và 4): tin khách nhắn tới được LƯU NGAY, việc xử lý (AI) làm sau từ cơ sở dữ liệu. Chữ của khách vẫn chỉ nằm ở
-- zalo_message (V75); bảng này chỉ giữ trạng thái xử lý, KHÔNG có chữ, mã Zalo hay số điện thoại. Xóa theo dòng tin (90 ngày, hoặc xóa khách).
--   route      đường xử lý lúc lưu. KEEP_ONLY = chỉ ghi lịch sử, không cần xử lý (ghi thẳng DONE).
--   uid_column mã Zalo của người nhắn lấy lại từ cột nào của lời mời: UID = zalo_uid, TARGET = zalo_target_uid.
CREATE TABLE zalo_inbound_task (
    message_id      BIGINT      PRIMARY KEY REFERENCES zalo_message (id) ON DELETE CASCADE,
    account_id      BIGINT      NOT NULL REFERENCES zalo_account (id),
    invitation_id   BIGINT      NOT NULL REFERENCES invitation (id) ON DELETE CASCADE,
    route           TEXT        NOT NULL CHECK (route IN ('ACTIVE', 'COMEBACK', 'JOINED', 'KEEP_ONLY')),
    uid_column      TEXT        NOT NULL CHECK (uid_column IN ('UID', 'TARGET')),
    state           TEXT        NOT NULL CHECK (state IN ('PENDING', 'DONE', 'FAILED')),
    attempts        INT         NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_zalo_inbound_task_pending ON zalo_inbound_task (account_id, message_id) WHERE state = 'PENDING';
CREATE INDEX idx_zalo_inbound_task_invitation ON zalo_inbound_task (invitation_id);

-- Chống xử lý hai lần: mã tin (zalo_message.id) mới nhất đã được ghi vào việc này. Không đặt khóa ngoại vì tin bị xóa sau 90 ngày.
ALTER TABLE reply_draft ADD COLUMN last_message_id BIGINT;
ALTER TABLE warranty_case ADD COLUMN last_message_id BIGINT;
