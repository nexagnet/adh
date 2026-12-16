-- 16/12/2026 (rà soát 15/12, việc 10, chủ dự án duyệt): đơn TikTok là bán trên sàn, TikTok che số điện thoại; file đơn TikTok chỉ còn là danh mục
-- sản phẩm và không tạo khách nữa. Khách lại bắt buộc có số điện thoại (V83 đã bỏ ràng buộc này để có khách chỉ có ID TikTok).
--
-- KHÔNG tự xóa khách nào (quy tắc của dự án): nếu còn bản ghi chỉ có ID TikTok thì GIỮ NGUYÊN và chưa đặt ràng buộc; chủ cửa hàng tự xóa ở trang
-- khách rồi lần sửa sau đặt lại. Các bản ghi đó vốn đã bị khóa không mời, không nhắn (ràng buộc customer_chua_co_so_khong_duoc_moi của V83).
-- Cột tiktok_id, tiktok_seen_at giữ lại cho dữ liệu cũ.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM customer WHERE phone IS NULL) THEN
        ALTER TABLE customer ALTER COLUMN phone SET NOT NULL;
    ELSE
        RAISE NOTICE 'Còn khách chưa có số điện thoại: giữ nguyên, chưa đặt NOT NULL cho customer.phone';
    END IF;
END $$;
