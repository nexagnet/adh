# Kế hoạch (bản 3): chốt đơn qua Zalo và tự tạo đơn bằng API J&T

**Trạng thái (02/12/2026): đã duyệt, đang làm.** Bản 2 được chủ dự án duyệt ("Duyệt, làm A1", "làm toàn bộ kế hoạch đi"). Sau đó chủ dự án duyệt phần sửa đổi soạn ở một đoạn chat phụ ("Duyệt, chuyển đi", rồi "sửa đổi kế hoạch theo phiên đó và làm tiếp"); bản 3 gộp phần sửa đó. Đây là phần mở rộng có chủ ý của giai đoạn 2 trong `docs/NGHIEP-VU-HIEN-HANH.md` mục 6.

## 1. Yêu cầu của chủ dự án

1. **Tin riêng:** tài khoản Zalo phụ **chốt đơn** với khách rồi **tạo đơn trên J&T bằng API**.
2. **Trong nhóm Zalo:** hệ thống **không bán, không gửi gì**. Chỉ đọc; tạo đơn khi đúng khách đó và mẹ đã chốt; đọc luôn thông tin cửa hàng mẹ nói (hết hàng, giá).
3. Dùng **một tài khoản API J&T riêng** của chủ dự án.
4. **AI tự tạo đơn khi đủ điều kiện, người xử lý ngoại lệ.** Chủ dự án **chấp nhận rủi ro AI tạo sai đơn**; trọng tâm là phát hiện sớm và sửa được.

## 2. Nguyên tắc

1. AI hiểu ý, **mã quyết định**: giá, tổng tiền, điều kiện tạo đơn đều do mã tính.
2. **Đọc không theo nhịp; gửi trên Zalo giữ nhịp như hiện nay.** Không nới hạn mức khách mỗi ngày, khoảng nghỉ, khung giờ, cầu dao, phanh 150 tin.
3. Trong nhóm hệ thống chỉ đọc, không gửi gì.
4. Trợ lý luôn nói rõ mình là trợ lý AI.
5. AI không thấy số điện thoại và địa chỉ.
6. Không rõ J&T đã tạo đơn chưa thì **không tự tạo lại** (xem mục 7 về cách kiểm).
7. Không tự xóa số điện thoại khách (CLAUDE.md 5a). Chỉ chủ shop thao tác "Xóa dữ liệu khách" mới xóa, và việc đó xóa cả đơn bán của số đó.
8. Mọi phần mới **tắt mặc định**.

## 3. Hiện trạng và phần dùng lại

| Có sẵn | Dùng cho |
|---|---|
| `DeepSeekClient`, `AiGate`, `PiiMasker`, `libphonenumber` | Khuôn máy khách HTTP; gọi AI có trần; che dữ liệu; chuẩn hóa số |
| `ReplyService` (ba nấc, `KHACH_MUON_MUA`, cửa sổ 23 giờ), `ZaloReplySender`, `ZaloAccountContext`, `zalo_message` | Điểm vào của khách muốn mua; gửi đúng tài khoản; ngữ cảnh trò chuyện |
| `shipment` khóa `(carrier, tracking_no)`; đối soát J&T đọc "Mã đơn KH"; extension đồng bộ hằng ngày | Đơn tạo bằng API tự khớp vào dữ liệu hiện có |
| `zalo-bridge` chỉ đọc tin riêng (`zca-adapter.mjs`, khóa bằng `no-send.test.mjs`) | Phải mở có chủ ý ở R1 |

`ReplyValidator` **không sửa**: chốt đơn nằm ở gói `order` riêng, câu hỏi và câu tóm tắt là mẫu cố định trong mã.

## 4. Lựa chọn công nghệ

- **Máy khách J&T tự viết** bằng `HttpClient` của JDK (không có thư viện Java hay bản Việt Nam).
- **Danh mục phường xã** hai cấp: `thanglequoc/vietnamese-provinces-database` (MIT), nằm trong tệp tài nguyên và bộ nhớ, không migration, không phần mở rộng Postgres (xong ở A1).
- **Không làm webhook hành trình:** extension đồng bộ hằng ngày đã mang trạng thái về; cần nhanh hơn thì tra hành trình (tối đa 30 mã một lần).

## 5. J&T: đã xác minh từ tài liệu (đọc trong tài khoản đã đăng nhập, 02/12/2026)

Không đọc khóa riêng hay mật khẩu của tài khoản, không ghi chúng vào repo. Chuỗi `jadada369t3` dưới đây là **hằng số công khai** in trong tài liệu J&T, không phải bí mật.

- Máy chủ chính `ylopenapi.jtexpress.vn`, môi trường thử `demoopenapi.jtexpress.vn`; đường dẫn gốc `/webopenplatformapi/api`.
- POST `application/x-www-form-urlencoded`, header `apiAccount`, `digest`, `timestamp` (mili giây), thân `bizContent` (chuỗi JSON).
- `digest = base64(md5(bizContent + privateKey))`, md5 lấy 16 byte.
- `bizContent.password` = MD5 viết hoa của `mật khẩu API + "jadada369t3"` (tính lại đúng ví dụ của J&T).
- **Địa chỉ:** `selfAddress=1` dùng danh mục hành chính quốc gia; hai cấp thì **để trống `city`**, gửi `prov`, `area`, `address`.
- **Tạo đơn** `order/addOrder`: `customerCode`, `txlogisticId`, `orderType` 1, `serviceType` 1, `deliveryType` 1, `payType` (`PP_PM`, `PP_CASH`, `CC_CASH`), `productType` `EXPRESS`, `goodsType` `bm000010`, `sender`, `receiver`, `packageInfo.weight` (kg), `isInsured`, `goodsValue`, `codMoney`, `items` (mỗi dòng cần `englishName`), `remark`. Trả `billCode`, phí.
- **Hủy** `order/cancelOrder` (`txlogisticId`, `reason`); **cước** `spmComCost/getComCost`; **in phiếu** `order/printOrder` (theo `txlogisticId`, PDF base64); **hành trình** `logistics/trace`.
- Mã lỗi `145003204`: trùng `txlogisticId`.
- Tạo đơn dành cho khách đã ký hợp đồng; `customerCode` và mật khẩu API do J&T cấp; khóa riêng chỉ có ở nhà phát triển đã xác thực.

## 6. Đọc thời gian thực (R1)

- Cầu nối nhận tin riêng và tin nhóm thì đẩy ngay sang Adh, tách khỏi nhịp 30 giây của bộ gửi.
- Mỗi tin có số thứ tự; đẩy lỗi thì Adh lấy bù, không xử lý một tin hai lần.
- Mất kết nối Zalo thì ghi lại khoảng bị hổng; đơn chốt trong khoảng đó không tạo tự động.
- Chỉ đọc nhóm hệ thống quản lý, chỉ lấy tin của mẹ, chủ shop và khách đã có trong Adh; tin không thành đơn xóa sau 48 giờ.
- Tin được lưu ngay; AI được gọi khi mẹ nhắn, khi có câu khóa, hoặc khi người nói ngừng khoảng 5 giây.

## 7. Sổ thông tin, xử lý ngôn ngữ tự nhiên và tạo đơn

**Sổ thông tin cửa hàng.** Mỗi thay đổi ghi nội dung, giá trị, nguồn (tin nào, của ai), giờ hiệu lực, hạn dùng. **Thắt lại** (hết size, tạm ngưng) áp ngay; **nới ra** (giảm giá, miễn ship, hàng mới, có lại) chờ mẹ bấm một chạm; **tin của khách không bao giờ đổi sổ**. Mẹ có câu mẫu để chắc chắn (`HẾT áo xanh XL`, `GIÁ pin 250k đến CN`); nói tự nhiên thì AI chỉ đề xuất. Mọi thay đổi có lịch sử và nút hoàn tác. Giá và tồn kho đọc lại ngay trước khi tạo đơn.

**Ngôn ngữ tự nhiên.** AI trả đúng khuôn: ý định (mua, sửa, hủy, hỏi, xác nhận, khác), mã hàng, số lượng, độ chắc. Mã lạ, sai khuôn hay không đủ chắc thì hỏi lại một lần rồi chuyển mẹ. Số điện thoại tách bằng quy tắc, địa chỉ bằng bộ so khớp; khi đang chờ địa chỉ thì tin đó không gửi cho AI. Địa chỉ chen vào tin khác vẫn có thể lọt tới AI: **kiểm bộ che trước khi bật**. Khách đổi ý thì sửa đơn dở và đọc lại. "Ừ", "để xem đã" không phải chốt: phải đồng ý với bản tóm tắt vừa gửi. Trả giá, phàn nàn, đòi gặp người, im quá 23 giờ thì chuyển người.

**Chốt tin riêng:** gom câu hỏi để còn khoảng 3 tin mỗi đơn (hỏi món và nơi giao, gửi tóm tắt, báo đã tạo). **Trong nhóm:** mẹ gõ câu khóa hoặc trả lời trích dẫn tin khách; mẹ chỉ nói tự nhiên thì lập đơn nháp.

**Kiểm cứng trước khi tạo tự động:** hàng còn bán, giá lấy từ sổ; địa chỉ khớp duy nhất hoặc khách cũ xác nhận địa chỉ cũ; số điện thoại hợp lệ; không trùng đơn gần đây; trong trần (mặc định, chỉnh được: 3 món và 1.000.000 đ mỗi đơn, 1 đơn tự tạo mỗi khách mỗi ngày, 20 đơn tự tạo mỗi ngày). Đạt hết thì tạo ngay; không đạt thì thành việc cho mẹ, kèm lý do.

**Thanh toán:** chỉ thu hộ COD qua J&T. "Miễn ship" là shop trả cước, khách chỉ trả tiền hàng. Không giảm giá ngoài bảng giá.

**Lỗi không rõ (`CHUA_RO`).** Hết giờ hoặc đứt mạng khi tạo: không tự gọi lại. Kiểm bằng `printOrder` theo `txlogisticId` (có `billCode` là đã tạo). Vì J&T chặn trùng `txlogisticId`, người bấm "Thử lại" với **đúng mã cũ** không thể tạo đơn thứ hai.

## 8. Khi AI làm sai

| Tình huống | Xử lý |
|---|---|
| Chưa lấy hàng | Nút **Hủy và tạo lại** |
| Khách nhắn đổi hoặc hủy | Lập việc gấp. Tự hủy chỉ mở sau, khi biết rõ J&T cho hủy đến đâu |
| Đã lấy hàng | Mẹ gọi J&T chặn hoặc chuyển hoàn |
| Khách đã nhận | Người xử lý đổi trả |
| Không rõ đã tạo chưa | `CHUA_RO`, kiểm trên J&T |

Mỗi đơn lưu câu khách đã nói và dòng sổ đã dùng. Báo cáo cuối ngày liệt kê đơn AI tạo; mẹ xem phiếu khi đóng gói. Nút **Dừng tạo đơn tự động** luôn hiện. Tự hạ về "Chỉ nháp" khi có 2 đơn sai trong ngày hoặc J&T báo lỗi liên tiếp. Mỗi lỗi thành một câu thử, chạy lại trước khi đổi lời nhắc hay mô hình.

## 9. Thứ tự làm

| PR | Nội dung |
|---|---|
| A1 | Phường xã và so khớp địa chỉ (xong, không migration) |
| A2 | Danh mục, bảng giá, sổ thay đổi có hoàn tác |
| A3 | Đơn bán và các trạng thái, trang tạo đơn nhanh |
| B1 | Máy khách J&T, môi trường thử |
| B2 | Tạo, hủy và tạo lại, kiểm cứng, trần, nút dừng; kiểm đơn trùng trên toàn hệ thống (mục 13) |
| R1 | Đẩy tin thời gian thực, đọc nhóm; mọi tin đọc gắn tài khoản Zalo (mục 13) |
| R2 | Cập nhật sổ thông tin từ lời mẹ |
| C1 | Chốt tin riêng, chạy bóng (không tạo đơn) |
| C2 | Tự tạo đơn tin riêng |
| D1 | Chốt trong nhóm; chỉ nhận chốt từ tài khoản "đọc đơn" của nhóm (mục 13) |
| Cuối | Cập nhật `CLAUDE.md`, `NGHIEP-VU-HIEN-HANH.md` (chủ dự án đọc diff, gộp tay) |

**Bật dần:** chạy bóng 1 đến 2 tuần, rồi tự tạo cho khách cũ giao địa chỉ cũ, rồi địa chỉ mới, cuối cùng đơn trong nhóm. R1, C1, C2, D1 đụng lõi Zalo: review kỹ nhất.

## 10. Cấu hình máy chủ (chỉ chủ dự án đặt)

`customerCode`, mật khẩu API, `apiAccount`, `privateKey`: chủ dự án tự dán vào `.env` máy chủ; trợ lý không đọc từ trang J&T, không đưa vào repo, log hay PR. Mặc định trỏ **môi trường thử**; môi trường chính chỉ khi bật biến riêng (cùng khuôn `APP_ZALO_LIVE`, không có nút trên web).

## 11. Rủi ro

| Rủi ro | Mức | Cách giảm |
|---|---|---|
| AI tạo sai đơn (chủ dự án chấp nhận) | Cao | Kiểm cứng, trần, chạy bóng, nút dừng, hủy và tạo lại, tự hạ nấc |
| Đơn đùa, đơn phá, COD bị hoàn | Cao | Trần mỗi đơn và mỗi ngày, bật dần theo nhóm khách |
| Ghép địa chỉ sai | Cao | Chỉ tự điền khi khớp duy nhất; còn lại chọn tay |
| Đọc tin nhóm là dữ liệu của khách khác | Cao | Chỉ mẹ và khách trong hệ thống, giữ 48 giờ, công tắc tắt |
| Tài khoản Zalo phụ bị khóa | Cao | Không nới hạn mức, đọc tách khỏi gửi |
| J&T chưa cấp khóa hoặc có phí | Trung bình | Đợt A và chạy bóng không phụ thuộc J&T |

## 12. Chưa kiểm chứng

Phí gọi API; trạng thái xác thực nhà phát triển; J&T có mở môi trường chính thức; J&T nhận đúng tên địa chỉ như danh mục (kiểm ở môi trường thử); cho hủy đến bước nào; cầu nối hiện chỉ đọc chữ, chưa đọc ảnh và tin thoại.

## 13. Nhiều tài khoản phụ và nhóm có mẹ

Bổ sung ngày 02/12/2026, chủ dự án duyệt. Nền: D23 trong `CLAUDE.md` (nhiều tài khoản phụ cố định), quyền nhóm dùng chung (`V65`, `V66`).

1. **Mã Zalo của mẹ khác nhau theo từng tài khoản phụ.** Quyền chốt dùng mã mẹ đã xác nhận ở đúng tài khoản đó; tài khoản chưa xác nhận mẹ thì không tạo đơn tự động.
2. **Một nhóm có thể có nhiều tài khoản phụ.** Mỗi nhóm có đúng một tài khoản "đọc đơn"; thêm khóa chống trùng theo khách và nội dung đơn.
3. **Quyền chốt theo danh sách mẹ và chủ shop đã xác nhận,** không theo chức danh phó nhóm.
4. **Một khách vừa nhắn riêng vừa nói trong nhóm không được thành hai đơn.**
5. **Nhiều cầu nối** (cầu nối thứ hai ở máy khác): đẩy tin thời gian thực, số thứ tự, khoảng mất kết nối và việc lấy bù đều tách theo tài khoản.
6. **Trần đơn tự tạo là trần chung mọi tài khoản;** hạn mức gửi và phanh 150 tin vẫn riêng từng tài khoản.
7. **Một tài khoản bị Zalo cảnh báo** thì dừng gửi tất cả (D23) và dừng luôn việc tạo đơn tự động.
8. **Bảng giá và sổ thông tin dùng chung** mọi tài khoản.
9. **Tắt chế độ nhiều tài khoản thì hành vi y hệt một tài khoản.**

**Giới hạn:** mẹ chốt bằng tin riêng từ Zalo của chính mẹ thì hệ thống không đọc được; chỉ đọc được tin tới tài khoản phụ và tin trong nhóm.

**Tình trạng mã (đợt B2):** trần, nút dừng và công tắc tự tạo đã dùng chung mọi tài khoản; kiểm đơn giống hệt đã xét toàn hệ thống theo số điện thoại. Điểm 7 (tự dừng tạo đơn khi Zalo cảnh báo) **chưa làm**: phải làm trước khi có đường nào gọi tự tạo đơn (C2).

