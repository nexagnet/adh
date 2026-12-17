-- Jev đọc từng tên hàng bố mẹ gõ (rà soát 15/12/2026, việc 8, chủ dự án duyệt 16/12/2026).
-- Mỗi tên hàng một lượt: nhóm hàng và loại đơn (đơn đổi/gửi bù/trả hàng hay mua mới). Chạy XEM TRƯỚC trước: kết quả chưa có tác dụng, mẹ
-- chỉ duyệt các tên mà Jev và từ khóa lệch nhau, ổn thì bấm "Bật dùng thật". Chỉ chứa tên hàng, không có khách hay số điện thoại.
ALTER TABLE goods_ai_run ADD COLUMN shadow BOOLEAN NOT NULL DEFAULT FALSE;         -- lần chạy xem trước: chưa áp dụng gì
ALTER TABLE goods_ai_rule ADD COLUMN exchange BOOLEAN;                              -- AI: đơn đổi/gửi bù/trả hàng; NULL = không hỏi
ALTER TABLE goods_ai_rule ADD COLUMN keyword_groups TEXT[];                         -- nhóm theo từ khóa lúc chạy, để so
ALTER TABLE goods_ai_rule ADD COLUMN keyword_exchange BOOLEAN;                      -- từ khóa có coi là đơn đổi không, lúc chạy
ALTER TABLE goods_ai_rule ADD COLUMN agrees BOOLEAN;                                -- AI và từ khóa ra cùng kết quả