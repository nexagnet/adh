-- Đơn bán (đợt A3 của docs/KE-HOACH-CHOT-DON-ZALO-VA-API-JT.md): đơn do shop lập, khác với shipment (chỉ chứa đơn nhập từ file nhà vận chuyển).
-- Trạng thái giao hàng KHÔNG chép vào đây: đọc từ shipment qua (carrier, tracking_no = bill_code).
-- Tên, số điện thoại, địa chỉ nhận và câu khách nói là dữ liệu cá nhân: không tự xóa; "Xóa dữ liệu khách" của chủ shop xóa cả đơn bán của số đó.
CREATE TABLE sales_order (
    id             BIGSERIAL PRIMARY KEY,
    -- mã đơn của adh, gửi cho J&T làm txlogisticId (J&T chặn trùng). Không đổi sau khi tạo.
    jt_ref         TEXT        UNIQUE,
    source         TEXT        NOT NULL CHECK (source IN ('WEB', 'TIN_RIENG', 'NHOM')),
    -- NHAP, DANG_TAO (đang gọi J&T), DA_TAO, CHUA_RO (không biết J&T đã nhận chưa: không tự gọi lại), LOI (J&T từ chối), HUY
    status         TEXT        NOT NULL DEFAULT 'NHAP' CHECK (status IN ('NHAP', 'DANG_TAO', 'DA_TAO', 'CHUA_RO', 'LOI', 'HUY')),
    auto_created   BOOLEAN     NOT NULL DEFAULT false,
    customer_id    BIGINT      REFERENCES customer (id) ON DELETE SET NULL,
    account_id     BIGINT      REFERENCES zalo_account (id),
    receiver_name  TEXT        NOT NULL DEFAULT '' CHECK (char_length(receiver_name) <= 40),
    receiver_phone TEXT        NOT NULL DEFAULT '',
    province_code  TEXT,
    ward_code      TEXT,
    address_line   TEXT        NOT NULL DEFAULT '' CHECK (char_length(address_line) <= 250),
    in_group       BOOLEAN     NOT NULL DEFAULT false,
    goods_value    INTEGER     NOT NULL DEFAULT 0 CHECK (goods_value >= 0),
    cod_amount     INTEGER     NOT NULL DEFAULT 0 CHECK (cod_amount >= 0),
    weight_gram    INTEGER     NOT NULL DEFAULT 0 CHECK (weight_gram >= 0),
    note           TEXT        NOT NULL DEFAULT '' CHECK (char_length(note) <= 200),
    -- câu khách đã nói dẫn tới đơn này (để biết sai từ đâu); trống với đơn người lập tay
    evidence       TEXT        CHECK (char_length(evidence) <= 2000),
    -- vì sao đơn tự động không đủ điều kiện, phải người xử lý
    review_reason  TEXT        CHECK (char_length(review_reason) <= 300),
    bill_code      TEXT,
    jt_fee         INTEGER,
    -- THU = môi trường thử của J&T (không có hàng thật), THAT = môi trường chính thức
    jt_env         TEXT        CHECK (jt_env IN ('THU', 'THAT')),
    jt_error       TEXT        CHECK (char_length(jt_error) <= 300),
    -- người đánh dấu đơn tạo tự động là sai (dùng để tự hạ nấc)
    wrong_at       TIMESTAMPTZ,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by     TEXT        NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    confirmed_at   TIMESTAMPTZ,
    confirmed_by   TEXT
);
CREATE INDEX idx_sales_order_status ON sales_order (status, id DESC);
CREATE INDEX idx_sales_order_customer ON sales_order (customer_id);
CREATE INDEX idx_sales_order_phone ON sales_order (receiver_phone);

CREATE TABLE sales_order_line (
    id          BIGSERIAL PRIMARY KEY,
    order_id    BIGINT      NOT NULL REFERENCES sales_order (id) ON DELETE CASCADE,
    product_id  BIGINT      REFERENCES product (id) ON DELETE SET NULL,
    name        TEXT        NOT NULL,
    quantity    INTEGER     NOT NULL CHECK (quantity BETWEEN 1 AND 99),
    unit_price  INTEGER     NOT NULL CHECK (unit_price >= 0),
    weight_gram INTEGER     NOT NULL CHECK (weight_gram >= 0)
);
CREATE INDEX idx_sales_order_line_order ON sales_order_line (order_id);
