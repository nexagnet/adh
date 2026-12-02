-- Danh mục hàng và bảng giá (đợt A2 của docs/KE-HOACH-CHOT-DON-ZALO-VA-API-JT.md). Bảng giá là nguồn DUY NHẤT cho giá khi lập đơn bán
-- và (sau này) khi trợ lý AI trả lời câu hỏi giá. Không có dữ liệu khách ở đây.
CREATE TABLE product (
    id          BIGSERIAL PRIMARY KEY,
    name        TEXT        NOT NULL CHECK (char_length(name) BETWEEN 1 AND 120),
    variant     TEXT        NOT NULL DEFAULT '' CHECK (char_length(variant) <= 60),
    price       INTEGER     NOT NULL CHECK (price BETWEEN 1000 AND 30000000),
    -- giá cho khách trong nhóm; trống = bán đúng giá thường
    group_price INTEGER     CHECK (group_price BETWEEN 1000 AND 30000000),
    weight_gram INTEGER     NOT NULL CHECK (weight_gram BETWEEN 10 AND 999000),
    in_stock    BOOLEAN     NOT NULL DEFAULT true,
    -- ngừng bán thì ẩn khỏi lựa chọn, không xóa (đơn cũ còn trỏ tới)
    active      BOOLEAN     NOT NULL DEFAULT true,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_by  TEXT        NOT NULL
);
CREATE UNIQUE INDEX uq_product_name_variant ON product (lower(name), lower(variant)) WHERE active;

-- Sổ thay đổi giá và tồn kho: mỗi lần đổi ghi trạng thái trước và sau, để biết đổi từ đâu và hoàn tác được. Chỉ có dữ liệu hàng hóa.
CREATE TABLE product_change (
    id          BIGSERIAL PRIMARY KEY,
    product_id  BIGINT      NOT NULL REFERENCES product (id) ON DELETE CASCADE,
    -- trạng thái trước (NULL = vừa thêm mới) và sau: name, variant, price, groupPrice, weightGram, inStock, active
    before      JSONB,
    after       JSONB       NOT NULL,
    -- WEB = người sửa trên trang; ZALO = từ lời nhắn của mẹ trong nhóm (đợt R2)
    source      TEXT        NOT NULL DEFAULT 'WEB' CHECK (source IN ('WEB', 'ZALO')),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by  TEXT        NOT NULL,
    undone_at   TIMESTAMPTZ,
    undone_by   TEXT
);
CREATE INDEX idx_product_change_product ON product_change (product_id, id DESC);
