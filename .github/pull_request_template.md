## Cờ bỏ qua (Claude Code tự đánh trước khi đẩy PR; điều kiện ở CLAUDE.md mục 10)

Đổi `no` thành `yes` chỉ khi PR đủ điều kiện; để nguyên `no` thì review và CI chạy như thường.

skip-review: no
skip-ci: no

## Việc làm

Mục tiêu của PR trong một hai câu: đổi gì, vì sao, và có đổi hành vi gửi tin hay không.

## Vùng rủi ro

Đánh dấu vùng PR có đụng. Claude Action đọc mô tả này để biết chỗ cần soi kỹ.

- [ ] Cổng gửi tin và hạn mức (`ZaloMessageService`, `ZaloLink`, `SafeZaloLink`, khung giờ, khoảng nghỉ, trần mỗi ngày)
- [ ] Cầu dao và dừng khẩn cấp (`tripAndStop`, `ZaloAutoSettings`)
- [ ] Mã lỗi Zalo (`ZALO_PERSON_ERROR_CODES`, `BRIDGE_PERSON_ERROR_CODES`, mã đọc trạng thái lời mời)
- [ ] Số điện thoại, sổ từ chối, danh sách chặn, xóa dữ liệu khách
- [ ] Cấu hình máy chủ: `.env`, `infra/`, deploy, cờ `APP_ZALO_*`
- [ ] Chặn trùng và nhiều tài khoản (mỗi khách một Tin 1, khóa lease, chỉ số duy nhất, `ZaloAccountContext`)
- [ ] Migration (số cuối hiện tại: ...)
- [ ] Không đụng vùng nào ở trên

## Review backend

Đúng đắn, an toàn, xử lý lỗi, migration, test.
