-- Jev (AI) đoán tỉnh cho khách mà quy tắc VnGeo bó tay. CHỈ GỢI Ý: dòng ở trạng thái PENDING chưa ảnh hưởng gì; chủ shop bấm xác nhận
-- (ACCEPTED) thì tỉnh mới được dùng, bấm bỏ (REJECTED) thì không hỏi lại với cùng phần địa chỉ đó.
-- KHÔNG lưu chữ địa chỉ: chỉ lưu mã băm của "phần đuôi địa chỉ" đã gửi cho Jev (tail_hash). Địa chỉ khách đổi thì mã băm đổi và dòng
-- cũ không còn hiệu lực (không áp cho địa chỉ mới). Xóa khách thì dòng xóa theo.
CREATE TABLE province_guess (
    customer_id BIGINT PRIMARY KEY REFERENCES customer (id) ON DELETE CASCADE,
    province    TEXT          NOT NULL,
    probability NUMERIC(4, 3) NOT NULL,
    tail_hash   TEXT          NOT NULL,
    state       TEXT          NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING', 'ACCEPTED', 'REJECTED')),
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    decided_at  TIMESTAMPTZ,
    decided_by  TEXT
);
CREATE INDEX province_guess_state_idx ON province_guess (state);
