-- Khách đã đánh dấu "đã kết bạn" nhưng thiếu zalo_uid thì không bao giờ vào hàng chờ nhóm (hàng chờ đòi zalo_uid).
-- Mã người nhận Tin 1 đã có ở zalo_target_uid: điền lại từ chính dữ liệu đã có, không gọi Zalo, không nhắn gì, không xóa gì.
-- Chỉ điền khi mã đó chưa gắn cho lời mời nào khác của cùng tài khoản và chưa bị hai lời mời tranh nhau (giữ lời mời nhỏ nhất).
UPDATE invitation i SET zalo_uid = i.zalo_target_uid
WHERE i.status = 'FRIENDED' AND i.zalo_uid IS NULL AND i.zalo_target_uid IS NOT NULL
  AND i.zalo_target_uid ~ '^[0-9]{1,32}$'
  AND i.group_id IS NULL AND i.friended_at IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM invitation o WHERE o.account_id = i.account_id AND o.zalo_uid = i.zalo_target_uid)
  AND NOT EXISTS (SELECT 1 FROM invitation d WHERE d.id < i.id AND d.account_id = i.account_id
                  AND d.status = 'FRIENDED' AND d.zalo_uid IS NULL AND d.zalo_target_uid = i.zalo_target_uid
                  AND d.group_id IS NULL AND d.friended_at IS NOT NULL);
