# Jev cho dữ liệu đơn hàng: bốn gợi ý, người xác nhận (09/12/2026)

Nguồn: báo cáo nghiên cứu Jev, các ý 3, 4, 5, 6. Dùng lớp Jev chung (`vn.shop.crm.ai.decision`: `DecisionGate`, `Decisions`, mô hình ghim phiên bản, luôn có phương án `KHONG_RO`).
**Nguyên tắc chung: Jev chỉ GỢI Ý, người bấm xác nhận mới lưu; chặt hơn Jev (ngưỡng cao, thêm chốt bằng mã); chỉ gửi chữ không có dữ liệu cá nhân.**
Tắt khi Jev tắt (`APP_JEV_ENABLED`) hoặc hết lượt; khi đó mọi thứ chạy y như trước. Không đổi phạm vi khóa ngày 05/12.

| Ý | Chỗ dùng | Gửi cho Jev | Ngưỡng và chốt thêm | Ai quyết |
|---|---|---|---|---|
| 3 | `/status-mappings`: nghĩa của trạng thái lạ | tên hãng và chữ trạng thái (đã che, tối đa 200 ký tự) | từ 0,8; "giao thành công" từ 0,9 VÀ phải có chữ chứng minh (thành công, đã giao, ký nhận...) VÀ không có chữ phủ định (không, chưa, hoàn, hủy, lỗi...) | người bấm Lưu |
| 4 | `/exchange-markers`: từ khóa nhận biết đơn đổi | từng TỪ đơn lẻ trong mã đơn, tên hàng, trạng thái (không có tên, số điện thoại, địa chỉ) | từ 0,9; chỉ xét khi đã có ít nhất 10 đơn; từ nào gặp ở quá 30% đơn thì bỏ; hiện số đơn và số khách khớp | người tick và lưu |
| 5 | `/province-guesses`: khách chưa rõ tỉnh | PHẦN ĐUÔI địa chỉ (xem dưới) | từ 0,9, không "không rõ" | người tick xác nhận |
| 6 | Nhập file: hãng đổi mẫu, thiếu cột bắt buộc | chỉ TIÊU ĐỀ cột (không có dòng dữ liệu) | từ 0,85; nhãn "AI đoán: hãy kiểm tra" ở bước ghép cột | người xem bước ghép cột rồi nhập |

## Quyết định của chủ dự án (09/12/2026, ý 5): gửi địa chỉ đã che bớt cho Jev để đoán tỉnh

Chủ dự án trả lời "có" cho câu hỏi "có gửi địa chỉ (đã che bớt) sang Jev để đoán tỉnh không". Đây là **ngoại lệ có giới hạn** của quy tắc "không gửi địa chỉ cho AI" (CLAUDE.md, mục "Luật cho mọi chỗ gọi AI"), chỉ cho việc này:

- Chỉ khi quy tắc `VnGeo` (không cần AI) bó tay.
- Chỉ gửi **phần đuôi** (`geo/ProvinceTail`): tối đa 3 cấp cuối (xã, huyện, tỉnh); BỎ số nhà, đường, phố, ngõ, tổ, tòa nhà, mọi chữ số, số điện thoại (qua `PiiMasker`); không có tên khách. Không đủ chữ thì không gọi.
- Chỉ nhận khi Jev chắc từ 0,9 và không chọn "không rõ"; còn lại giữ "chưa rõ".
- Kết quả hiện kèm nhãn "AI đoán"; người xem rồi tick xác nhận thì mới ghi tỉnh vào khách (`ProvinceGuessService.accept`), và chỉ khi khách vẫn chưa có tỉnh và địa chỉ chưa đổi. Không bao giờ ghi đè tỉnh quy tắc đã đoán được.
- Không lưu chữ địa chỉ: bảng `province_guess` (V81) chỉ giữ mã băm đuôi địa chỉ, tỉnh gợi ý, độ chắc, trạng thái (PENDING, ACCEPTED, REJECTED). Địa chỉ đổi thì mã băm đổi và gợi ý cũ không còn hiệu lực. Tính lại khu vực (`refreshProvinces`, nhập đơn mới) giữ tỉnh đã xác nhận nếu địa chỉ chưa đổi.
- Mỗi lần bấm hỏi tối đa 100 khách; mọi lượt gọi đi qua `DecisionGate` (trần lượt ngày, cầu dao).
- Cột mới đã phân loại ở `infra/analytics/setup.sql` (mã băm là `X`).

**Chưa kiểm chứng:** độ chính xác của Jev với địa chỉ tiếng Việt (nghiên cứu nói chưa có số đo nào). Hãy chạy lần đầu cho vài chục khách, tự đối chiếu với địa chỉ thật rồi mới xác nhận hàng loạt; ngưỡng 0,9 có thể phải chỉnh theo kết quả thật.

## Cải thiện quy tắc `VnGeo` đi kèm (không cần AI)

`VnGeo.VERSION` 4: thêm tên gọi thành phố lớn/quận huyện hay gặp để địa chỉ không ghi tên tỉnh vẫn nhận được (có test). Khi khởi động hệ thống tự tính lại khu vực cho khách ở phiên bản cũ (`GeoBackfill`), không đụng số điện thoại.
