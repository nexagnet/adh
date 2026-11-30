-- Khách đã kết bạn, đã có mã Zalo (được điền lại ở V70 từ mã người nhận Tin 1) nhưng zalo_add_state còn rỗng:
-- hàng "thêm vào nhóm đã có" chỉ lấy QUEUED/WAITING_APPROVAL nên họ không bao giờ được thêm, dù khu vực đã có nhóm còn chỗ.
-- Đặt QUEUED đúng như đường bộ nối (attach) làm với khách mới kết bạn khi chế độ là Tự động. Việc thêm thật vẫn đi qua
-- toàn bộ chốt chặn (chế độ thử, khung giờ, hạn mức nhóm, cầu dao, mayContact). Không gọi Zalo, không nhắn gì, không xóa gì.
-- Chỉ động vào khách chưa từng có lượt thêm nhóm nào, chưa có nhóm, chưa vào nhóm, chưa từng được gửi link nhóm tay.
UPDATE invitation i SET zalo_add_state = 'QUEUED'
WHERE i.status = 'FRIENDED' AND i.zalo_uid IS NOT NULL AND i.zalo_uid = i.zalo_target_uid
  AND i.group_id IS NULL AND i.joined_at IS NULL AND i.left_at IS NULL AND i.group_link_sent_at IS NULL
  AND i.zalo_add_state IS NULL AND i.zalo_add_at IS NULL
  AND NOT EXISTS (SELECT 1 FROM zalo_group_add_attempt a WHERE a.invitation_id = i.id);
