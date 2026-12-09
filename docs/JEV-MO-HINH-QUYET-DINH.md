# Jev: mô hình quyết định (lớp gọi dùng chung)

Cập nhật 09/12/2026. Nghiên cứu gốc: `jev/nghien-cuu-jev-cho-adh-2026-12-09.md` ở thư mục dự án.

## Là gì
Jev (TypeSafe AI) không viết chữ. Mã đưa MỘT đoạn chữ đã che (`state`) cùng vài câu hỏi có kiểu: `Choice` (chọn một phương án cho trước) hoặc `Noul` (xác suất có/không). Jev trả phương án và xác suất. Nên đầu ra luôn nằm trong tập phương án mà mã đã khai, và không bao giờ bịa chữ.

## Mã (`vn.shop.crm.ai.decision`)
- `DecisionClient` (giao diện) và `JevClient` (gọi `POST /v1/systemone`).
- `DecisionGate`: cửa duy nhất để hỏi. Kiểm công tắc, trần lượt mỗi ngày, cầu dao (5 lỗi liên tiếp thì nghỉ 15 phút), che lại số điện thoại/email. Lỗi nào cũng thành "không có câu trả lời", nơi gọi phải rơi về cách cũ.
- `Question.Choice` bắt buộc có phương án `KHONG_RO` và mô tả đầy đủ cho từng phương án. `Answer.Choice.confident(min)` chỉ nhận phương án khi xác suất CỦA CHÍNH phương án đó từ ngưỡng và không phải `KHONG_RO`.
- Câu trả lời sai khuôn (thiếu câu, sai kiểu, phương án lạ, xác suất ngoài 0 đến 1) là lỗi, không bao giờ đoán hộ.

## Bật
Mặc định TẮT. Biến môi trường ở `.env` máy chủ, rồi tạo lại container app:
- `APP_JEV_ENABLED=true`
- `APP_JEV_API_KEY` (compose lấy từ `JEV_API_KEY` trong `.env` nếu không đặt). Khóa của TypeSafe gọi `api.typesafe.ai`; khóa OpenRouter (`sk-or-...`) gọi `openrouter.ai/api/alpha/decisions` (cùng cách với trang "Nhóm hàng")
- `APP_JEV_MODEL` PHẢI là bản ghim: `jev-1.14.0` (TypeSafe) hoặc `typesafe/jev-1.14` (OpenRouter); để trống thì dùng đúng hai giá trị này theo loại khóa. `jev-latest` làm app không khởi động (xác suất mỗi phiên bản khác nhau, đổi bản là phải chỉnh lại ngưỡng)
- `APP_JEV_DAILY_LIMIT` (mặc định 500, tối đa 5000)

Biến môi trường chưa được truyền vào container: cần thêm `APP_JEV_ENABLED`, `APP_JEV_API_KEY`, `APP_JEV_MODEL`, `APP_JEV_DAILY_LIMIT` (và `APP_JEV_URL` nếu cần) vào `infra/docker-compose.shared.yml` (PR riêng vì đụng infra, người gộp tay).

## Luật khi dùng
- Chỉ gửi chữ không có dữ liệu cá nhân: không số điện thoại, địa chỉ, tên khách, mã Zalo. Hiện chỉ có: chữ trạng thái của hãng vận chuyển, tiêu đề cột file, mã đơn/tên hàng đã che.
- Jev chỉ GỢI Ý; người bấm xác nhận. Không bao giờ dùng Jev để mở rộng việc gửi tin, nới cầu dao hay né phát hiện của Zalo.
- Dịch vụ ở Mỹ, không nêu thời hạn lưu dữ liệu gọi API, không có chế độ không lưu. Tiếng Việt chưa có số đo độc lập: phủ định ("không giao được") dễ bị đọc sát chữ, nên mỗi chỗ dùng phải có thêm chốt bằng mã.
- Đếm lượt nằm trong bộ nhớ (khởi động lại là đếm lại); mỗi lượt cỡ 0,00004 USD.
