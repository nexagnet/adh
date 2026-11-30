-- "Điểm hợp mặc áo điều hòa" của khu vực trong các ngày gửi của đề xuất AI, do mã tính lúc kiểm cứng (nhiệt độ cảm nhận từ nhiệt độ và độ ẩm,
-- hạ khi mưa lớn hoặc ẩm quá, tăng khi nắng nóng khô). heat_fit: RAT_HOP, HOP hoặc CHUA_HOP; NULL là chưa rõ thời tiết (đề xuất cũ hoặc chưa có dự báo).
-- heat_note là một câu giải thích do mã sinh ra từ số dự báo (không có dữ liệu khách). Cột hot_temp của V73 không còn được ghi nữa, giữ lại cho dòng cũ.
ALTER TABLE campaign_proposal ADD COLUMN heat_fit VARCHAR(10);
ALTER TABLE campaign_proposal ADD COLUMN heat_note VARCHAR(240);
