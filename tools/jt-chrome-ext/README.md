# Extension Chrome: nhập đơn J&T vào adh

Extension lấy file Excel **đơn hàng** và file **đối soát** từ cửa sổ J&T mà bạn đã đăng nhập sẵn trong Chrome, rồi nhập vào adh. Bạn đăng nhập tài khoản admin adh ngay trong extension.

**Nguyên tắc an toàn (giống tool Node `jt-edge-sync`):**
- Extension **không đăng nhập J&T thay bạn**, không đọc hay lưu cookie hay mật khẩu J&T. Bạn tự đăng nhập J&T (kể cả OTP) trong một tab Chrome.
- Trên J&T nó chỉ gõ hai ô ngày "Thời gian tạo", bấm **Tra cứu** và **Xuất**. Không sửa, hủy hay in đơn. Với đối soát, bạn tự bấm "Tải về", nó chỉ nhận file.
- Mật khẩu adh chỉ gửi tới adh để đăng nhập và **không được lưu**. Chỉ lưu địa chỉ adh trong `chrome.storage.local`.
- **Luôn có bước xem trước và bạn bấm "Xác nhận nhập vào adh"** thì mới lưu. Không có chế độ tự xác nhận.
- Dữ liệu khách (file Excel) chỉ nằm trong bộ nhớ của tab bảng điều khiển rồi bị bỏ. Nếu Chrome lỡ lưu file J&T xuống thư mục Tải xuống thì extension xóa file đó.
- Không chạy nền, không hẹn giờ: chỉ làm việc khi bạn mở bảng điều khiển và bấm nút.
- Không cần sửa backend adh: extension dùng đúng các trang adh đang có (`/login`, `/imports`, `/imports/settlement`).

## Cài đặt (một lần)

1. Mở `chrome://extensions`, bật **Chế độ dành cho nhà phát triển**.
2. Bấm **Tải tiện ích đã giải nén** và chọn thư mục `tools/jt-chrome-ext`.
3. Bấm biểu tượng ghim extension "ADH: nhập đơn J&T" cho tiện. Bấm vào nó thì mở bảng điều khiển trong một tab.

Địa chỉ adh mặc định là `https://adh.43-134-105-89.sslip.io`. Đổi sang địa chỉ khác (ví dụ tên miền thật sau này) ở ô "Địa chỉ adh" rồi bấm Lưu; Chrome sẽ hỏi quyền cho đúng địa chỉ đó.

## Nhập đơn hàng

1. Đăng nhập J&T (`khachhang.jtexpress.vn`) trong một tab Chrome.
2. Mở bảng điều khiển, đăng nhập admin adh.
3. Tab **Đơn hàng**, bấm **Lấy file từ J&T và xem trước**. Extension đọc khoảng ngày adh gợi ý (hoặc khoảng bạn tự chọn), chia nhỏ nếu quá 31 ngày, gõ ngày, tìm kiếm, kiểm tra số đơn khớp nút **Xuất (N)**, bấm Xuất và tải các file lên adh.
   - Khoảng nào vượt 500 đơn thì tự chia đôi khoảng ngày.
   - Nếu không tự gõ được ngày trên J&T, extension báo trong nhật ký và chờ tối đa 3 phút để bạn tự chọn "Thời gian tạo" và bấm Tra cứu.
4. Đọc bảng xem trước (tổng dòng, hợp lệ, đơn mới, đã có, đổi trạng thái, lỗi, trạng thái chưa rõ nghĩa), rồi bấm **Xác nhận nhập vào adh** hoặc **Hủy**.

Extension dừng và báo lỗi (không nhập thiếu) khi: J&T đưa về trang đăng nhập, bộ lọc không phải "Thời gian tạo", số đơn không khớp nút Xuất, adh chưa đoán được cột bắt buộc.

## Nhập file đối soát

1. Tab **Đối soát**: bấm **Bắt đầu nhận file**.
2. Trong J&T vào Dòng tiền > Lịch sử đối soát, bấm **Tải về** ở từng kỳ adh còn thiếu (adh cho biết kỳ mới nhất đã nhập).
3. Bấm **Dừng nhận**, rồi **Tải lên và xem trước**, kiểm tra và bấm **Xác nhận nhập vào adh**.

Chỉ nhận file có tên dạng `<mã khách>-yyyyMMdd-MMdd.xlsx`; file khác bị bỏ qua.

## Trạng thái kiểm chứng (đọc kỹ)

- **Đã kiểm thử tự động** (`npm test`, 14 test): các hàm ngày tháng, chia khoảng, đọc số đơn; toàn bộ luồng với adh (đăng nhập có CSRF, tải lên, bước chọn cột, xem trước, xác nhận, đối soát, chặn form gửi đi máy chủ lạ) trên máy chủ giả mô phỏng HTML adh.
- **Đã thử trên J&T thật ngày 02/12/2026** (trang đơn hàng, bằng chính mã chạy trong tab J&T): bộ chọn `input.ccmvn-range-input`, `button.ccmvn-button--green` và "Hiển thị: N đơn hàng" khớp; gõ ngày bằng sự kiện giả lập được ô ngày của J&T nhận (20/11 đến 25/11 ra 7 đơn, nút `Xuất (7)`); J&T tạo file xuất bằng Blob trong trang rồi bấm một liên kết có thuộc tính `download`, bộ bắt file bắt được đúng file (xlsx, 7 đơn). Phát hiện khi thử: nút tìm trên J&T nay tên là **"Tra cứu"** (không còn "Tìm kiếm"), đã sửa.
- **Chưa thử trọn một vòng trong extension đã cài** (từ bảng điều khiển đến lúc nhập vào adh thật) và chưa thử tab Đối soát với J&T thật. Khi bạn chạy lần đầu, hãy đọc nhật ký và báo lại nếu có lỗi để chỉnh.

## Phát triển

```powershell
cd tools\jt-chrome-ext
npm install
npm test
```

Extension không cần build: sửa file rồi bấm nút tải lại ở `chrome://extensions`. `lib/jt-page.js` chứa các hàm chạy trong tab J&T (mỗi hàm phải tự đủ), `lib/adh-client.js` làm việc với adh, `panel.js` điều phối.
