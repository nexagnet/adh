-- Phân loại nhóm hàng chính xác bằng file đơn xuất từ TikTok Seller Center (chủ dự án chốt 09/12/2026, phương án B).
-- Tên hàng bố mẹ tự gõ ở đơn J&T/Viettel Post (shipment.goods) chỉ phân loại gần đúng bằng từ khóa; file đơn TikTok có tên sản phẩm
-- và SKU thật, nối với vận đơn bằng mã vận đơn. CHỈ lưu mã vận đơn, tên sản phẩm, phân loại và SKU: KHÔNG lưu tên, số điện thoại,
-- địa chỉ hay tên tài khoản người mua (file có cũng không đọc vào bảng nào), và file gốc bị xóa nội dung sau khi xác nhận nhập.

ALTER TABLE import_batch DROP CONSTRAINT IF EXISTS import_batch_kind_check;
ALTER TABLE import_batch ADD CONSTRAINT import_batch_kind_check CHECK (kind IN ('SHIPMENTS', 'SETTLEMENT', 'TIKTOK'));

-- Mỗi sản phẩm (hoặc SKU) khác nhau của TikTok một dòng; người dùng gán nhóm hàng một lần ở trang "Nhóm hàng".
-- product_key: SKU người bán nếu có, không thì "TEN:" + tên sản phẩm đã bỏ dấu, hạ chữ thường.
CREATE TABLE tiktok_product (
    product_key   TEXT        PRIMARY KEY,
    sku           TEXT,
    product_name  TEXT        NOT NULL,
    variation     TEXT,
    -- nhóm đã DUYỆT (tên ProductGroup, nhiều nhóm được, ví dụ áo kèm pin); NULL = chưa gán
    groups        TEXT[],
    decided_by    TEXT,
    decided_at    TIMESTAMPTZ,
    -- đề xuất chưa duyệt của AI (không có tác dụng cho tới khi người duyệt)
    ai_groups     TEXT[],
    ai_confidence NUMERIC(3, 2),
    ai_at         TIMESTAMPTZ,
    ai_provider   TEXT,
    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Mỗi vận đơn có thể có nhiều dòng hàng (đơn nhiều sản phẩm).
CREATE TABLE tiktok_order_item (
    id            BIGSERIAL PRIMARY KEY,
    tracking_no   TEXT        NOT NULL,
    product_key   TEXT        NOT NULL REFERENCES tiktok_product (product_key) ON DELETE CASCADE,
    last_batch_id BIGINT      REFERENCES import_batch (id) ON DELETE SET NULL,
    imported_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_tiktok_order_item UNIQUE (tracking_no, product_key)
);
CREATE INDEX idx_tiktok_order_item_product ON tiktok_order_item (product_key);

-- Chạy MỘT LẦN cho toàn bộ tên hàng bố mẹ tự gõ ở đơn J&T/Viettel Post (shipment.goods) bằng AI (Jev hoặc DeepSeek), xem trước rồi ghi kết quả,
-- hoàn tác được. Chỉ tên hàng DUY NHẤT (đã che số điện thoại) đi cho AI, không kèm khách hay vận đơn. Kết quả từ độ chắc tối thiểu của lần chạy
-- mới có tác dụng (applied); dưới ngưỡng chỉ để người xem và duyệt tay. Thứ tự ưu tiên: sản phẩm TikTok đã duyệt, rồi kết quả này, rồi từ khóa cũ.
CREATE TABLE goods_ai_run (
    id             BIGSERIAL PRIMARY KEY,
    provider       TEXT         NOT NULL,
    status         TEXT         NOT NULL CHECK (status IN ('RUNNING', 'DONE', 'FAILED', 'UNDONE')),
    total          INT          NOT NULL DEFAULT 0,
    processed      INT          NOT NULL DEFAULT 0,
    applied        INT          NOT NULL DEFAULT 0,
    skipped        INT          NOT NULL DEFAULT 0,
    min_confidence NUMERIC(3, 2) NOT NULL,
    created_by     TEXT,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at    TIMESTAMPTZ,
    undone_at      TIMESTAMPTZ
);
-- Mỗi lúc chỉ một lần chạy đang chạy.
CREATE UNIQUE INDEX uq_goods_ai_run_running ON goods_ai_run ((TRUE)) WHERE status = 'RUNNING';

CREATE TABLE goods_ai_rule (
    goods      TEXT          PRIMARY KEY,
    groups     TEXT[]        NOT NULL,
    confidence NUMERIC(3, 2) NOT NULL,
    applied    BOOLEAN       NOT NULL,
    run_id     BIGINT        NOT NULL REFERENCES goods_ai_run (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_goods_ai_rule_run ON goods_ai_rule (run_id);
