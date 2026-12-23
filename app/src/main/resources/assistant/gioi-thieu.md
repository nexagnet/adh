# adh là gì

adh là trang quản trị của một cửa hàng bán áo điều hòa và phụ kiện (có pin). Việc chính: nhập đơn từ file của J&T và Viettel Post, gom thành
danh sách khách đã mua, rồi dùng tài khoản Zalo phụ nhắn mời khách vào nhóm Zalo theo khu vực và trả lời tin riêng của khách lúc mời.

# Đường đi của một khách

1. Đơn được nhập từ file. Khách có đơn giao thành công được phân loại.
2. Khách đủ điều kiện nhận Tin 1 (lời mời), mỗi khách một lần. Có thể kèm lời mời kết bạn Zalo.
3. Khách đồng ý kết bạn thì được thêm vào nhóm Zalo theo khu vực.
4. Khách từ chối thì không bao giờ được nhắn lại.

# Thuật ngữ trong số liệu

- invited: khách đã được gửi Tin 1. invitedWeek: trong 7 ngày qua.
- friended: khách đã kết bạn. joined: khách đã vào nhóm. Tỉ lệ phần trăm tính trên invited.
- friendRequestUnknown, unknownMessages: đã gọi Zalo nhưng không rõ kết quả. Hệ thống không tự gửi lại để tránh nhắn trùng.
- tin1Failed: Tin 1 gửi không thành công.
- Counts: total là tổng số tin, bad là số tin không thành công.
- PERSON_ERROR: lỗi riêng của khách đó (chặn người lạ, không tìm thấy tài khoản), không phải lỗi hệ thống.
- Loại tin: INVITE là Tin 1, FRIEND là lời mời kết bạn, REPLY là câu trợ lý AI trả lời khách, FOLLOWUP2 và FOLLOWUP3 là tin nhắc.
- accountId: số thứ tự tài khoản Zalo phụ (1, 2). accountId 0 là tổng các tài khoản.
- deputies: việc đặt phó nhóm trong các nhóm tự tạo 30 ngày qua.
- alerts: cảnh báo đang mở. CRITICAL là khẩn.
- khachCanKiemTra: khách có dữ liệu mâu thuẫn, cần người xem trước khi được mời.
- trangThaiLa: số trạng thái đơn trong file mà adh chưa hiểu.
- Đơn có trạng thái UNKNOWN: chưa ghép được trạng thái của hãng với trạng thái của adh.

# Cách đọc cho đúng

- Mọi số là số đếm tại giờ ghi ở layLuc. Khi trả lời, nói rõ giờ lấy số.
- Nhóm khách và chiến dịch dưới 10 khách bị ẩn, chỉ báo có bao nhiêu nhóm bị ẩn. Đừng đoán số của nhóm bị ẩn.
- Chiến dịch chỉ có số thứ tự trong tuần (thuTu), không có tên. Muốn biết tên thì chủ shop mở /weekly-summary, bảng chiến dịch ở đó cùng thứ tự.
- Số thử và tin chạy thử không được tính vào số khách và phễu.
- Đơn J&T và đơn TikTok là hai tập khác nhau, không cộng hay ghép với nhau.
- adh không có giá bán, giá vốn, phí sàn TikTok hay tồn kho. Được hỏi thì nói là adh không có.
- Không có số thì nói không có, không đoán.

# Trợ lý không làm được gì

API này chỉ đọc. Không gửi tin, không bật tắt gì, không sửa dữ liệu, không xem được từng khách. Việc cần làm thì chỉ người dùng tới trang adh:
/zalo (tài khoản Zalo), /campaigns (chiến dịch), /imports (nhập đơn), /status-mappings (trạng thái đơn), /zalo/chat (tin nhắn khách), /health-report (sức khỏe).
