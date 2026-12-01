-- Lịch sử tin nhắn 1:1 giữa tài khoản Zalo phụ và khách, để người thật XEM lại cuộc trò chuyện ở trang Adh (chỉ xem, không có thao tác gửi) và để AI
-- biết khách đã nói gì. Chủ dự án duyệt 01/12/2026: lưu NỘI DUNG NGUYÊN VĂN (không che), giữ 90 ngày, chỉ khách đang có trong Adh.
--   IN  = khách nhắn tới (từ cầu nối);   OUT = tài khoản phụ gửi đi (hệ thống Adh, hoặc người trên điện thoại, xem nguồn).
CREATE TABLE zalo_message (
    id          BIGSERIAL PRIMARY KEY,
    account_id  BIGINT       NOT NULL REFERENCES zalo_account (id),
    customer_id BIGINT       NOT NULL REFERENCES customer (id) ON DELETE CASCADE,
    direction   TEXT         NOT NULL CHECK (direction IN ('IN', 'OUT')),
    source      TEXT         NOT NULL CHECK (source IN ('KHACH', 'TIN_1', 'TIN_NHAC', 'TIN_LINK', 'TRO_LY_AI', 'TIN_MAU', 'LOI_MOI_KET_BAN', 'NHO_KET_BAN', 'DIEN_THOAI')),
    body        TEXT         NOT NULL CHECK (char_length(body) <= 2000),
    at          TIMESTAMPTZ  NOT NULL,
    -- số thứ tự do cầu nối cấp cho tin ĐẾN (duy nhất trong một tài khoản): đọc lại cùng một tin không ghi hai lần
    bridge_seq  BIGINT,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_zalo_message_in_seq ON zalo_message (account_id, bridge_seq) WHERE direction = 'IN' AND bridge_seq IS NOT NULL;
CREATE INDEX idx_zalo_message_thread ON zalo_message (account_id, customer_id, at, id);
CREATE INDEX idx_zalo_message_at ON zalo_message (at);
