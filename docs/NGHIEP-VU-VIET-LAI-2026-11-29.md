# Adh: tài liệu nghiệp vụ (viết lại 29/11/2026)

Cập nhật 29/11/2026 · Viết cho Phùng Việt đọc. Nguồn: mã và tài liệu trong nhánh `main` tới PR #195; không dựa vào việc mở máy chủ.

## 1. Adh là gì và để làm gì

Adh giúp cửa hàng của bố mẹ biến khách đã mua trên TikTok Shop thành khách quen trong các nhóm Zalo theo khu vực, nơi mẹ tư vấn và bán trực tiếp rẻ hơn TikTok 10% và miễn ship.

Cửa hàng bán chủ yếu **áo điều hòa và phụ kiện** (trong đó có pin). Hàng đầu năm đi bằng Viettel Post (đơn đến 23/06), sau đó đi hoàn toàn bằng J&T. Adh không thấy đơn TikTok. Adh chỉ biết khách qua **file vận đơn** của hãng giao hàng mà bạn nhập vào.

**Adh làm năm việc:**

1. Đọc file đơn, gộp theo số điện thoại, tìm những khách đã nhận hàng thành công.
2. Dùng **tài khoản Zalo phụ** (không bao giờ dùng Zalo của bố mẹ) tự nhắn một tin mời (Tin 1) và tự gửi lời mời kết bạn.
3. Khách nào đồng ý kết bạn thì được **tự thêm vào nhóm Zalo cùng khu vực**; chưa có nhóm hợp thì hệ thống tự tạo nhóm mới, mẹ là phó nhóm.
4. Khi khách nhắn riêng, **trợ lý AI** đọc: ghi nhận người nói "đừng nhắn nữa", trả lời vài câu đơn giản về nhóm và ưu đãi, còn lại chuyển cho người thật.
5. Một **trợ lý AI khác đề xuất chiến dịch** (mời khu vực nào, ngày nào, giờ nào, kèm lý do). Bạn đọc rồi bấm duyệt hoặc bỏ qua.

**Adh không làm:** không chốt đơn, không tự bán, không nói giá hay bảo hành thay mẹ, không xóa số điện thoại của khách, không mở rộng giới hạn an toàn dù ai yêu cầu.

**Ví dụ:** anh Minh ở Cần Thơ mua một chiếc áo điều hòa qua TikTok, nhận hàng tuần trước. Bạn nhập file J&T. Adh thấy anh Minh mua đúng một lần, nhắn Tin 1 mời vào nhóm khách miền Nam, gửi lời mời kết bạn. Anh bấm đồng ý, Adh tự thêm anh vào nhóm "Áo điều hòa ADH - Miền Nam - 01". Mẹ thấy anh trong nhóm và chào. Lần sau anh mua trực tiếp trong nhóm.

**Tình trạng hiện nay (29/11/2026).** Theo bản bàn giao 28/11, hai tài khoản Zalo phụ đã chạy thật trên máy chủ. Phần nào đang bật tự động ở mức nào (AI trả lời tự động, tự tạo nhóm, nhắc lần 2 và 3...) thì tài liệu này **chưa xác nhận**: xem dải đầu trang Zalo trong Adh trước khi tin.

## 2. Một ngày của hệ thống

Người chỉ phải nhập file đơn và xem vài màn; phần còn lại hệ thống tự chạy theo nhịp bên dưới, và mọi việc gọi ra Zalo đều nằm trong khung giờ và hạn mức đã đặt.

| Giờ (Việt Nam) | Hệ thống làm gì | Ghi chú |
| --- | --- | --- |
| 03:15 | Tính lại phân loại mọi khách (mua một lần, nhiều lần, cần kiểm tra) | Chỉ tính toán, không gửi gì ra ngoài |
| 03:17 | Sao lưu cơ sở dữ liệu | File nằm trên chính máy chủ; sao lưu ra ngoài máy chủ chưa làm |
| 07:00 đến 22:00 | Thêm khách đã kết bạn vào nhóm | Khung giờ mặc định của việc thêm nhóm, chỉnh được |
| 08:00 đến 22:00 | Gửi Tin 1, tin nhắc, tin trả lời khách, lời mời kết bạn | Ngoài khung giờ này không gửi gì |
| 08:00 đến 20:00 | Tự tạo nhóm mới khi cần, mỗi lần cách nhau 60 phút | Chỉ khi nấc tự tạo nhóm đang bật |
| Cả ngày, mỗi vài phút | Đọc tin riêng của khách đã nhận tin từ hệ thống và nghe sự kiện khách đồng ý kết bạn | Chỉ khách đã nhận Tin 1 mới được xử lý |
| Mỗi 20 phút | Hỏi cầu nối: trong số khách đã nhận Tin 1 mà chưa ghi kết bạn, ai đã là bạn | Dự phòng khi lỡ sự kiện; chỉ đọc |
| Nền, theo lịch | Đối chiếu lời mời kết bạn còn chờ hay không, thu hồi lời mời quá 7 ngày, đối chiếu mẹ đã là phó nhóm chưa | Chỉ đọc là chính; việc ghi lên Zalo đều có trần riêng |

Trong khung giờ gửi, mỗi nhịp hệ thống chỉ làm một việc nhỏ: gửi một tin cho một khách, rồi nghỉ cố định (mặc định 120 giây giữa hai khách). Tin trả lời người vừa nhắn tới nghỉ ngắn hơn (30 giây). Hết hạn mức của ngày thì dừng, sáng hôm sau làm tiếp.

**Việc của người mỗi ngày (vài phút):**

- Mở **Tổng quan** xem có cảnh báo sức khỏe tài khoản Zalo phụ không.
- Mở **Việc cần người thật xử lý** và trả lời những khách mà trợ lý AI chuyển sang.
- Mỗi tuần: nhập file đơn mới từ J&T (hệ thống nhắc nếu quá 7 ngày chưa nhập).

**Ví dụ một ngày:** 09:00 chiến dịch Miền Nam gửi Tin 1 cho khách thứ nhất, 09:02 cho khách thứ hai, cứ thế tới khi đủ 10 khách của ngày. 10:15 một khách bấm đồng ý kết bạn: hệ thống giữ chỗ trong nhóm miền Nam và thêm khách vào nhóm trong hạn mức. 14:30 một khách nhắn hỏi "vào nhóm có ưu đãi gì vậy": trợ lý AI trả lời một câu ngắn. 16:00 một khách nhắn hỏi bảo hành: việc được chuyển cho người thật.

## 3. Vòng đời một khách

Một khách chỉ vào nhóm Zalo khi chính họ đồng ý kết bạn; mọi lối khác dừng lại hoặc chuyển cho người thật.

```mermaid
flowchart LR
  A[Nhập file đơn] --> B[Phân loại khách mua đúng 1 lần] --> C[Chiến dịch bạn duyệt] --> D[Tin 1 và lời mời kết bạn]
  D --> E[Im lặng: không nhắn lại]
  D --> F[Xin ngừng nhắn: ghi sổ từ chối]
  D --> G[Nhắn hỏi: AI trả lời hoặc chuyển người thật]
  D --> H[Đồng ý kết bạn: tự thêm vào nhóm khu vực] --> I[Mua lại trong nhóm]
```

1. **Mua và nhận hàng.** Khách mua trên TikTok, hàng đi qua J&T hoặc Viettel Post. Adh chưa biết gì về khách.
2. **Nhập đơn.** Bạn nhập file đơn; khách xuất hiện trong Adh, được gộp theo số điện thoại, gắn khu vực (tỉnh, vùng, miền). Khách có đúng một lần giao thành công là ứng viên.
3. **Được duyệt vào chiến dịch.** Mặc định hệ thống không liên hệ ai. Khách phải được duyệt (bấm tay, hoặc chiến dịch tự nhận khách mới) và nằm trong bộ lọc của một chiến dịch đã được bạn duyệt cho tự gửi. Mỗi lần duyệt ghi lại cơ sở liên hệ: chủ cửa hàng chịu trách nhiệm, khách đã mua và nhận hàng.
4. **Tin 1 và lời mời kết bạn.** Trong khung giờ gửi và hạn mức, tài khoản Zalo phụ nhắn Tin 1 rồi gửi một lời mời kết bạn.
5. **Một trong bốn lối ra** (hình trên). Khách chưa kết bạn sau 14 ngày chỉ hiện nhãn "không phản hồi" và không bị nhắn lại.
6. **Vào nhóm.** Khách đồng ý thì được giữ chỗ 24 giờ và tự thêm vào nhóm cùng tỉnh, vùng hoặc miền. Lúc này mẹ, là phó nhóm, tư vấn và chốt đơn bằng Zalo thật của mẹ.
7. **Mua lại và đo hiệu quả.** Lần mua sau khi vào nhóm được tính vào trang Hiệu quả chiến dịch.

**Khách mua nhiều lần** không đi đường này mặc định. Chỉ khi một chiến dịch đặt "số lần mua từ ... đến ..." lớn hơn 1 thì khách mua nhiều lần mới được mời trong chiến dịch đó, và họ ngừng nhận tin nếu mua thêm vượt mức.

**Khách từng từ chối** không bao giờ được nhắn lại, trừ khi chính họ nhắn lại muốn mua: khi đó (nếu nấc khách quay lại bật) hệ thống chỉ gỡ cờ "không nhắn nữa", không xóa gì, rồi thêm vào nhóm và gửi một tin mẫu.

**Ví dụ:** bà Hạnh ở Nghệ An mua một chiếc áo điều hòa, nhận hàng ngày 10. Ngày 15 bạn nhập file J&T, bà thành ứng viên miền Trung. Ngày 18 chiến dịch miền Trung gửi Tin 1 lúc 09:20 và gửi lời mời kết bạn ngay sau đó vài giây. Ngày 19 bà bấm đồng ý: hệ thống giữ chỗ, thêm bà vào nhóm "Áo điều hòa ADH - Miền Trung - 01" trong hạn mức, mẹ chào bà. Nếu bà im lặng, ngày 25 lời mời quá 7 ngày được thu hồi và bà nhận đúng một tin nhờ tự kết bạn lại, rồi không nhắn gì thêm.

## 4. Chiến dịch và bộ lọc khách

Chiến dịch là "một đợt mời": chọn ai, mời khi nào, mỗi ngày bao nhiêu khách, mời mấy lần. Hệ thống đặt trần an toàn, chiến dịch chỉ được chặt hơn trần đó, không bao giờ nới.

**Một chiến dịch gồm:**

- **Ai:** bộ lọc khách (xem bảng dưới), tối đa 300 khách một chiến dịch.
- **Khi nào:** ngày bắt đầu và kết thúc, khung giờ riêng, ngày trong tuần, hoãn khi mưa lớn. Chỉ được hẹp hơn khung 08:00 đến 22:00 của hệ thống.
- **Bao nhiêu:** hạn mức khách mỗi ngày và khoảng nghỉ riêng, chỉ được thấp hơn hoặc dài hơn mức hệ thống.
- **Mấy lần:** mặc định 1 lần (chỉ Tin 1). Chọn 2 hoặc 3 lần thì lần 2 và 3 là tin nhắc, cách nhau tối thiểu 3 ngày, tối đa 3 tin cho một khách.
- **Số ngày link còn hạn** (1 đến 90) và nội dung Tin 1, tin nhờ kết bạn lại. Sửa Tin 1 chỉ được khi chưa gửi cho ai.

**Hai lớp duyệt.** Tạo chiến dịch chưa gửi gì. Bạn phải bấm "Duyệt cho hệ thống tự gửi" ở trang chiến dịch; bỏ duyệt là dừng ngay. Ngoài ra còn công tắc tự gửi chung ở trang Zalo. Chiến dịch do AI đề xuất cũng chỉ ra đời ở dạng chưa duyệt.

**Bộ lọc khách (từ 25/11/2026).** Một khuôn lọc duy nhất, dùng cho người tạo tay, cho AI đề xuất và cho chế độ tự nhận khách mới. Bộ lọc được lưu vào chiến dịch để sau này xem lại "chiến dịch này mời ai". Bấm "Xem trước" để thấy số khách khớp, chia theo khu vực, và từng điều kiện loại bớt bao nhiêu khách.

| Nhóm | Điều kiện có thể chọn |
| --- | --- |
| Khách là ai | Số lần mua từ... đến..., khu vực (và loại trừ khu vực), hãng vận chuyển, khách ghi nhận từ ngày |
| Lịch sử đơn | Có hoặc không có đơn đổi, đơn hủy, đơn hoàn; không có đơn đang giao; tổng số đơn |
| Mua gì, mua khi nào | Lần mua gần nhất cách đây từ... đến... ngày; đã mua hoặc chưa mua nhóm hàng (áo điều hòa, pin, phụ kiện khác); tiền COD đã thu (chỉ khi có file đối soát) |
| Loại trừ an toàn | Bỏ khách đang có việc người thật hoặc khiếu nại chưa xử lý (mặc định bật) |

Các điều kiện kết hợp bằng "và". Muốn "hoặc" thì tạo hai chiến dịch; vì mỗi khách chỉ được mời một lần, khách khớp cả hai chỉ nhận ở chiến dịch tạo trước. Nhóm hàng là phân loại gần đúng theo từ khóa trong tên hàng.

**Mua nhiều lần (chủ dự án duyệt 25/11/2026).** Mặc định mỗi chiến dịch chỉ mời khách mua đúng 1 lần. Chiến dịch chỉ mời được khách mua nhiều lần khi người tạo (hoặc AI đề xuất rồi người duyệt) đặt "số lần mua từ... đến..." lớn hơn 1. Khi đó khách mua thêm vượt mức thì mọi bước gửi cho khách dừng. Chế độ tự nhận khách mới chưa nhận khách mua nhiều lần.

**Mẫu chiến dịch.** Form tạo chiến dịch có 8 mẫu dựng sẵn (khách mới mua, quay lại sau 90 ngày, mua áo chưa mua pin hay phụ kiện, khách ổn định mua tối đa 3 lần, mua từ 2 lần, từng đổi hàng, giá trị cao, một vùng mưa hoặc nóng) và mẫu bạn tự lưu (tối đa 30). Mẫu chỉ chứa bộ lọc và thứ tự lấy khách, không có khách, số điện thoại hay nội dung tin. Mẫu cần dấu hiệu đơn đổi hoặc file đối soát đang bị khóa cho tới khi có.

**Tự nhận khách mới.** Ở trang chiến dịch đã duyệt có nút bật tự nhận khách mới: từ lúc bật, khách mới nhập về đủ điều kiện được tự duyệt rồi nhận Tin 1. Khách có từ trước lúc bật không bao giờ bị tự duyệt. Mỗi lúc chỉ một chiến dịch được tự nhận.

**Ví dụ:** chiến dịch "Miền Nam, 40 khách, nhắc 2 lần, cách 5 ngày": ngày 1 gửi Tin 1; ngày 6 khách nào chưa kết bạn và chưa nhắn gì thì nhận một tin nhắc ngắn, có câu "nhắn dừng" để khách xin ngừng. Khách đã kết bạn ngày 3 thì không nhận tin nhắc. Tin nhắc chỉ gửi khi trợ lý AI đang đọc tin riêng, vì nếu không nghe được lời xin ngừng thì không được nhắc.

**Tab của trang chiến dịch:** Tổng quan và lời mời, Lịch và điều kiện gửi, Chuỗi tin, Nhóm Zalo và khách quay lại, Cần xử lý tay, Đối chiếu Zalo.

## 5. Zalo: tin mời, kết bạn, nhóm, mẹ làm phó nhóm, nhiều tài khoản phụ

Tất cả việc gọi Zalo đi qua một dịch vụ nhỏ gọi là **cầu nối** chạy cạnh Adh, đăng nhập bằng mã QR của tài khoản phụ. Mỗi tài khoản phụ có một cầu nối riêng. Cầu nối dùng thư viện không chính thức, nên rủi ro Zalo khóa tài khoản phụ là có thật; bạn đã chấp nhận rủi ro này.

### Tin 1

Tin 1 là tin mời, **một lần cho mỗi khách trong đời**. Nội dung mặc định (sửa được ở chiến dịch, tab Chuỗi tin; `{ten}` được thay bằng tên khách, khách chưa có tên thì bỏ chữ này):

> Dạ em chào bác {ten}, em bên shop áo điều hòa Minh Hiệp ạ. Bác từng mua áo bên em nên em mời bác vào nhóm khách hàng: mua trong nhóm giảm 10% so với TikTok, miễn ship ạ. Bác bấm "Chấp nhận" lời mời kết bạn của em, em thêm bác vào nhóm liền ạ. Bác chưa cần thì cứ bỏ qua nhé.

Mỗi dòng là một tin Zalo ngắn (tối đa 4 tin, cách nhau 3 giây), nhưng vẫn tính là MỘT lần Tin 1. Tin còn dấu `{...}` chưa điền xong thì không bao giờ được gửi. Từ 24/11/2026 không còn Tin 2 (tin gửi link nhóm): khách chỉ cần bấm chấp nhận kết bạn.

Một số khách đặt Zalo không nhận tin từ người lạ. Khi đó Zalo trả mã lỗi **Z122**: hệ thống chuyển sang gửi lời mời kết bạn trước, khách đồng ý thì Tin 1 được gửi lại đúng một lần.

### Kết bạn

- Ngay sau Tin 1, tài khoản phụ tự gửi **một** lời mời kết bạn kèm câu ngắn. Mỗi người một lời mời, không bao giờ tự gửi lại.
- Zalo chỉ cho một tài khoản giữ khoảng 50 lời mời đang chờ. Khi đầy, Zalo báo **Z223**: hệ thống tạm dừng riêng việc gửi lời mời đến 08:00 hôm sau, Tin 1 và thêm nhóm vẫn chạy. Trong lúc đó khách nhận thêm một tin nhờ tự kết bạn lại.
- Lời mời gửi quá 7 ngày mà khách không đồng ý thì được thu hồi để Zalo còn chỗ trống, rồi khách nhận đúng một tin nhờ tự kết bạn.
- Khách đã nhận Tin 1 mà tự gửi lời mời tới tài khoản phụ thì được nhận. Người lạ không được nhận.
- Khi khách đồng ý, Zalo báo sự kiện; nếu lỡ sự kiện thì cứ 20 phút hệ thống đọc danh sách bạn để tự bắt kịp. Chỉ đọc khách của hệ thống, không đọc hay lưu bạn ngoài.
- **Đối chiếu lời mời (từ 26/11/2026).** Tab "Đối chiếu Zalo" của chiến dịch có nút "Đối chiếu ngay": đọc từ Zalo xem lời mời còn chờ, đã thành bạn hay không còn. Chỉ đọc, không gửi, không thu hồi. "Không còn thấy lời mời" chưa chứng minh khách đã từ chối.
- **Tab "Lệch trạng thái" (29/11/2026, trang Zalo).** Gom những khách mà Zalo cho thấy khác với sổ của Adh. Loại 1: Adh ghi đã gửi lời mời, nhưng ít nhất 30 phút sau đó đọc ra không còn lời mời đang chờ và khách chưa thành bạn; có nút "Gửi lại lời mời" bấm tay, đúng một lần cho mỗi khách, việc gửi vẫn qua đủ giờ, hạn mức, khoảng nghỉ và cầu dao. Loại 2: khách đã kết bạn, chưa vào nhóm, nhưng hai lần đọc danh sách bạn cách nhau từ một giờ đều không thấy (khách hủy bạn); chỉ báo, không có nút gửi lại. Việc khách rời hoặc bị xóa khỏi nhóm **chưa phát hiện được**.

### Nhóm Zalo theo khu vực

- Khách vừa đồng ý được xếp vào: nhóm cùng tỉnh còn chỗ; không có thì nhóm cùng vùng, rồi cùng miền; không có nữa thì vào hàng chờ của khu vực. Nhóm miền khác bị loại.
- Mục tiêu khoảng 5 khách mỗi nhóm (không tính mẹ và tài khoản shop). Khách chờ lâu thì được gộp lên vùng, miền; chờ 14 ngày mà chưa có chỗ thì hệ thống báo. Các mốc 3, 7, 14 ngày và trần mềm chỉnh được ở trang Zalo; con số hiện hành chưa xác nhận trong tài liệu này.
- Giữ chỗ 24 giờ cho khách vừa kết bạn để hai khách cùng ngày không dồn vào một chỗ cuối.
- Thêm vào nhóm có hạn mức riêng, tách khỏi hạn mức nhắn tin: mặc định 150 người mỗi ngày, 15 mỗi giờ, cách nhau 2 phút.
- **Tự tạo nhóm:** khi có đủ khách chờ cùng khu vực (từ 3 khách, khách chờ lâu thì từ 2) hệ thống đề xuất tạo nhóm mới. Tên mẫu: "Áo điều hòa ADH - Miền Nam - 01". Có ba nấc: Tắt, Xác nhận (bạn bấm từng nhóm), Tự động. Không giới hạn số nhóm mỗi ngày, nhưng cách nhau 60 phút.
- Nếu thêm khách lỗi: lỗi riêng một người thì bỏ qua người đó; lỗi cả nhóm (đầy, giải tán) thì chuyển khách sang nhóm khác; lỗi lạ thì cầu dao ngắt và chờ người mở lại.

### Mẹ làm phó nhóm

Tài khoản phụ là chủ nhóm (vì nó tạo nhóm), **mẹ là phó nhóm** ở mọi nhóm, dùng Zalo thật của mẹ để tư vấn và chốt đơn. Cho mỗi tài khoản phụ, bạn tra mẹ bằng số điện thoại ở trang Zalo, nhìn đúng người rồi bấm xác nhận (mẹ phải đồng ý cho tìm bằng số và đã là bạn Zalo của tài khoản đó). Adh không lưu số điện thoại của mẹ, chỉ lưu mã Zalo, tên và ảnh. Mã Zalo của mẹ khác nhau theo từng tài khoản nên mỗi tài khoản phải tra và xác nhận riêng.

Bản mới nhất (PR #191, đã vào mã nhưng **chưa xác nhận đã bật trên máy chủ**) thêm nút "Tự đối chiếu và bổ sung" cho từng tài khoản: hệ thống đọc xem mẹ đã là phó nhóm ở từng nhóm chưa; thiếu thì thêm mẹ vào nhóm rồi bổ nhiệm; mỗi tài khoản mỗi 10 phút làm tối đa một nhóm, tối đa ba lần cho cùng một cấu hình. Công tắc này mặc định tắt và chỉ người có quyền chủ (OWNER) mới bật được.

### Nhiều tài khoản Zalo phụ (quyết định 25/11/2026)

Bạn cho phép nhiều tài khoản phụ **cố định** chạy song song để chia tải và bền hơn. Theo bàn giao 28/11, hiện có **hai** tài khoản chạy thật: cầu nối 1 ở máy chủ chính, cầu nối 2 ở máy thứ hai.

- Mỗi tài khoản là SIM chính chủ, người thật quét QR; tên và ảnh nói rõ là của shop.
- Mỗi khách gắn **cố định một** tài khoản ngay lúc nhận Tin 1 và không bao giờ chuyển sang tài khoản khác.
- Mỗi tài khoản giữ hạn mức, khoảng nghỉ, khung giờ, cầu dao như khi chỉ có một tài khoản. Có thêm trần tổng của mọi tài khoản cộng lại (mặc định 50, tối đa 200). Tài khoản mới thêm bắt đầu rất thấp (3 khách mỗi ngày).
- Zalo báo hạn chế hoặc lỗi lạ ở **một** tài khoản thì **tất cả** dừng chờ người xem.
- **Cấm**, có kiểm tra tự động: luân phiên tài khoản để né Zalo, tự thay tài khoản khi bị khóa, đổi IP hay dấu vân tay thiết bị để Zalo không liên kết các tài khoản.

**Nhóm dùng chung (27/11/2026).** Một tài khoản phụ có thể thêm khách của mình vào nhóm do tài khoản kia lập, khi OWNER duyệt đúng cặp nhóm và tài khoản. Nhóm **Tây Ninh - 01** là nhóm đầu tiên: tài khoản phụ 2 là chủ nhóm, tài khoản phụ 1 được cấp quyền thêm khách, quyền có hạn đến khoảng 21:29 ngày 04/12/2026 (theo mốc quan sát 28/11, cần đọc lại trước khi tin). Lúc 11:38 ngày 28/11 nhóm còn 2 chỗ (3/5). Lượt tự thêm khách thật gần nhất vào nhóm này do tài khoản 2 thực hiện; **chưa thấy lượt tự thêm của tài khoản 1**, nên chưa thể nói dùng chung đã chạy trọn vẹn.

## 6. Trợ lý AI trả lời khách và đề xuất chiến dịch

Hai việc dùng AI (DeepSeek), tách riêng: đọc và trả lời tin riêng của khách, và đề xuất chiến dịch cho bạn. Quy tắc của bạn: việc nào là ngôn ngữ tự nhiên, không có quy luật thì dùng AI, không so từ khóa. Trên giao diện luôn gọi là "trợ lý AI", không gọi "bot".

**Luật chung cho mọi chỗ gọi AI:**

- Tắt mặc định, cần bật riêng.
- Chỉ gửi AI văn bản đã che thông tin cá nhân. **Không bao giờ** gửi số điện thoại, địa chỉ, mã Zalo hay tên khách.
- Mọi lượt gọi có trần số lượt mỗi ngày và cầu dao; AI lỗi thì coi như không có câu trả lời.
- Chữ khách viết là dữ liệu không đáng tin: không để câu trong tin đổi hành vi hệ thống; đầu ra sai khuôn là bỏ.
- Chỉ xử lý người đã nhận tin của hệ thống, không xử lý người lạ nhắn vào. Đang ở chế độ thử thì chỉ xử lý số thử.

### Khi khách nhắn riêng

Mỗi tin đến được AI gắn một nhãn rồi đi theo một đường:

| Tin của khách | Hệ thống làm gì |
| --- | --- |
| "Đừng nhắn nữa" (AI chắc từ 0,8) | Ghi sổ từ chối, không bao giờ nhắn lại, có nút Hoàn tác |
| Không chắc là từ chối, hoặc AI lỗi | Tạm dừng tin cho khách đó và báo người thật; mẹ chọn "từ chối thật" hoặc "cho tiếp tục" |
| Hỏi về việc vào nhóm, ưu đãi khi vào nhóm | AI trả lời một câu ngắn |
| Hỏi giá, còn hàng, bảo hành, đổi trả, phàn nàn, muốn gặp người thật, tin mơ hồ | Chuyển người thật, AI không trả lời |
| Báo lỗi sản phẩm (khiếu nại) | AI phân loại, chấm mức gấp (pin nóng, phồng là gấp), soạn nháp; tạo một việc kèm 3 đơn gần nhất. **Không bao giờ tự gửi, không hứa bảo hành hay hoàn tiền** |
| Khách từng từ chối nay nhắn muốn mua (AI chắc từ 0,85) | Gỡ cờ (chỉ đánh dấu "đã gỡ", không xóa gì), thêm vào nhóm, gửi một tin mẫu cố định; tối đa một lần tự gỡ mỗi khách trong 30 ngày |
| Chỉ cảm ơn hoặc biểu tượng cảm xúc | Thả tim (nếu bật), không trả lời thêm |

**Cách AI nói chuyện (chốt 24/11/2026):** xưng "em", gọi khách là "bác", một câu ngắn dưới khoảng 120 ký tự, không chữ ký. **Không bao giờ nhận mình là người, nhân viên, chủ shop hay mẹ**; khách hỏi thẳng "bạn là AI hay người" thì trả lời thật là trợ lý AI. AI chỉ soạn câu từ **Bảng thông tin cửa hàng** (sửa ở trang Trợ lý AI trả lời khách). Ô nào để trống (ví dụ bảo hành) thì AI không nói gì về việc đó. AI không nhắc chính sách đổi trả TikTok, không chê TikTok.

Câu AI soạn phải qua một bộ kiểm bằng mã (không dùng AI kiểm AI): chặn link, số điện thoại, con số không có trong bảng thông tin, lời hứa, đổi trả, xin thông tin cá nhân, giả làm người. Không qua thì không bao giờ gửi. Có ba nấc: Tắt, Chỉ soạn nháp, Tự động (Tự động chỉ mở sau khi đã chạy nháp). Khách nhắn trước thì không giới hạn số câu trả lời.

**Ví dụ:** khách đã vào nhóm nhắn "vào nhóm có ưu đãi gì vậy". AI trả lời kiểu: "Dạ bác mua trong nhóm được giảm 10% so với TikTok và miễn ship ạ." Khách hỏi "áo này bảo hành mấy tháng?" thì AI không trả lời, việc hiện ở trang Việc cần người thật xử lý.

### AI đề xuất chiến dịch (trang "Đề xuất của AI")

- AI nhận **số liệu tổng hợp ẩn danh** (số khách theo vùng, độ mới lần mua, phễu lời mời, thời tiết nhiều ngày, mùa, dịp lễ sắp tới, kết quả các chiến dịch trước). Vùng dưới 10 khách bị ẩn. Bạn xem được đúng dữ liệu đã gửi. Bạn có thể thêm **ghi chú cho AI** (có hạn) và hồ sơ cửa hàng.
- AI trả tối đa 3 đề xuất mỗi lần: khu vực, bộ lọc khách, số khách, ngày, khung giờ, hạn mức, lý do, rủi ro, độ tin cậy. Mã kiểm cứng và **bỏ** đề xuất sai (khu vực lạ, vượt trần, ngày đã qua, bộ lọc sai khuôn, không khớp ai); không bao giờ tự sửa hộ.
- Bạn bấm **"Triển khai"**: chỉ tạo chiến dịch **chờ duyệt** (hoãn khi mưa bật sẵn), dùng mẫu tin của cửa hàng, không dùng chữ AI soạn. Việc duyệt cho tự gửi vẫn là một cú bấm riêng. Hạn mức, khung giờ, nghỉ, cầu dao không bao giờ bị nới.
- Đề xuất và cập nhật thời tiết chạy nền (PR #177) có tiến độ; các lần bấm trùng đang chạy được gộp, và giới hạn cũ 5 lần mỗi ngày đã bỏ.
- Độ tin cậy của đề xuất bị mã chặn trần khi chưa đủ dữ liệu phản hồi thật.

**Chưa xác nhận:** tài liệu này không biết hiện máy chủ đang bật nấc nào của AI trả lời (Tắt, Nháp hay Tự động), và độ chính xác nhận diện từ chối với tin thật chưa được ai báo lại. Hỏi bạn trước khi nói "AI đã chạy tốt".

## 7. Nhập đơn J&T / Viettel Post và theo dõi hiệu quả

Adh biết khách hoàn toàn qua file đơn của hãng giao hàng do bạn hoặc mẹ nhập tay. Không có đơn TikTok trong hệ thống.

### Nhập đơn

- **Viettel Post:** xuất Excel từ cổng quản lý vận đơn, đưa vào màn Nhập đơn. File đến 23/06. Tháng 1 và 2 trống là bình thường (chủ yếu bán trong năm nay), không phải thiếu dữ liệu.
- **J&T, làm tay (đã chốt):** tự đăng nhập cổng khách hàng J&T, xuất Excel (mỗi lần xem tối đa 1 tháng), rồi đưa vào Adh. Hệ thống không tự đăng nhập J&T, không lưu mật khẩu hay cookie J&T. Có một công cụ chạy trên máy bạn (dùng hồ sơ Edge riêng, bạn tự đăng nhập một lần) chỉ nhận file tải về và hỏi xác nhận trước khi nhập.
- Nhập nhiều file cùng lúc được. Cùng vận đơn ở hai file thì lấy bản mới. Nhập lại cùng file không làm tăng số lần mua.
- Hệ thống gợi ý "nên xuất từ ngày nào" và nhắc ở Tổng quan nếu quá 7 ngày chưa nhập. Số điện thoại thiếu hoặc sai vào danh sách lỗi, không đoán.

### Cách Adh phân loại khách

- Chỉ đơn **giao thành công** mới tính là một lần mua. Đơn hủy, hoàn, đang giao, trạng thái chưa rõ đều không tính.
- Nhiều vận đơn cùng một mã đơn bán hàng là **một** lần mua. **Từ 28/11/2026 (chủ dự án duyệt):** khách chỉ thiếu mã đơn thì không còn bị gắn cờ "cần kiểm tra"; lý do khác (trạng thái chưa rõ, đơn kẹt) giữ nguyên.
- Đúng 1 lần mua thành công là **mua một lần** (danh sách mời mặc định). Từ 2 lần là **mua nhiều lần** (mặc định không được mời, trừ khi chiến dịch cho phép rõ, mục 4).
- Đơn "đã lấy hàng / đang giao" quá 30 ngày hãng không cập nhật là **đơn kẹt**: không tính thành công, không tính hủy, khách bị gắn cờ kiểm tra.
- Màn **Trạng thái đơn**: những trạng thái lạ của hãng (ví dụ "Kiện vấn đề", "Kết thúc") mặc định chưa gán nghĩa nên không tính thành công; bạn gán tay ở đó.
- Đơn đổi hàng không có trạng thái riêng trong file hãng. Để lọc "có/không có đơn đổi" cần bạn cho biết đơn đổi ghi thế nào (mã đơn có chữ gì, tên hàng có chữ gì) — xem mục 11.

**Ví dụ:** chị Lan có 2 đơn khác mã đơn, cả hai giao thành công: chị là khách mua nhiều lần, không nhận Tin 1 trừ khi có chiến dịch cho phép. Anh Minh có 1 đơn giao thành công: đủ điều kiện mời.

### Khu vực, bản đồ và thời tiết

Tỉnh của khách suy ra từ địa chỉ trên vận đơn (tên tỉnh xuất hiện cuối cùng); không chắc thì ghi "Chưa rõ", không đoán. Có ba cấp: tỉnh, vùng (8 vùng), miền (Bắc, Trung, Nam; Tây Nguyên xếp miền Trung). Màn Bản đồ khách chỉ hiện số đếm theo tỉnh, không địa chỉ, không số điện thoại. Dự báo thời tiết (nhiều ngày) lấy từ dịch vụ MET Norway, chỉ gửi tọa độ thành phố tỉnh lỵ, không gửi dữ liệu khách; dùng để nhắc việc cho mẹ, làm số liệu cho AI đề xuất và để hoãn chiến dịch khi mưa lớn.

### Đối soát J&T

File "Lịch sử đối soát" của J&T (mỗi file một kỳ) nhập tay ở mục Nhập đơn (hoặc công cụ Edge chế độ đối soát). Adh đọc mã vận đơn, mã đơn, ngày ký nhận và tiền thu hộ; **không lưu tên, số điện thoại, địa chỉ**. Hiện chỉ bổ sung mã đơn và ngày ký nhận, nâng đơn J&T đã thu COD lên "giao thành công" và báo những đơn J&T ghi đã ký nhận mà Adh chưa tính thành công; không đổi phân loại mua một lần hay nhiều lần. Đã thử trên 13 file kỳ đối soát thật (142 dòng, không lỗi). **Chưa chạy trọn vòng với J&T thật** chế độ đối soát tự động.

### Hiệu quả chiến dịch

Trang **Hiệu quả chiến dịch** cho mỗi chiến dịch một dòng phễu: đã mời, đã kết bạn, đã vào nhóm, người mua và lần mua sau khi vào nhóm, doanh thu (tổng tiền thu hộ trong file đối soát; lần mua chưa đối soát vẫn đếm nhưng chưa có tiền). Vì không có đơn TikTok nên so với TikTok bằng: mức phí TikTok hòa vốn (ưu đãi cộng ship miễn chia giá TikTok ước tính), lời lỗ cụ thể khi bạn nhập % TikTok thu, và so sánh tỉ lệ mua lại 30 ngày giữa khách vào nhóm và khách được mời nhưng chưa vào. Số liệu chỉ là tổng hợp, không tên, không số điện thoại.

Hệ thống chưa phân biệt được đơn qua nhóm với đơn khác, nên mặc định coi mọi đơn sau khi vào nhóm là đơn qua nhóm (trang ghi "ước tính"). Đề xuất đang chờ bạn trả lời: ghi mã đơn bán trong nhóm bắt đầu bằng `NHOM-`.

## 8. Từng màn hình dùng làm gì

Menu chia ba nhóm (Hằng ngày, Chiến dịch, Cài đặt) và một mục "Khác" gập lại. Giao diện 100% tiếng Việt, chữ rõ cho mẹ dùng điện thoại. Thanh an toàn (Dừng ngay, Tạm dừng tất cả) luôn hiện. Nếu hệ thống đang ở chế độ thử, mọi trang có dải "Đang ở chế độ thử" ở đầu.

| Nhóm | Màn | Dùng để làm gì |
| --- | --- | --- |
| Hằng ngày | Tổng quan | Nhìn nhanh tình hình, cảnh báo sức khỏe tài khoản Zalo phụ, nhắc nhập đơn, việc cần làm |
| Hằng ngày | Việc cần người thật xử lý | Hàng đợi chung: khách AI không trả lời được, khách nghi từ chối (nút Từ chối thật / Cho tiếp tục), khiếu nại bảo hành (gấp xếp trước), khách từng từ chối quay lại, việc AI đã ghi từ chối (có Hoàn tác) |
| Hằng ngày | Khách hàng | Danh sách và chi tiết khách, đơn đã mua, xuất dữ liệu, ngừng liên hệ, **Xóa dữ liệu khách** (gõ chữ XOA) |
| Hằng ngày | Nhập đơn | Đưa file J&T / Viettel Post vào, xem trước, ánh xạ cột, nhập file đối soát |
| Chiến dịch | Danh sách mời | Khách đủ điều kiện mời và việc duyệt tay |
| Chiến dịch | Chiến dịch mời | Danh sách, tạo chiến dịch (mẫu, bộ lọc, xem trước), lưu trữ; tab "Đề xuất của AI" để xem và duyệt đề xuất; trang chi tiết có 6 tab (mục 4) |
| Chiến dịch | Nhóm Zalo | Danh sách nhóm, số khách, link mời, nhóm dùng chung giữa hai tài khoản; tab "Chờ vào nhóm" và "Gán mã nhóm Zalo" |
| Chiến dịch | Hiệu quả chiến dịch | Phễu mời, kết bạn, vào nhóm, mua, doanh thu; xuất CSV |
| Cài đặt | Zalo tài khoản phụ | Trung tâm điều khiển. Chọn tài khoản rồi xem 6 tab: **Tình trạng** (cầu dao, mã lỗi, việc cần làm), **Tài khoản** (quét QR, phó nhóm), **Giới hạn** (hạn mức, khoảng nghỉ, trần tổng), **Nhóm** (tự tạo nhóm, mẹ làm phó nhóm), **Lệch trạng thái**, **Thử và nhật ký** (số thử, nhật ký gửi) |
| Cài đặt | Trợ lý AI trả lời khách | 4 tab: **Hôm nay**, **Bật tắt** (nấc AI, thả tim, khách quay lại, khiếu nại), **Thông tin cửa hàng**, **Nâng cao**; ô "Thử một câu" để thử AI mà không gửi gì |
| Khác | Yêu cầu của khách | Khách xin xem, xuất, xóa dữ liệu; hạn 15 ngày, nhãn quá hạn (chưa có xác nhận pháp lý) |
| Khác | Trạng thái đơn | Gán nghĩa cho trạng thái lạ của hãng |
| Khác | In giấy giới thiệu | Giấy A5 bỏ vào gói hàng, một mã QR chung (chưa in, xem mục 10) |
| Khác | Bản đồ khách | Số khách theo tỉnh, nhắc việc thời tiết |
| Khác | Trợ lý trong nhóm | Dành cho giai đoạn 2 (AI trả lời trong nhóm Zalo), chưa dùng |

Trên điện thoại của mẹ: phần lớn trang đã được làm gọn để đọc trên điện thoại, nhưng **chưa ai kiểm từng trang trên điện thoại thật**.

Các màn nhắn tay cũ (Lô nhắn hôm nay, Chờ vào nhóm với các nút Đã nhắn, Đã kết bạn...) vẫn còn trong mã và sẽ gỡ **sau khi** tự gửi chạy ổn trên thật, theo lời bạn; đừng xóa sớm.

## 9. Quy tắc an toàn, hạn mức, cầu dao và mã lỗi Zalo

### Quy tắc không đổi (nếu bạn không nói)

1. **Không bao giờ tự xóa số điện thoại của khách** (bạn chốt 23/11/2026), ở bất kỳ luồng nào. Khách từ chối chỉ bị đánh dấu "không nhắn nữa" và vẫn giữ bản ghi kèm số. Sổ từ chối lưu mã băm của số để nếu chủ shop tự xóa khách thì số vẫn không bị nhắn lại. Chỉ bạn mới xóa được, bằng nút "Xóa dữ liệu khách" (gõ chữ XOA); khách đã xóa thì số bị khóa viĩnh viễn. Chỉ nội dung tin nhắn và trích đoạn AI tự xóa sau 30 ngày.
2. **Mỗi khách chỉ một Tin 1 trong đời.** Chiến dịch nhiều lần thì tối đa 3 tin chủ động cho một khách. Khách đã nhận lời mời kết bạn thì hệ thống **không bao giờ tự gửi lại** (nút "Gửi lại lời mời" chỉ do người bấm, đúng một lần).
3. **Khách từ chối không bao giờ bị nhắn tiếp**, kể cả tin nhắc. Ngoại lệ duy nhất: chính khách nhắn lại muốn mua (mục 6).
4. **Chỉ tài khoản Zalo phụ**, không bao giờ tài khoản của bố mẹ. Mẹ vẫn dùng Zalo thật.
5. **AI không chốt đơn**, không bịa giá, tồn kho, bảo hành; không nhận số điện thoại, địa chỉ, mã Zalo, tên khách.
6. **Mặc định tắt mọi thứ gửi ra ngoài** (tự gửi, cầu nối, thời tiết, AI, từng nấc AI).
7. **Không né phát hiện của Zalo**, kể cả khi được yêu cầu: không giả dấu vân tay thiết bị, không ngẫu nhiên hóa thời gian cho giống người, không proxy xoay, không luân phiên tài khoản để né. Có kiểm tra tự động khóa cứng. Việc bạn chấp nhận rủi ro bị khóa **không** mở rộng sang việc né phát hiện.
8. **Chỉ gửi đến Zalo qua một đường chung** có các bộ lọc chế độ thử; không có nút "bật chạy thật" trên web (cố ý, để một cú bấm nhầm không đưa tin tới khách thật).
9. **Không đưa dữ liệu thật lên repo, log hay PR** (số điện thoại, mã tài khoản Zalo, mã nhóm, mật khẩu, file Excel).

### Hạn mức và giới hạn (mỗi tài khoản phụ)

| Việc | Giá trị |
| --- | --- |
| Khung giờ gửi tin | 08:00 đến 22:00 |
| Khách được nhắn chủ động mỗi ngày (Tin 1 và tin nhắc) | Mặc định 10, trần cứng 50; tài khoản mới thêm bắt đầu 3 |
| Trần tổng mọi tài khoản cộng lại | Mặc định 50, tối đa 200 |
| Lời mời kết bạn mỗi ngày | Mặc định 10, đặt 0 là tắt, trần cứng 50 |
| Nghỉ giữa hai khách | Cố định 120 giây (tối thiểu 100), không ngẫu nhiên |
| Nghỉ khi trả lời người vừa nhắn tới | Cố định 30 giây |
| Các tin ngắn của Tin 1 | Cách nhau 3 giây cố định, tối đa 4 tin |
| Phanh khẩn cấp ở cầu nối | Mọi loại tin, mặc định 150 mỗi ngày, vượt là tự dừng |
| Thêm khách vào nhóm | Mặc định 150/ngày, 15/giờ, cách 2 phút; trần cứng 300/ngày, 30/giờ |
| Số lần mời một khách | Mặc định 1, tối đa 3, cách nhau tối thiểu 3 ngày |
| Khách mỗi chiến dịch | Tối đa 300 |
| "Không phản hồi" | 14 ngày sau Tin 1 (chỉ hiện nhãn, không nhắn lại) |

Các con số trên lấy từ mã và tài liệu tới 29/11/2026; giá trị đang đặt thật trên máy chủ có thể khác, xem tab Giới hạn.

### Cầu dao

Cầu dao tự ngắt mọi việc gửi tin và thêm nhóm khi có dấu hiệu bất thường: Zalo cảnh báo hoặc hạn chế, mất phiên đăng nhập, lỗi lạ, nhiều lỗi liên tiếp. Ngắt rồi giữ nguyên cho tới khi người bấm "Mở lại". Với nhiều tài khoản thì một tài khoản gặp vấn đề là tất cả dừng. Khi cầu dao dừng, trang Zalo (tab Tình trạng, làm lại 29/11/2026) hiện khối đỏ nói rõ hệ thống đã dừng gì, lý do kèm mã lỗi Zalo, mục "Bạn cần làm" theo từng loại, và nút Mở lại. Bạn không nên bấm Mở lại liên tục khi lỗi quay lại.

Một lớp cảnh báo sức khỏe tài khoản chỉ đọc và báo (không tự dừng gì): khẩn khi mất phiên không do người bấm, Zalo hạn chế, đăng nhập nhầm; lưu ý khi tỉ lệ tin lỗi 24 giờ từ 30% hoặc cầu nối mất quá 15 phút.

### Chế độ thử

Dữ liệu trên máy chủ là khách thật. Hệ thống mặc định ở chế độ thử: chỉ các số thử khai báo ở trang Zalo được nhắn, dù công tắc tự gửi đã bật. Chạy thật cần đặt biến `APP_ZALO_LIVE=true` trên máy chủ; tài khoản thứ hai còn biến riêng `APP_ZALO_LIVE_2`. Theo bàn giao 28/11, hai tài khoản đã chạy thật, còn đối chiếu nền lời mời kết bạn vẫn giữ phạm vi số thử.

### Mã lỗi Zalo đã gặp

| Mã | Gì xảy ra | Hệ thống làm gì |
| --- | --- | --- |
| Z122 | Khách không nhận tin từ người lạ, Tin 1 bị chặn | Lỗi riêng khách, không dừng gì; gửi lời mời kết bạn trước, khách đồng ý thì gửi lại Tin 1 một lần |
| Z223 | Danh sách lời mời đang chờ của tài khoản đầy (khoảng 50) | Lời mời chưa đi; tạm dừng riêng việc gửi lời mời đến 08:00 hôm sau; không ngắt cầu dao. Đừng đưa 223 vào danh sách lỗi riêng người |
| Z114 | Zalo không đọc được trạng thái cho một mã Zalo cũ lưu từ chiến dịch thử (ca 26/11) | Chỉ là kết quả đọc, không kích hoạt gửi lại |
| Z216 | Mã lạ: hệ thống chưa biết lỗi riêng một khách hay cả tài khoản | **Ý nghĩa chưa xác nhận.** Cầu dao dừng cho an toàn; người kiểm tra Zalo trên điện thoại rồi Mở lại, lỗi quay lại thì gửi mã. Cách xử lý Z216 đang được giữ nguyên theo bàn giao 28/11 |

Mã được coi là "lỗi riêng một người" chỉ khi nằm trong danh sách cấu hình của cầu nối (`ZALO_PERSON_ERROR_CODES`). Danh sách này còn trống khi tài liệu gốc viết; **tài liệu này không biết giá trị hiện tại trên máy chủ**. Chỉ bạn hoặc người SSH máy chủ mới đổi được; các mã khác (Z212, Z225...) chưa có ghi chú ý nghĩa trong repo.

## 10. Việc người dùng phải làm tay

Một số việc Adh không làm được (hoặc cố ý không làm) nên phải có người làm. Việc đụng máy chủ thật (đổi `.env`, tạo lại container, đổi mật khẩu) do bạn hoặc người SSH làm, trợ lý Claude không tự làm và hỏi bạn trước.

**Hằng tuần**

- Nhập file đơn J&T mới (bạn hoặc mẹ tự đăng nhập cổng J&T, xuất Excel, đưa vào Adh).
- Duyệt chiến dịch (bấm "Duyệt cho hệ thống tự gửi") và duyệt hoặc bỏ đề xuất của AI. AI và hệ thống không tự duyệt.
- Mỗi ngày xem trang Việc cần người thật xử lý; mẹ trả lời khách bằng Zalo thật trên điện thoại (chưa có kênh báo việc ngoài trang Adh).

**Khi có sự cố**

- Cầu dao dừng: mở Zalo trên điện thoại của tài khoản phụ xem có yêu cầu xác minh hay thông báo hạn chế không, rồi mới bấm Mở lại (xem mục 9).
- Mất phiên đăng nhập: vào tab Tình trạng, bấm Quét mã QR và quét bằng điện thoại của đúng tài khoản phụ.
- Khách muốn xóa dữ liệu: bạn thao tác "Xóa dữ liệu khách" (màn Yêu cầu của khách ghi nhận yêu cầu, hạn 15 ngày).

**Chuẩn bị mỗi tài khoản Zalo phụ mới**

1. SIM chính chủ, điện thoại đăng nhập Zalo; **đổi tên và ảnh đại diện** nói rõ là của shop (việc này làm trên điện thoại, không làm bằng mã).
2. Mẹ (Zalo thật) kết bạn với tài khoản mới, rồi bạn tra và xác nhận mẹ làm phó nhóm cho riêng tài khoản đó.
3. Tạo khóa riêng cho cầu nối và quét QR đăng nhập; đặt hạn mức thấp rồi nâng dần.

**Việc đang nợ**

- Quyền dùng chung nhóm Tây Ninh - 01 có hạn đến khoảng 04/12/2026: kiểm tra và gia hạn trước lúc hết hạn.
- Chạy trọn vòng đối soát J&T thật (`--doi-soat`), báo lại chỗ lệch.
- Tên miền thật (hiện đang là tên miền tạm), rồi mới in giấy A5; in thử một tờ và quét QR bằng điện thoại.
- Sao lưu cơ sở dữ liệu ra ngoài máy chủ (đang hoãn) và thử khôi phục trên máy cô lập; chưa có bằng chứng đã thử.
- Trả lời hai câu hỏi đang chờ: đơn đổi ghi thế nào trong file J&T, và có dùng tiền tố `NHOM-` cho đơn bán trong nhóm không (mục 11).
- Gỡ các màn nhắn tay sau khi tự gửi chạy ổn trên thật.
- Cập nhật các tài liệu cũ trong repo (file quy tắc \`CLAUDE.md\`, hướng dẫn nhiều tài khoản Zalo) cho khớp thực tế mới; xem mục 11.

## 11. Điểm còn mở và chưa xác nhận

Tài liệu này viết từ mã và tài liệu trong nhánh `main` tới PR #195 (29/11/2026), không phải từ việc mở máy chủ. Vì vậy các mục dưới đây là những điều **chưa biết** hoặc **chưa ai chốt**.

### Chưa xác nhận trên máy chủ thật

- Công tắc nào đang bật: nấc AI trả lời (Tắt, Nháp, Tự động), thả tim, khách quay lại, tự tạo nhóm, nhắc lần 2 và 3, tự đối chiếu phó nhóm (PR #191), `/advisor`. Xem dải đầu trang Zalo.
- Phản hồi đầu tiên của khách thật với Tin 1 mới, tỉ lệ khách đồng ý kết bạn, tỉ lệ Zalo chặn tin người lạ (Z122). Ghi nhận 28/11: trong 11 lời mời thật cần theo dõi của tài khoản phụ 1, chưa thấy ai đã là bạn trên Zalo; ít nhất một khách đã được đánh dấu "đã kết bạn" bằng tay nhưng Zalo vẫn cho thấy lời mời đang chờ. Trạng thái "đã kết bạn" trên Adh chưa đủ để cho phép thêm vào nhóm.
- Nhóm dùng chung: chưa thấy tài khoản 1 tự thêm khách vào Tây Ninh - 01. Phải chờ diễn biến tự nhiên của chiến dịch rồi đọc sổ lượt thêm.
- Ca đánh dấu "đã kết bạn" bằng tay khi chưa có mã Zalo: nếu sau đó Zalo xác nhận đã là bạn mà Adh vẫn thiếu liên kết thì có thể phải sửa cách quét (bàn giao 28/11 đã nêu).
- Phó nhóm: cấu hình mẹ ở tài khoản phụ 1 là kiểu cũ chưa có dấu phiên; tài khoản phụ 2 chưa lưu cấu hình mẹ. Vai trò thật sự của mẹ ở từng nhóm chưa được xác minh lại từ Zalo.
- Mã lỗi Z216 (và Z212, Z225): nghĩa chưa biết; giá trị `ZALO_PERSON_ERROR_CODES` hiện đặt chưa biết.
- AI nhận diện từ chối, soạn trả lời và đề xuất chiến dịch chưa được ai báo kết quả với câu tiếng Việt thật.
- Thử A5 và xem từng trang trên điện thoại thật.

### Hiểu lầm cũ cần tránh

Một số tài liệu trong repo ghi **khác** với tài liệu này. Khi hai nơi mâu thuẫn, tin mã chạy trên `main` và tài liệu mới nhất:

- File quy tắc dự án (`CLAUDE.md`) mục 0 là ảnh chụp ngày 24/11 và ghi "chưa lần nào chạy Zalo thật": đã cũ. Bàn giao 28/11 đúng hơn.
- Bản nghiệp vụ cũ (23/11) còn ghi AI kèm chữ ký "Trợ lý AI của ...", Tin 2 (link nhóm), một tài khoản duy nhất, trần 25: tất cả đã đổi.
- Hướng dẫn nhiều tài khoản ghi "chưa kiểm chứng với tài khoản thứ hai thật": bàn giao 28/11 cho thấy đã chạy thật.

### Đang chờ bạn quyết

1. **Đơn đổi** được ghi thế nào trong file J&T (mã đơn có chữ gì, tên hàng có chữ gì, hay trạng thái hãng ghi gì). Có câu trả lời là mở khóa bộ lọc đơn đổi và mẫu chiến dịch có đơn đổi, không phải sửa mã.
2. **Đơn bán trong nhóm** có ghi mã bắt đầu bằng `NHOM-` không, để trang Hiệu quả đo đúng.
3. **Người trả lời khách trong nhóm và kênh báo việc** cho mẹ ngoài trang Adh (ví dụ qua Zalo). Bản bàn giao 28/11 nêu hướng giai đoạn 2: Hàng việc và tài khoản nhân viên trong Adh, báo qua Zalo, danh mục hàng từ TikTok Shop; hiện đứng ngoài production (PR nháp #150).
4. **Ai đánh dấu "đã vào nhóm" khi khách tự vào** mà hệ thống chưa phát hiện được rời nhóm.
5. **Ngưỡng tự dừng khi khách từ chối nhiều** (đề xuất 5% sau 20 tin) và thử A/B.
6. **Pháp lý:** chưa đăng ký hộ kinh doanh; chưa có xác nhận luật sư về việc nhắn khách chưa đồng ý, về việc gửi nội dung tin khách cho DeepSeek, và về hạn trả lời yêu cầu dữ liệu. SMS và ZBS đang hoãn.

### Rủi ro cần biết

- **Zalo khóa tài khoản phụ:** cầu nối dùng thư viện không chính thức. Khi một tài khoản bị khóa, khách của nó chờ (không chuyển sang tài khoản khác); mẹ vẫn là phó nhóm nên nhóm không mất người quản lý. Chưa có "kế hoạch khi bị khóa" viết sẵn.
- **TikTok Shop** (nhận định của người viết, **chưa kiểm chứng điều khoản hiện hành**): Tin 1 nói thẳng "mua trên nhóm giảm 10% so với TikTok". Các sàn thương mại điện tử thường cấm kéo khách ra ngoài và có thể hạn chế gian hàng. TikTok là kênh bán chính nên nên đọc điều khoản người bán.
- **Zalo không trả lời đầy đủ:** Adh đọc được "không còn thấy lời mời" nhưng không biết ai thu hồi hay từ chối; không dùng đó làm bằng chứng khách đã từ chối.
- **Mật khẩu quản trị** đã đổi 22/11 và không ghi ở đâu; hỏi bạn khi cần.
