-- 18/12/2026 (chủ dự án yêu cầu): nhập thêm danh sách khách mua trên TikTok, khóa là số điện thoại nếu có, không có thì ID tài khoản TikTok.
-- Khách TikTok phục vụ việc KHÁC (không mời Zalo, không chiến dịch), nên nằm ở bảng RIÊNG, không dính bảng customer:
--  * không có khóa ngoại tới customer, invitation, campaign; mọi danh sách mời, chiến dịch, tự nhận, gửi tin chỉ đọc bảng customer;
--  * không bao giờ nối hay gộp với khách J&T/Viettel Post dù trùng số điện thoại (test TikTokBuyerIsolationTest khóa việc này).
-- Lưu tối thiểu: ID tài khoản TikTok, số điện thoại CHỈ khi file có số đầy đủ (TikTok thường che số), mã đơn, mã vận đơn, giờ đặt đơn.
-- KHÔNG lưu tên, địa chỉ, nội dung lời nhắn của người mua.
CREATE TABLE tiktok_buyer (
    id            BIGSERIAL PRIMARY KEY,
    tiktok_id     TEXT,
    phone         TEXT,
    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT tiktok_buyer_co_dinh_danh CHECK (tiktok_id IS NOT NULL OR phone IS NOT NULL)
);
CREATE UNIQUE INDEX uq_tiktok_buyer_tiktok_id ON tiktok_buyer (tiktok_id) WHERE tiktok_id IS NOT NULL;
CREATE UNIQUE INDEX uq_tiktok_buyer_phone ON tiktok_buyer (phone) WHERE phone IS NOT NULL;

-- Mỗi đơn TikTok một dòng (một đơn nhiều dòng hàng vẫn một dòng). Sản phẩm của đơn tra qua tiktok_order_item bằng mã vận đơn.
CREATE TABLE tiktok_buyer_order (
    order_ref     TEXT        PRIMARY KEY,
    buyer_id      BIGINT      NOT NULL REFERENCES tiktok_buyer (id) ON DELETE CASCADE,
    tracking_no   TEXT,
    ordered_at    TIMESTAMPTZ,
    last_batch_id BIGINT      REFERENCES import_batch (id) ON DELETE SET NULL,
    imported_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_tiktok_buyer_order_buyer ON tiktok_buyer_order (buyer_id);
CREATE INDEX idx_tiktok_buyer_order_tracking ON tiktok_buyer_order (tracking_no);
