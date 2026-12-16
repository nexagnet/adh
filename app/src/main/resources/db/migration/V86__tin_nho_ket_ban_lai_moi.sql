-- Tin nhờ khách kết bạn lại: câu mặc định mới (16/12/2026, chủ dự án thấy câu cũ khó hiểu). Chiến dịch nào đang lưu ĐÚNG câu mặc định cũ
-- (bấm lưu mà không sửa) thì xóa về rỗng để dùng câu mặc định mới. Câu đã sửa tay giữ nguyên. Sao lưu câu cũ trước khi đổi.
INSERT INTO template_backup (kind, ref_id, old_value)
SELECT 'campaign_friend_ask', k.id, k.friend_ask_template
FROM invitation_campaign k
WHERE k.friend_ask_template = 'Dạ em chưa kết bạn được với bác {ten} ạ. Bác bấm kết bạn lại với em giúp em nhé, bác đồng ý là em thêm bác vào nhóm liền ạ.';

UPDATE invitation_campaign SET friend_ask_template = NULL
WHERE friend_ask_template = 'Dạ em chưa kết bạn được với bác {ten} ạ. Bác bấm kết bạn lại với em giúp em nhé, bác đồng ý là em thêm bác vào nhóm liền ạ.';