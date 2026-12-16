-- Bỏ con số "giảm 10% so với TikTok" khỏi các câu MẶC ĐỊNH đang lưu (rà soát 15/12/2026, việc 12, chủ dự án duyệt 16/12/2026).
-- Khách được mời vốn mua ngoài sàn nên "rẻ hơn TikTok 10%" chưa chắc đúng; tin chỉ nói "có ưu đãi riêng" cho tới khi có mức ưu đãi thật.
-- Chỉ đổi giá trị ĐÚNG BẰNG câu mặc định cũ. Câu chủ shop đã tự sửa giữ nguyên. Chiến dịch đã gửi cho ít nhất một khách giữ nguyên
-- mẫu (như V48) để tin đã gửi và tin sắp gửi không lệch nhau. Mọi giá trị cũ được sao lưu vào template_backup trước khi đổi.

INSERT INTO template_backup (kind, ref_id, old_value)
SELECT 'campaign_tin_1_10pct', k.id, k.message_template
FROM invitation_campaign k
WHERE k.message_template = E'Dạ em chào bác {ten}, em bên shop áo điều hòa Minh Hiệp ạ.\nBác từng mua áo bên em nên em mời bác vào nhóm khách hàng: mua trong nhóm giảm 10% so với TikTok, miễn ship ạ.\nBác bấm "Chấp nhận" lời mời kết bạn của em, em thêm bác vào nhóm liền ạ. Bác chưa cần thì cứ bỏ qua nhé.'
  AND NOT EXISTS (SELECT 1 FROM invitation i WHERE i.campaign_id = k.id AND i.sent_at IS NOT NULL);

UPDATE invitation_campaign k
SET message_template = E'Dạ em chào bác {ten}, em bên shop áo điều hòa Minh Hiệp ạ.\nBác từng mua áo bên em nên em mời bác vào nhóm khách hàng: mua trong nhóm có ưu đãi riêng, miễn ship ạ.\nBác bấm "Chấp nhận" lời mời kết bạn của em, em thêm bác vào nhóm liền ạ. Bác chưa cần thì cứ bỏ qua nhé.'
WHERE k.message_template = E'Dạ em chào bác {ten}, em bên shop áo điều hòa Minh Hiệp ạ.\nBác từng mua áo bên em nên em mời bác vào nhóm khách hàng: mua trong nhóm giảm 10% so với TikTok, miễn ship ạ.\nBác bấm "Chấp nhận" lời mời kết bạn của em, em thêm bác vào nhóm liền ạ. Bác chưa cần thì cứ bỏ qua nhé.'
  AND NOT EXISTS (SELECT 1 FROM invitation i WHERE i.campaign_id = k.id AND i.sent_at IS NOT NULL);

-- Cài đặt đang lưu đúng bằng câu mặc định cũ: sao lưu rồi xóa để hệ thống dùng câu mặc định mới (không có con số).
INSERT INTO template_backup (kind, ref_id, old_value)
SELECT 'setting_' || key, NULL, value FROM app_setting
WHERE (key = 'invite.template' AND value = E'Dạ em chào bác {ten}, em bên shop áo điều hòa Minh Hiệp ạ.\nBác từng mua áo bên em nên em mời bác vào nhóm khách hàng: mua trong nhóm giảm 10% so với TikTok, miễn ship ạ.\nBác bấm "Chấp nhận" lời mời kết bạn của em, em thêm bác vào nhóm liền ạ. Bác chưa cần thì cứ bỏ qua nhé.')
   OR (key = 'zalo.group.welcome_text' AND value = E'Dạ em là trợ lý AI của shop áo điều hòa Minh Hiệp, chào mừng cả nhà vào nhóm ạ.\nMua áo điều hòa và phụ kiện trong nhóm được giảm 10% so với TikTok, miễn ship ạ. Cả nhà cần hướng dẫn dùng áo thì cứ nhắn vào nhóm nhé.\nCả nhà xem sản phẩm ở gian hàng của shop: {link}')
   OR (key = 'reply.info.offer' AND value = 'Khách mua trực tiếp qua nhóm Zalo được giảm 10% so với giá bán trên TikTok và được miễn phí ship.')
   OR (key = 'reply.info.why' AND value = 'Trên TikTok cửa hàng phải trả phí sàn, nên khi khách mua trực tiếp qua Zalo, cửa hàng nhường lại 10% cho khách. Mua trên TikTok cũng khó thao tác hơn. Liên hệ bảo hành trực tiếp qua Zalo cũng thuận tiện hơn.');

DELETE FROM app_setting
WHERE (key = 'invite.template' AND value = E'Dạ em chào bác {ten}, em bên shop áo điều hòa Minh Hiệp ạ.\nBác từng mua áo bên em nên em mời bác vào nhóm khách hàng: mua trong nhóm giảm 10% so với TikTok, miễn ship ạ.\nBác bấm "Chấp nhận" lời mời kết bạn của em, em thêm bác vào nhóm liền ạ. Bác chưa cần thì cứ bỏ qua nhé.')
   OR (key = 'zalo.group.welcome_text' AND value = E'Dạ em là trợ lý AI của shop áo điều hòa Minh Hiệp, chào mừng cả nhà vào nhóm ạ.\nMua áo điều hòa và phụ kiện trong nhóm được giảm 10% so với TikTok, miễn ship ạ. Cả nhà cần hướng dẫn dùng áo thì cứ nhắn vào nhóm nhé.\nCả nhà xem sản phẩm ở gian hàng của shop: {link}')
   OR (key = 'reply.info.offer' AND value = 'Khách mua trực tiếp qua nhóm Zalo được giảm 10% so với giá bán trên TikTok và được miễn phí ship.')
   OR (key = 'reply.info.why' AND value = 'Trên TikTok cửa hàng phải trả phí sàn, nên khi khách mua trực tiếp qua Zalo, cửa hàng nhường lại 10% cho khách. Mua trên TikTok cũng khó thao tác hơn. Liên hệ bảo hành trực tiếp qua Zalo cũng thuận tiện hơn.');