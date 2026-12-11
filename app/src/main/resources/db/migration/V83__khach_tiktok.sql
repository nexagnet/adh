-- Khách từ đơn TikTok (chủ dự án chốt 11/12/2026): nhập đơn TikTok thì cũng tạo khách; TikTok che số điện thoại nên đơn không có số thì
-- khách được định danh bằng ID tài khoản TikTok của người mua.
--
--  * customer.phone cho phép trống: khách CHỈ có ID TikTok (chưa có số điện thoại).
--  * tiktok_id: ID tài khoản TikTok của người mua (chữ thường), mỗi ID một khách.
--  * tiktok_seen_at: lần đầu khách này xuất hiện trong file đơn TikTok (cột "Khách từ" hiện TikTok khi có giá trị này; nguồn J&T/Viettel Post
--    suy ra từ các vận đơn của khách).
--
-- An toàn: khách chưa có số điện thoại KHÔNG bao giờ được mời, nhắn Zalo hay xếp nhóm. Mọi danh sách mời/chiến dịch/tự nhận chỉ lấy khách
-- phân loại "mua 1 lần" hoặc "mua từ 2 lần" (tính từ vận đơn J&T/Viettel Post, cần có số điện thoại), còn khách chỉ có ID TikTok bị khóa ở mức
-- cơ sở dữ liệu: bắt buộc ở nhóm "chưa có đơn giao thành công", không có lần mua và không bị gắn cờ cần kiểm tra.
ALTER TABLE customer ALTER COLUMN phone DROP NOT NULL;
ALTER TABLE customer ADD COLUMN tiktok_id TEXT;
ALTER TABLE customer ADD COLUMN tiktok_seen_at TIMESTAMPTZ;
CREATE UNIQUE INDEX uq_customer_tiktok_id ON customer (tiktok_id) WHERE tiktok_id IS NOT NULL;
ALTER TABLE customer ADD CONSTRAINT customer_co_dinh_danh CHECK (phone IS NOT NULL OR tiktok_id IS NOT NULL);
ALTER TABLE customer ADD CONSTRAINT customer_chua_co_so_khong_duoc_moi CHECK (
    phone IS NOT NULL OR (segment = 'NO_SUCCESSFUL_PURCHASE' AND successful_purchases = 0 AND NOT needs_review));
