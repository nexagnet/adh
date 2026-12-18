# Nhập đơn TikTok để phân loại nhóm hàng chính xác

**Chủ dự án chốt 09/12/2026 (phương án B).** Tên hàng ở file J&T/Viettel Post là chữ bố mẹ tự gõ ("áo đh", "bình pin"...), nên từ khóa cũ (`ProductGroup`) hay xếp sai vào "Phụ kiện khác". File đơn xuất từ TikTok Seller Center có tên sản phẩm và SKU thật; Adh nối nó với đơn J&T/Viettel Post bằng **mã vận đơn**.

**Phương án C (extension Chrome tự xuất file, chủ dự án yêu cầu 11/12/2026):** `tools/tiktok-chrome-ext` (xem README ở đó). Nó bấm Xuất/Tải xuống trên Seller Center đã đăng nhập, bỏ hết cột người mua ngay trong trình duyệt rồi tải lên trang này; dừng ở đăng nhập, captcha, xác minh; không lưu mật khẩu TikTok. **Chưa chạy trên Seller Center thật**, nên cách làm tay bên dưới vẫn dùng được.

## Việc của bạn: xuất file từ Seller Center
1. Đăng nhập **seller-vn.tiktok.com** trên máy tính, vào **Đơn hàng**.
2. Chọn khoảng thời gian (nên phủ các tháng đã có đơn J&T trong Adh), tab **Tất cả đơn hàng**.
3. Bấm **Xuất**, tải file (.xlsx hoặc CSV).
4. Trong Adh: **Nhập đơn, Đơn TikTok** (`/imports/tiktok`), tải file lên, kiểm tra các cột đã đoán sẵn (Mã vận đơn = *Tracking ID*, Tên sản phẩm = *Product Name*, SKU = *Seller SKU*), xem trước, xác nhận.
5. Vào **Nhóm hàng** (`/product-groups`) gán nhóm một lần cho mỗi sản phẩm (hoặc SKU).

Không cần xóa cột người mua khỏi file. Adh không đọc các cột đó.

## Hệ thống làm gì
- **Chỉ đọc bốn cột bạn chọn** (mã vận đơn, tên sản phẩm, SKU, phân loại hàng) và chỉ lưu mã vận đơn cùng thông tin sản phẩm (`tiktok_product`, `tiktok_order_item`). **Không lưu tên, số điện thoại, địa chỉ hay tài khoản người mua.** Màn chọn cột không hiện dòng mẫu của file. File gốc bị xóa nội dung ngay sau khi xác nhận.
- Nối theo mã vận đơn lúc truy vấn (không sao chép vào bảng đơn), nên nhập file TikTok trước hay sau file J&T đều được, và gán nhóm xong là bộ lọc khách dùng ngay.
- **Thứ tự ưu tiên khi phân nhóm:** (1) sản phẩm TikTok đã DUYỆT nhóm, nhưng chỉ khi **mọi** dòng hàng của vận đơn đã duyệt; (2) từ khóa cũ trên chữ bố mẹ gõ. Đơn không nối được, hoặc còn một dòng hàng chưa duyệt, dùng từ khóa cũ như trước nay.
- Gợi ý từ khóa và đề xuất của AI **không có tác dụng** cho tới khi bạn bấm "Lưu" hoặc "Duyệt". "Duyệt gợi ý từ khóa" chỉ lấy sản phẩm mà từ khóa nhận ra áo điều hòa hoặc pin.
- Không đổi cách tính khách hay số lần mua nên **không tăng `CALC_VERSION`**: nhóm hàng chỉ dùng khi lọc chiến dịch và đếm cho AI đề xuất, và tính lúc truy vấn.
- Trang "Nhóm hàng" còn liệt kê **tên hàng bố mẹ gõ đang rơi vào "Phụ kiện khác"** để nhìn ra chữ viết tắt bị bỏ sót.

## AI đề xuất nhóm (tùy chọn, tắt mặc định)
Nút "Nhờ AI đề xuất" hỏi AI cho các sản phẩm chưa gán, theo lô 25, tối đa 4 lô mỗi lần bấm. **Chỉ tên sản phẩm và phân loại hàng của shop đi cho AI**: không SKU, mã vận đơn hay dữ liệu khách. Kết quả là đề xuất chờ duyệt (có độ chắc); "Duyệt các đề xuất AI chắc chắn" lấy từ 85%.

Hai nhà cung cấp, chọn ngay ở trang "Nhóm hàng" (ô chọn nhà cung cấp, chỉ hiện nhà nào đang bật); nhà mặc định đặt bằng `APP_PRODUCT_AI_PROVIDER` ở `.env` máy chủ (không còn biến khóa riêng `APP_PRODUCT_AI_JEV_API_KEY`):
- `llm` (mặc định): DeepSeek như mọi chỗ AI khác của Adh, cần `APP_AI_ENABLED`, khóa và mô hình đã đặt, tính vào trần lượt mỗi ngày và cầu dao của `AiGate`.
- `jev`: Jev của TypeSafe AI qua lớp dùng chung với việc đọc tin đến (`vn.shop.crm.ai.decision`, xem `docs/THIET-KE-JEV-TIN-DEN.md`): cần `APP_JEV_ENABLED=true` và khóa `JEV_API_KEY` trong `infra/.env` (hoặc `APP_JEV_API_KEY`); phiên bản mô hình được ghim, có trần lượt mỗi ngày (`APP_JEV_DAILY_LIMIT`) và cầu dao chung. Mỗi sản phẩm một lượt gọi với ba câu có/không (áo điều hòa, pin, phụ kiện khác), nhóm nào có xác suất từ 0,5 thì được đề xuất. Việc phân nhóm hàng chừa lại 300 lượt mỗi ngày cho tin đến: sắp chạm mức đó thì dừng, hôm sau bấm chạy tiếp (chỉ phần chưa có kết quả được hỏi). API quyết định này còn ở bản alpha.

Mỗi đề xuất lưu tên nhà cung cấp (`ai_provider`) để so sánh hai bên trên cùng danh sách sản phẩm thật trước khi chọn. **Chưa có phép đo độ chính xác Jev so với DeepSeek trên tên hàng tiếng Việt viết tắt**; hãy so trên dữ liệu thật rồi mới tin.

Sau khi sửa `.env` hoặc compose phải tạo lại container app (cron tự deploy 10 phút làm việc này khi có bản mới của `main`; muốn ngay thì `./deploy.sh` trong `infra/`, không chạy trong khung giờ gửi 08:00 đến 22:00 nếu tránh được). Không in hay ghi khóa vào log.

## Chạy một lần cho toàn bộ tên hàng bố mẹ gõ
Ở mục "Chạy một lần" của trang "Nhóm hàng": **Xem trước** (bao nhiêu tên hàng duy nhất sẽ đi hỏi AI, chưa gửi gì), **Chạy** (nền, mỗi lần một lượt; chỉ gửi tên hàng duy nhất, không kèm khách hay vận đơn), rồi xem kết quả. Chỉ tên hàng **chưa có nhóm từ TikTok** mới được hỏi, và tên hàng có vẻ chứa số điện thoại hay thông tin cá nhân bị **bỏ qua** (không gửi, không lưu), vẫn dùng từ khóa cũ. Từ độ chắc 85% kết quả có tác dụng ngay; dưới đó chỉ có tác dụng khi bạn duyệt tay từng dòng. **Hoàn tác** cả lần chạy bất cứ lúc nào. Nên chạy sau khi đã nhập đơn TikTok và gán nhóm cho sản phẩm TikTok, vì nhóm từ TikTok thắng kết quả AI.

## Sản phẩm gian hàng TikTok: xác định bằng cách nào (18/12/2026)
Màn **Sản phẩm TikTok** (`/tiktok/products`, mục "Khác" ở menu) liệt kê sản phẩm của gian hàng, kèm nhóm hàng, số đơn, số khách và đơn gần nhất; tìm theo tên, SKU, phân loại (không phân biệt dấu), lọc theo nhóm hàng hoặc chưa gán. Chỉ để xem; gán nhóm ở «Nhóm hàng».

Hiện sản phẩm được **suy ra từ file đơn hàng** (mỗi dòng hàng có tên, SKU, phân loại), nên chỉ có sản phẩm **đã từng có đơn** trong các file đã nhập. Có ba cách khác để biết đủ sản phẩm của gian hàng:
1. **File mẫu sản phẩm của Seller Center** (không cần API): Products, Manage products, Bulk actions, Edit products, chọn sản phẩm, "Customise the template" chọn All information, Generate template, tải ở Download history. Có cả sản phẩm chưa bán được. Cột của file này chưa kiểm với tài khoản thật nên chưa viết bộ nhập; cần một file mẫu (xóa cột giá, tồn kho nếu không muốn đưa lên) để làm đúng.
2. **API TikTok Shop** (Products, chỉ đọc): cần đăng ký Seller developer và duyệt (xem ghi chú nghiên cứu 15/12); chủ dự án chưa duyệt.
3. **Extension Chrome**: đã đọc được trang Đơn hàng; trang Sản phẩm chưa làm.

## Khách TikTok (18/12/2026)
Ở bước chọn cột có phần **Khách TikTok (tùy chọn)**; chỉ khi tick «lưu danh sách khách TikTok» thì các cột người mua mới được đọc. Xem danh sách ở `/tiktok/buyers`.
- **Khóa:** số điện thoại nếu file có số **đầy đủ**; không thì ID tài khoản TikTok (cột Buyer Username, đổi sang chữ thường). Số bị che bằng dấu `*` hoặc không hợp lệ thì bỏ qua, dùng ID. Dòng không có cả hai bị bỏ qua. Đơn đã hủy (cột trạng thái chứa "cancel" hoặc "hủy") không tính. Nhập lại cùng file không trùng (khóa theo mã đơn); lần sau file có thêm số của người chỉ có ID thì bổ sung vào đúng người đó. Số và ID đang thuộc hai người khác nhau thì giữ nguyên, báo xung đột.
- **Lưu những gì:** ID TikTok, số điện thoại (khi đầy đủ), mã đơn, mã vận đơn, giờ đặt đơn. **Không lưu** tên, địa chỉ, lời nhắn. File gốc xóa nội dung sau khi xác nhận. Chủ shop xóa từng khách bằng nút «Xóa» (hệ thống không tự xóa ai).
- **Cách ly:** khách TikTok nằm ở bảng riêng (`tiktok_buyer`, `tiktok_buyer_order`), không bao giờ vào danh sách mời, chiến dịch, tự nhận hay tin Zalo, và không nối với khách J&T/Viettel Post kể cả khi trùng số điện thoại. `TikTokBuyerIsolationTest` quét mã nguồn: gói nào khác `vn.shop.crm.tiktok` nhắc tới hai bảng này, hoặc gói `tiktok` dùng Zalo, gửi tin, mời, chiến dịch, bảng `customer`, thì test đỏ.
- **Chưa kiểm với file thật:** tên cột của file xuất (Buyer Username, Phone #, Order ID, Created Time, Order Status) lấy theo mẫu thường gặp; màn chọn cột luôn cho kiểm và sửa. Extension Chrome vẫn bỏ hết cột người mua trước khi tải lên nên chưa lưu được khách tự động; muốn thì phải duyệt riêng để đổi extension.
