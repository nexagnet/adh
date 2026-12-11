# Extension Chrome: đồng bộ đơn TikTok vào adh

Extension lấy file **đơn hàng** từ TikTok Seller Center (`seller-vn.tiktok.com`) mà bạn đã đăng nhập sẵn trong Chrome, **bỏ hết cột người mua ngay trong trình duyệt**, rồi nhập vào adh (trang `/imports/tiktok`) để adh biết mỗi vận đơn mua sản phẩm nào và phân nhóm hàng (áo điều hòa, pin, phụ kiện) cho khách. Đây là "phương án C" của [HUONG-DAN-NHAP-DON-TIKTOK.md](../../docs/HUONG-DAN-NHAP-DON-TIKTOK.md); nó chỉ tự động hóa đúng việc bạn đang làm tay (bấm Xuất, tải file, tải lên adh).

**Phạm vi:** phục vụ phân nhóm hàng cho việc mời khách vào nhóm (đúng [PHAM-VI.md](../../docs/PHAM-VI.md)). Không tạo đơn, không đọc hay lưu người mua, không đồng bộ giá, tồn kho hay mô tả sản phẩm.

## Nguyên tắc an toàn
- **Không đăng nhập hộ, không lưu mật khẩu TikTok.** Chưa đăng nhập, TikTok hỏi mã xác minh hoặc hiện captcha thì extension dừng, đưa tab TikTok lên trước, báo bằng thông báo Chrome và chờ bạn tự xử lý (tối đa 5 phút). **Không né, không giải captcha.**
- **Dữ liệu người mua không rời trình duyệt.** File TikTok có tên, số điện thoại, địa chỉ người mua. Extension đọc file (CSV hoặc xlsx) trong bộ nhớ của tab bảng điều khiển và chỉ giữ bốn cột adh cần: **Mã vận đơn, Tên sản phẩm, SKU, Phân loại hàng**. Cột người mua không bao giờ được gửi tới adh. Không đọc được file hoặc không nhận ra cột thì dừng và **không** gửi file gốc.
- Nếu Chrome lỡ lưu file đơn xuống thư mục Tải xuống, extension xóa file đó sau khi lấy xong.
- Trên TikTok nó chỉ bấm vài nút theo chữ trên nút: **Xuất** (trang Đơn hàng), nút xác nhận trong hộp thoại xuất, **Tải xuống** trong hộp thoại/ngăn xuất. Bấm cách nhau vài giây, không đọc nội dung bảng đơn, không gọi API riêng của TikTok, không tạo/sửa/hủy/in đơn.
- Tài khoản adh chỉ được lưu (trong `chrome.storage.local` của extension, không đi đâu khác) khi bạn tích "Nhớ tài khoản", để lịch hằng ngày tự đăng nhập adh. Nút "Xóa tài khoản adh đã lưu" xóa sạch.
- Chạy tay thì **luôn có bước xem trước và bạn bấm "Xác nhận nhập vào adh"**. Chạy theo lịch thì tự xác nhận **chỉ khi bản xem trước sạch** (có dòng hợp lệ, 0 dòng lỗi); không sạch thì để nguyên bản xem trước và báo bạn.
- Nhập lại đơn đã có không bị trùng (adh ghi đè theo mã vận đơn và sản phẩm), nên chạy chồng khoảng ngày là an toàn.
- Không cần sửa backend adh: extension dùng đúng các trang adh đang có (`/login`, `/imports/tiktok`).

## Cài đặt (một lần)
1. Mở `chrome://extensions`, bật **Chế độ dành cho nhà phát triển**.
2. **Tải tiện ích đã giải nén**, chọn thư mục `tools/tiktok-chrome-ext`. (Chạy được cùng lúc với extension J&T; hai cái độc lập.)
3. Ghim "ADH: đồng bộ đơn TikTok"; bấm vào thì mở bảng điều khiển. Địa chỉ adh đổi được ở ô "Địa chỉ adh".
4. Cửa sổ ẩn danh: giống extension J&T (README ở `../jt-chrome-ext`); nên dùng hồ sơ Chrome thường để khỏi phải đăng nhập TikTok lại mỗi lần.

## Dùng
1. Đăng nhập `seller-vn.tiktok.com` trong Chrome.
2. Mở bảng điều khiển, đăng nhập adh, bấm **Lấy đơn từ TikTok và xem trước**. Extension mở trang Đơn hàng, bấm Xuất (và xác nhận, Tải xuống nếu có), chờ file, bỏ cột người mua, tải lên adh và hiện bản xem trước.
3. Đọc bản xem trước, bấm **Xác nhận nhập vào adh**. Rồi vào **Nhóm hàng** của adh gán nhóm cho sản phẩm mới.
4. **Khoảng ngày:** extension không đổi bộ lọc ngày của TikTok, nên khoảng ngày là khoảng TikTok đang để sẵn khi bấm Xuất. Lần đầu cần nhiều tháng: bỏ tích "Tự bấm nút Xuất..." (hoặc tự chọn khoảng ngày trong hộp thoại Xuất khi extension đang chờ file); extension vẫn nhận file và bỏ cột người mua giúp bạn.
5. Nếu thấy thông báo "Cho phép đọc file tải về": TikTok trả file ở một địa chỉ lưu file riêng; bấm nút đó để cho phép extension đọc file từ đúng địa chỉ ấy (một lần), rồi chạy lại.

## Lịch tự động
Tích **Tự đồng bộ đơn TikTok lúc** (mặc định 07:45), cần đã lưu tài khoản adh (đăng nhập adh với ô "Nhớ tài khoản"). Chrome phải đang mở lúc đó (đang đóng thì chạy lúc mở lại). Mỗi ngày chỉ chạy lại nếu lần trước chưa thành công trong 6 giờ. Nút **Chạy thử ngay như tự động** chạy đúng quy trình đó ngay.

## Trạng thái kiểm chứng (đọc kỹ)
- **Đã kiểm thử tự động** (`npm test`, 32 test, không nối TikTok hay adh thật): đọc CSV và xlsx, bỏ cột người mua (kiểm là không còn tên, số điện thoại, địa chỉ giả trong kết quả), đoán cột, luồng tải lên/chọn cột/xem trước/xác nhận với adh giả (có CSRF, chặn form gửi đi máy chủ lạ), nhận trạng thái trang (đăng nhập, captcha, xác minh) và bấm nút theo chữ trên DOM giả, bộ bắt file tải về.
- **CHƯA chạy trên Seller Center thật.** Chưa biết chắc: tên nút và hộp thoại xuất hiện nay, hộp thoại có bắt chọn khoảng ngày/loại đơn hay không, file trả về dạng Blob hay đường dẫn tải, tên cột trong file. Vì vậy: (1) nút nào không tìm thấy thì extension ghi các nút đang thấy vào nhật ký (chỉ chữ ngắn trên nút, không có nội dung đơn) và chuyển sang chờ bạn tự bấm; (2) lúc tự chạy mà không thấy nút Xuất thì dừng và báo. **Lần đầu hãy ngồi cạnh, bấm "Lấy đơn từ TikTok" và đọc nhật ký**, rồi báo lại để chỉnh tên nút. Hướng dẫn tay ở `docs/HUONG-DAN-NHAP-DON-TIKTOK.md` vẫn dùng được song song.

## Phát triển
```powershell
cd tools\tiktok-chrome-ext
npm install
npm test
```
Không cần build: sửa file rồi bấm nút tải lại ở `chrome://extensions`. `lib/seller-page.js` chứa các hàm chạy trong tab TikTok (mỗi hàm phải tự đủ), `lib/xlsx.js` đọc xlsx, `lib/util.js` đoán cột và bỏ cột người mua, `lib/adh-client.js` làm việc với adh, `panel.js` điều phối.
