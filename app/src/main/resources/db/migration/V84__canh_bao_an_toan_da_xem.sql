-- Cảnh báo nguy cơ an toàn pin (D24, ý 5): tin khách mà Jev nghe ra có nhắc nóng, phồng, khét... hiện thành cảnh báo đỏ ở Tổng quan và trang
-- "Việc cần người thật xử lý" cho tới khi người thật bấm "Đã xem". Cột chỉ ghi giờ bấm; không chữ khách, không tên, không số điện thoại.
ALTER TABLE inbox_second_reading ADD COLUMN safety_acked_at TIMESTAMPTZ;
CREATE INDEX idx_inbox_second_reading_safety_open ON inbox_second_reading (created_at) WHERE safety_acked_at IS NULL;
