-- 09/12/2026: chiến dịch có thể GHIM MỘT nhóm Zalo cố định làm đích mời. Khách của chiến dịch chỉ được thêm vào đúng nhóm này
-- (không xếp theo khu vực, không bao giờ tràn sang nhóm khác, không kích hoạt tự tạo nhóm mới). NULL = như trước (hệ thống tự xếp nhóm theo khu vực).
-- Không dùng ON DELETE SET NULL: xóa nhóm đang được ghim sẽ bị từ chối, không lặng lẽ bỏ ghim để khách rơi về nhóm khu vực.
ALTER TABLE invitation_campaign ADD COLUMN pinned_group_id BIGINT REFERENCES zalo_group (id);
