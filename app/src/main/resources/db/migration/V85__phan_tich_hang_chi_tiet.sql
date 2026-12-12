-- Phân tích chi tiết tên hàng bố mẹ gõ theo "MẪU CHUẨN" (sản phẩm TikTok) và ảnh mẫu cho Jev (chủ dự án yêu cầu 11/12/2026).
-- Chỉ là kết quả để xem và lọc: KHÔNG đổi nhóm hàng của khách (việc đó vẫn do goods_ai_rule). Xóa sạch và chạy lại được.
-- Chỉ chứa tên hàng và ảnh sản phẩm của shop, không có khách, vận đơn hay số điện thoại (tên hàng có thông tin cá nhân bị bỏ qua).

CREATE TABLE goods_detail (
    goods       TEXT          PRIMARY KEY,
    shipments   INT           NOT NULL,
    cluster     TEXT          NOT NULL,   -- các cách gõ chỉ khác số lượng, cỡ, màu thì chung cụm
    model_code  TEXT,                     -- mẫu chuẩn gần nhất (M01...), 'KHAC' nếu không giống mẫu nào
    model_conf  NUMERIC(3, 2),
    kind        TEXT,                     -- DUNG_MAU, DOI_HANG, THEM_BOT, MUA_LE, KHONG_RO
    kind_conf   NUMERIC(3, 2),
    qty         INT,
    size_text   TEXT,
    color       TEXT,
    volt        INT,
    parts       TEXT[]        NOT NULL,   -- món được nhắc trong chữ
    without     TEXT[]        NOT NULL,   -- món ghi "không ..."
    analyzed_at TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX idx_goods_detail_cluster ON goods_detail (cluster);

-- Tên người dùng đặt cho một cụm; giữ lại khi xóa và phân tích lại.
CREATE TABLE goods_cluster_name (
    cluster  TEXT        PRIMARY KEY,
    name     TEXT        NOT NULL,
    named_by TEXT,
    named_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Một ảnh cho mỗi mẫu chuẩn và câu trả lời của Jev khi xem ảnh đó.
CREATE TABLE catalog_model_image (
    code         TEXT        PRIMARY KEY,
    format       TEXT        NOT NULL CHECK (format IN ('png', 'jpg')),
    image        BYTEA       NOT NULL,
    parts        TEXT[],                  -- NULL = chưa xem
    detail       TEXT,                    -- xác suất từng món
    input_tokens INT,
    error        TEXT,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
