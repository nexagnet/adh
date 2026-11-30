-- Nhiệt độ cao nhất dự báo trung bình (°C) của khu vực trong các ngày gửi của đề xuất AI, do mã tính lúc kiểm cứng.
-- Áo điều hòa chỉ bán khi trời nóng: thẻ đề xuất hiện số này; NULL là chưa rõ thời tiết (đề xuất cũ hoặc chưa có dự báo cho các ngày gửi).
ALTER TABLE campaign_proposal ADD COLUMN hot_temp NUMERIC(4, 1);
