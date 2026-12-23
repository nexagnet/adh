-- Bộ tên hàng mẫu: tên hàng thật do NGƯỜI xếp nhóm, dùng để chấm điểm AI (Jev, DeepSeek) và từ khóa trước khi cho AI có tác dụng.
-- Chỉ chứa tên hàng của shop (tên có số điện thoại hay dãy số dài bị từ chối), không có khách, vận đơn hay mã Zalo.
CREATE TABLE goods_golden (
    goods       TEXT PRIMARY KEY,
    groups      TEXT[]      NOT NULL CHECK (cardinality(groups) > 0),
    exchange    BOOLEAN     NOT NULL,                       -- đơn đổi, gửi bù hay trả hàng (không phải mua mới)
    decided_by  TEXT        NOT NULL,
    decided_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE goods_golden_score (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    provider        TEXT        NOT NULL,
    fingerprint     TEXT        NOT NULL,                   -- dấu của bộ mẫu, thông tin hàng và phiên bản AI lúc chấm; đổi thì phải chấm lại
    total           INT         NOT NULL,
    correct         INT         NOT NULL,
    keyword_correct INT         NOT NULL,                   -- điểm của từ khóa trên cùng bộ mẫu
    wrong           TEXT[]      NOT NULL DEFAULT '{}',      -- vài tên AI xếp sai, để người xem
    created_by      TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
