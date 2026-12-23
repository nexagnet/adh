-- Tên hiển thị Zalo của khách, lưu riêng với customer.name (tên người nhận trên đơn J&T/Viettel Post).
-- Ghi khi tra số lúc gửi Tin 1 và khi khách nhắn tới; trống = chưa từng thấy. Xóa khách thì mất theo.
ALTER TABLE customer ADD COLUMN zalo_name TEXT;
ALTER TABLE customer ADD COLUMN zalo_name_at TIMESTAMPTZ;
COMMENT ON COLUMN customer.zalo_name IS 'Tên hiển thị Zalo mới nhất đã thấy; không điền vào mẫu tin, không đưa cho AI';
COMMENT ON COLUMN customer.zalo_name_at IS 'Lúc ghi nhận tên Zalo này lần đầu (đổi khi khách đổi tên)';
