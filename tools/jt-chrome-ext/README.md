# Extension Chrome: nhập đơn J&T vào adh

Extension lấy file Excel **đơn hàng** và file **đối soát** từ cửa sổ J&T mà bạn đã đăng nhập sẵn trong Chrome, rồi nhập vào adh. Bạn đăng nhập tài khoản admin adh ngay trong extension.

**Nguyên tắc an toàn:**
- **Đăng nhập J&T:** nếu bạn lưu tài khoản J&T trong extension, nó tự điền đăng nhập; nếu J&T hỏi OTP, nó đọc mã từ tab Gmail đã đăng nhập (xem mục "Tự đăng nhập J&T"). Nếu không lưu, bạn tự đăng nhập J&T trong một tab Chrome như trước.
- **Captcha: extension không né và không giải.** J&T hiện captcha trượt ghép hình thì extension dừng, giữ tab J&T và gửi thông báo Chrome để bạn tự trượt, rồi chạy lại.
- Tài khoản J&T và (nếu bạn tích "Nhớ tài khoản") tài khoản adh chỉ nằm trong bộ nhớ riêng của extension trên máy này (`chrome.storage.local`), không gửi đi đâu ngoài chính J&T và adh, không có trên máy chủ adh. Nút "Xóa tài khoản đã lưu" xóa sạch. Ai dùng được hồ sơ Chrome này thì có thể xem được chúng.
- Trên J&T nó chỉ gõ hai ô ngày "Thời gian tạo", bấm **Tra cứu**, **Tải xuống**, mở ngăn **Trung tâm tải xuống** và bấm **Tải về** của đúng dòng vừa tạo (tuyệt đối không bấm **Xóa**). Không sửa, hủy hay in đơn. Với đối soát có hai cách: "Tự lấy" (nó chỉ bấm **Tra cứu** và **Tải về** trên trang Dòng tiền, xem mục dưới) hoặc bạn tự bấm "Tải về", nó chỉ nhận file.
- Chạy tay thì **luôn có bước xem trước và bạn bấm "Xác nhận nhập vào adh"**. Chạy theo lịch thì tự xác nhận **chỉ khi bản xem trước sạch** (có dòng hợp lệ, 0 dòng lỗi, không trạng thái chưa rõ nghĩa, không chạm giới hạn 500 đơn, không dòng trùng); không sạch thì để nguyên bản xem trước và báo bạn.
- Dữ liệu khách (file Excel) chỉ nằm trong bộ nhớ của tab bảng điều khiển rồi bị bỏ. Nếu Chrome lỡ lưu file J&T xuống thư mục Tải xuống thì extension xóa file đó.
- Lịch hằng ngày dùng `chrome.alarms`: chỉ chạy khi Chrome đang mở (đang đóng thì chạy lúc mở lại).
- Không cần sửa backend adh: extension dùng đúng các trang adh đang có (`/login`, `/imports`, `/imports/settlement`).

## Cài đặt (một lần)

1. Mở `chrome://extensions`, bật **Chế độ dành cho nhà phát triển**.
2. Bấm **Tải tiện ích đã giải nén** và chọn thư mục `tools/jt-chrome-ext`.
3. Bấm biểu tượng ghim extension "ADH: nhập đơn J&T" cho tiện. Bấm vào nó thì mở bảng điều khiển trong một tab.

Địa chỉ adh mặc định là `https://adh.43-134-105-89.sslip.io`. Đổi sang địa chỉ khác (ví dụ tên miền thật sau này) ở ô "Địa chỉ adh" rồi bấm Lưu; Chrome sẽ hỏi quyền cho đúng địa chỉ đó.

## Chạy trong cửa sổ ẩn danh

Extension dùng chung giữa cửa sổ thường và cửa sổ ẩn danh (`"incognito": "spanning"`), nhưng Chrome bắt **bạn tự bật quyền**: vào `chrome://extensions`, bấm **Chi tiết** ở "ADH: nhập đơn J&T", gạt **Cho phép ở chế độ ẩn danh**. Lưu ý:
- Cửa sổ ẩn danh có kho cookie riêng và **mất hết khi đóng**: đăng nhập adh và J&T trong cửa sổ ẩn danh sẽ mất, nên mỗi lần mở lại phải đăng nhập (và có thể gặp OTP, captcha) lại. Tài khoản đã lưu trong extension thì vẫn còn (dùng chung).
- Lịch hằng ngày cần Chrome đang mở; nó mở bảng điều khiển trong cửa sổ thường, không trong cửa sổ ẩn danh. Muốn tránh captcha, nên dùng một hồ sơ Chrome thường cho J&T thay vì ẩn danh.
- Gmail: nếu bạn muốn lấy OTP từ Gmail trong cửa sổ ẩn danh thì Gmail phải đăng nhập trong chính cửa sổ đó; tab Gmail extension tự mở theo cửa sổ nơi bảng điều khiển đang chạy.

## Nhập đơn hàng

1. Đăng nhập J&T (`khachhang.jtexpress.vn`) trong một tab Chrome.
2. Mở bảng điều khiển, đăng nhập admin adh.
3. Tab **Đơn hàng**, bấm **Lấy file từ J&T và xem trước**. Extension đọc khoảng ngày adh gợi ý (hoặc khoảng bạn tự chọn), chia nhỏ nếu quá 31 ngày, gõ ngày, tìm kiếm, kiểm tra số đơn khớp nút **Tải xuống (N)**, bấm nút đó, chờ file làm xong ở **Trung tâm tải xuống** (J&T xuất file theo hai bước từ 02/01/2027), bấm **Tải về** đúng dòng mới và tải các file lên adh.
   - Khoảng nào vượt 500 đơn thì tự chia đôi khoảng ngày.
   - Nếu không tự gõ được ngày trên J&T, extension báo trong nhật ký và chờ tối đa 3 phút để bạn tự chọn "Thời gian tạo" và bấm Tra cứu.
4. Đọc bảng xem trước (tổng dòng, hợp lệ, đơn mới, đã có, đổi trạng thái, lỗi, trạng thái chưa rõ nghĩa), rồi bấm **Xác nhận nhập vào adh** hoặc **Hủy**.

File xuất đơn được lấy ngay trong trang J&T, không rơi xuống thư mục Tải xuống. Extension chỉ lấy link của tên miền `jtexpress.vn`; link ở tên miền khác thì dừng và báo tên miền. Trước mỗi lần đọc, extension kiểm tab J&T còn ở J&T; tab đã sang trang khác thì dừng và nói tên miền, không xin thêm quyền.

Extension dừng và báo lỗi (không nhập thiếu) khi: J&T đưa về trang đăng nhập, bộ lọc không phải "Thời gian tạo", số đơn không khớp nút Tải xuống, adh chưa đoán được cột bắt buộc.

## Tự đăng nhập J&T (OTP từ Gmail)

1. Trong bảng điều khiển, mục **Tài khoản J&T và lịch tự động**: nhập tài khoản và mật khẩu J&T, bấm **Lưu cài đặt**.
2. Đăng nhập Gmail nhận OTP trong cùng Chrome (cùng hồ sơ); không cần là tài khoản đầu tiên. Ô **Gmail nhận OTP** quyết định hộp thư được mở: để trống thì extension tự ghi nhớ email của tài khoản J&T trong lần chạy đầu tiên mà J&T đang đăng nhập. Mở không đúng hộp thư đó thì extension dừng, không đọc thư. Ô **Tìm thư OTP** là câu tìm Gmail mặc định `(jtexpress OR "J&T") newer_than:1d`; sửa nếu thư OTP của J&T có người gửi khác.
3. Khi chạy (tay hoặc theo lịch) mà tab J&T chưa đăng nhập: extension chụp danh sách thư Gmail hiện có, điền đăng nhập J&T, chờ thư OTP **mới** (tối đa 2 phút, tự tải lại Gmail), lấy dãy 4 đến 8 chữ số, điền vào J&T. Trong lúc đọc, tab Gmail được đưa lên trước vài giây rồi trả lại (Gmail ở tab nền tải chậm, mã chỉ sống 90 giây); mã đã điền không bị điền lại. Điền xong, extension chờ J&T xử lý (tối đa 30 giây, J&T hay chuyển trang chậm) trước khi tính là bị từ chối; trong lúc chờ mã mới, nó nhìn tab J&T giữa các lần tải lại Gmail (khoảng 10 giây một lần) và dừng ngay khi J&T đã qua bước OTP. Nhật ký ghi lý do từng bước (số lần tải lại Gmail, J&T nhận hay chưa phản hồi). Nó chỉ đọc tiêu đề và đoạn trích của vài thư đầu danh sách tìm kiếm, không mở, gửi, xóa hay đánh dấu thư.
4. **Gặp captcha trượt ghép hình thì dừng**, đưa tab J&T lên trước và gửi thông báo. Bạn trượt tay rồi bấm chạy lại.

Trình duyệt báo "Tabs cannot be edited right now" (đang có người kéo hoặc giữ tab) thì extension tự chờ và thử lại khoảng 15 giây; đừng kéo tab trong lúc chạy.

Extension cũng dừng và báo (không thử mãi) khi: sai mật khẩu sau 2 lần, OTP không được chấp nhận sau 2 lần, không thấy thư OTP sau 2 phút, hoặc không nhận ra trang J&T (khi đó nhật ký in cấu trúc ô nhập, không có giá trị, để dễ chỉnh).

## Đồng bộ hằng ngày

1. Đăng xuất adh rồi đăng nhập lại với ô **Nhớ tài khoản** được tích (phiên adh hết sau khoảng 30 phút không dùng, nên lịch phải tự đăng nhập lại; mật khẩu admin được lưu trong bộ nhớ riêng của extension).
2. Tích **Tự đồng bộ đơn J&T lúc**, chọn giờ (mặc định 07:30), bấm **Lưu cài đặt**.
3. Đến giờ, extension mở một tab bảng điều khiển ở chế độ tự động, làm cả quy trình (adh, J&T, xuất, tải lên, xem trước). Bản xem trước sạch thì tự nhập và đóng tab; không sạch hoặc cần người (captcha, OTP…) thì tab ở lại và có thông báo. Kết quả lần gần nhất hiện ngay trong khung cài đặt. Nút **Chạy thử ngay như tự động** chạy đúng quy trình đó ngay bây giờ.
4. Chrome phải đang mở vào giờ đã hẹn (đang đóng thì chạy khi mở lại). Một ngày chỉ chạy lại nếu lần trước chưa thành công trong 6 giờ.

Khi bạn cập nhật extension và manifest thêm quyền mới (Gmail, hẹn giờ, thông báo), Chrome có thể tắt extension chờ bạn bật lại ở `chrome://extensions`.

## Nhập file đối soát

### Cách 1: extension tự lấy từ J&T (khuyên dùng)

Dùng tab J&T **đã đăng nhập sẵn**. Extension không lưu mật khẩu cho việc này, không đăng nhập hộ; gặp trang đăng nhập, OTP hay captcha thì **dừng, đưa tab J&T lên trước và báo bạn tự xử lý** (không né, không giải captcha).

1. Tab **Đối soát**, mục "Cách 1": kiểm tra ngày bắt đầu (mặc định 01/06/2026) và ngày kết thúc (mặc định hôm nay).
2. Bấm **Tự lấy đối soát từ J&T và xem trước**. Extension chuyển tab J&T tới Dòng tiền > Lịch sử đối soát, đọc danh sách các kỳ trong khoảng đó (J&T chỉ cho lọc tối đa 31 ngày nên nó chia thành các khoảng 28 ngày gối nhau 4 ngày), chỉ tải các kỳ **adh chưa có**, và bắt file trong bộ nhớ (không lưu xuống ổ đĩa).
3. File được gửi lên adh theo lô 10 file (máy chủ web từ chối khi một lần gửi quá nhiều file). Mỗi lô dừng ở bản xem trước: kiểm tra rồi bấm **Xác nhận nhập vào adh**, rồi bấm lại nút tự lấy để nhập lô tiếp theo (kỳ đã nhập sẽ không tải lại). Tích "Tự xác nhận nhập nếu bản xem trước sạch" nếu muốn nó chạy hết các lô một mạch; bản xem trước không sạch thì nó vẫn dừng.
4. Ô **Nhập lại cả các kỳ adh đã có**: chỉ tích khi cần nhập lại các kỳ đã nhập (ví dụ sau khi adh sửa lỗi đọc ngày ký nhận ngày 18/12/2026); kỳ cũ được thay bằng bản mới.
5. J&T đôi lúc tải bảng rất chậm: extension chờ tới khoảng 90 giây, rồi nghỉ và thử lại tối đa 4 lần (lần 3 trở đi tải lại trang Dòng tiền) và nghỉ 2 giây giữa các khoảng. Nếu vẫn hỏng thì dừng báo lỗi; các file đã lấy được vẫn giữ trong bảng điều khiển (đừng đóng), chờ ít phút rồi bấm lại: nó tiếp tục từ chỗ dở, không tải lại các file đã có.
6. Bản xem trước cho biết "N đơn sẽ được đổi thành Giao thành công theo file đối soát": đó là những khách được gỡ cờ "Cần kiểm tra" nhờ đối soát.

### Cách 2: bạn tự bấm "Tải về"

1. Tab **Đối soát**: bấm **Bắt đầu nhận file**.
2. Trong J&T vào Dòng tiền > Lịch sử đối soát, bấm **Tải về** ở từng kỳ adh còn thiếu (adh cho biết kỳ mới nhất đã nhập).
3. Bấm **Dừng nhận**, rồi **Tải lên và xem trước**, kiểm tra và bấm **Xác nhận nhập vào adh**.

Chỉ nhận file có tên dạng `<mã khách>-yyyyMMdd-MMdd.xlsx`; file khác bị bỏ qua.

## Trạng thái kiểm chứng (đọc kỹ)

- **Đã kiểm thử tự động** (`npm test`, 46 test): các hàm ngày tháng, chia khoảng, đọc số đơn; toàn bộ luồng với adh (đăng nhập có CSRF, tải lên, bước chọn cột, xem trước, xác nhận, đối soát, chặn form gửi đi máy chủ lạ) trên máy chủ giả mô phỏng HTML adh.
- **Đã thử trên J&T thật ngày 02/12/2026** (trang đơn hàng, bằng chính mã chạy trong tab J&T): bộ chọn `input.ccmvn-range-input`, `button.ccmvn-button--green` và "Hiển thị: N đơn hàng" khớp; gõ ngày bằng sự kiện giả lập được ô ngày của J&T nhận (20/11 đến 25/11 ra 7 đơn, nút `Xuất (7)`); J&T tạo file xuất bằng Blob trong trang rồi bấm một liên kết có thuộc tính `download`, bộ bắt file bắt được đúng file (xlsx, 7 đơn). Phát hiện khi thử: nút tìm trên J&T nay tên là **"Tra cứu"** (không còn "Tìm kiếm"), đã sửa.
- **08/12/2026:** J&T đổi tên nút "Xuất (N)" thành **"Tải xuống (N)"**. Extension nay tìm nút theo chữ (nhận cả hai tên), không theo lớp CSS; đã kiểm trên J&T thật qua Microsoft Edge (17/11 đến 08/12, 45 đơn, nhận file xlsx).
- **Tự đăng nhập, OTP Gmail và lịch hằng ngày chưa chạy thật.** Đã kiểm tra: hàm nhận diện trang J&T trả đúng trạng thái "đã đăng nhập" trên trang thật, và widget captcha của J&T (Tencent) luôn có sẵn nhưng ẩn nên chỉ tính là captcha khi đang hiện trên màn hình; các hàm đọc OTP, quyết định tự xác nhận và tính giờ chạy có test. Chưa kiểm chứng: dạng trang đăng nhập và trang OTP của J&T, cách Gmail dựng danh sách thư (bộ chọn `tr.zA`, `.bog`, `.y2`, `.xW`), và báo thức chạy khi Chrome mở lúc đến giờ. Lần chạy đầu hãy mở bảng điều khiển, bấm **Chạy thử ngay như tự động** khi đang có mặt và đọc nhật ký.
- **Đã chạy trọn một vòng đơn hàng trong extension đã cài ngày 02/12/2026** (36 đơn từ J&T thật nhập vào adh thật).
- **Tự lấy đối soát đã thử trên J&T thật và adh thật ngày 18/12/2026** (Edge, đã đăng nhập sẵn; chỉ bước xem trước, chưa nhập): chọn khoảng ngày trên lịch "Chu kỳ đối soát" bằng cách bấm chọn ngày, bấm Tra cứu, lật trang, bấm Tải về từng kỳ và bắt file Blob không lưu xuống đĩa: quét 01/06 đến 18/12/2026 ra 75 kỳ (từ 29/06/2026), 0 lỗi; gửi lên adh 10 file một lô thì được xem trước, 60 file một lần bị máy chủ từ chối (HTTP 413). Chưa kiểm chứng: bước xác nhận nhập tự động qua nhiều lô, và hành vi khi J&T đòi OTP/captcha giữa chừng (chỉ có test cho nhánh dừng).
- Gặp lỗi thì đọc nhật ký ở cuối bảng điều khiển và báo lại để chỉnh.

## Phát triển

```powershell
cd tools\jt-chrome-ext
npm install
npm test
```

Extension không cần build: sửa file rồi bấm nút tải lại ở `chrome://extensions`. `lib/jt-page.js` chứa các hàm chạy trong tab J&T (mỗi hàm phải tự đủ), `lib/adh-client.js` làm việc với adh, `panel.js` điều phối.
