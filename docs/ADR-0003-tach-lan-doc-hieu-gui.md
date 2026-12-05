# ADR-0003: Tách việc đọc, hiểu và gửi Zalo thành ba làn trong cùng một ứng dụng

Ngày: 02/12/2026. Trạng thái: **đã chấp nhận hướng, chưa code.** Người quyết: Phùng Việt (duyệt hướng 02/12/2026); Claude đề xuất. Các mục 3 đến 7 và 10 được bổ sung sau khi rà lại mã cùng ngày; gộp PR này là duyệt phần bổ sung. Căn cứ: `docs/DE-XUAT-TAI-CAU-TRUC.md` (khi khác nhau thì ADR này thắng).

## 1. Bối cảnh

- Gần như mọi việc định kỳ chạy trên một luồng (riêng đối chiếu kết bạn đã đẩy sang luồng khác). Việc đọc tin khách đứng sau kết bạn, thêm nhóm và gửi tin (`ZaloAutoScheduler.tickOne`).
- Đọc tin phụ thuộc AI: tắt AI thì không đọc, không lưu tin nào.
- Tin đến của khách đã có nơi lưu là `zalo_message` (V75: nguyên văn, giữ 90 ngày, chống trùng theo tài khoản và số thứ tự của cầu nối). Nhưng tin chỉ được ghi khi đến lượt xử lý, và lỗi ghi bị bỏ qua.
- Kế hoạch chốt đơn qua Zalo (từ bước R1) cần đọc gần thời gian thực.
- Máy chính chỉ có 2 GB RAM. Máy thứ hai chạy dự án khách và chỉ nhờ thêm cầu nối 2.
- Theo mã, hạn mức gửi không trực tiếp chặn việc đọc. Độ trễ thật chưa đo.

## 2. Quyết định

Giữ một ứng dụng, một cơ sở dữ liệu và hai máy như hiện nay, chia việc Zalo thành ba làn:

| Làn | Việc | Không được làm |
|---|---|---|
| **Đọc** (riêng từng tài khoản) | Kéo tin từ cầu nối, lưu ngay, đánh dấu chờ xử lý | Gọi AI, ghi lên Zalo, chờ hạn mức |
| **Hiểu** | Lấy tin đã lưu, phân loại bằng AI, tạo việc | Ghi lên Zalo |
| **Gửi** (một luồng) | Nơi duy nhất cho mọi việc **tự động** ghi lên Zalo | Nới hạn mức, khoảng nghỉ, khung giờ hay cầu dao |

Phạm vi là tin riêng. Sự kiện kết bạn vẫn đi theo đường hiện nay.

Quyết định này **đổi mục 6 của `KE-HOACH-CHOT-DON-ZALO-VA-API-JT.md` bản 3** (PR #251, chưa gộp; kế hoạch đã hủy ngày 05/12/2026, xem `PHAM-VI.md`): bước R1 dùng ứng dụng kéo tin (long-poll khi cần) thay cho cầu nối đẩy tin.

## 3. Làn đọc

1. **Không tạo nơi lưu chữ thứ hai.** `zalo_message` là nguồn tin. Thêm một bảng trạng thái xử lý (tên dự kiến `zalo_inbound_task`) trỏ tới dòng tin, xóa theo dòng tin: đường xử lý, mã lời mời, trạng thái, số lần thử, giờ thử lại. Bảng này không chứa chữ và không chứa mã Zalo. Thời hạn lưu giữ nguyên 90 ngày.
2. **Ghi chặt.** Tin và dòng trạng thái ghi trong cùng một giao dịch. Ghi lỗi thì không tăng con trỏ, vì cầu nối xóa tin đã được xác nhận. Không dùng đường ghi hiện nay của `ZaloMessageJournal.in`, vì đường đó nuốt lỗi.
3. **Chỉ lưu đúng nhóm người hiện đang được lưu:** người có lời mời đang chạy, khách từng từ chối quay lại (khi phần đó bật), khách đã vào nhóm. Người khác bỏ như hiện nay.
4. **Ghi `inbound_at` ngay lúc lưu**, không đợi AI. Tin nhắc dừng ngay khi tin của khách về tới ứng dụng.
5. **Điều kiện dừng đọc giữ nguyên** (cờ đọc tin, nấc, cầu dao dừng hẳn, đúng tài khoản), chỉ bỏ điều kiện AI đang bật. Riêng tin nhắc vẫn đòi AI bật như hiện nay, vì không phân loại được lời xin ngừng thì không nhắc.
6. Việc dọn dữ liệu cũ đang nằm trong nhịp đọc phải tiếp tục chạy.

## 4. Làn hiểu

| Tình huống | Xử lý |
|---|---|
| Nhiều tin của một khách | Xử lý theo thứ tự đến |
| AI lỗi, hết hạn mức, trả sai khuôn, không chắc | Như hiện nay: tạm dừng khách đó và báo người |
| AI tắt | Tin giữ trạng thái chờ. Khách đó bị chốt ở mục 5 (xem câu 5 ở mục 11) |
| Lỗi chương trình khi xử lý một tin | Thử lại tối đa 5 lần, giãn dần. Vẫn lỗi thì đánh dấu lỗi, tạo việc cho người. **Không chặn khách khác** (hiện nay một tin lỗi chặn mọi tin sau nó) |
| Tin quá khung trả lời 23 giờ | Vẫn qua nhận diện từ chối (lời xin ngừng không hết hạn). Không tự trả lời, không thả tim; việc cần đáp thì chuyển người |
| Sập giữa chừng rồi chạy lại | Không được tạo hai câu trả lời hay hai việc cho một tin; có test |
| Tin dồn nhiều sau khi bật lại AI | Giữ trần số tin mỗi nhịp như hiện nay |

## 5. Chốt trước khi gửi

Hai chốt, kiểm ở làn gửi **ngay trước** lời gọi Zalo. Cả hai chỉ làm việc gửi chặt hơn.

**5.1 Còn tin chưa xử lý.** Khách có tin đang chờ hoặc đang lỗi thì không làm việc gì hướng tới khách đó: mọi loại tin ở `ZaloMessageService` (gồm lời mời kết bạn, nhận kết bạn, nhờ kết bạn lại, thu hồi, tin nhắc, câu trả lời, tin mẫu), thêm vào nhóm, và đưa vào danh sách thành viên khi tạo nhóm. Người xử lý xong việc thì chốt mở. Thả tim không tính, vì nó là kết quả xử lý của chính tin đó.

**5.2 Việc đọc còn mới.** Chốt 5.1 không thấy tin còn nằm ở cầu nối. Vì vậy, khi việc đọc tin được bật, các việc ở 5.1 chỉ chạy nếu lần kéo tin thành công gần nhất của tài khoản đó không quá 60 giây. Quá hạn thì hoãn: không ngắt cầu dao, không tính hạn mức. Tin 1 không áp dụng (người chưa nhận Tin 1 thì cầu nối không giữ tin). Việc đọc tắt ở cấu hình thì hành vi như hiện nay.

**Còn hở:** tin đến sau lần kéo cuối và trước lời gọi Zalo vẫn không chặn được. Khoảng hở bằng một chu kỳ đọc khi mọi thứ khỏe, tối đa 60 giây.

## 6. Ai được ghi lên Zalo

| Việc ghi | Hiện chạy từ đâu | Sau khi tách |
|---|---|---|
| Gửi tin; gửi, nhận và thu hồi lời mời kết bạn | Bộ hẹn giờ | Làn gửi |
| Thêm vào nhóm | Bộ hẹn giờ | Làn gửi |
| Tạo nhóm, đặt và đối chiếu phó nhóm | Bộ hẹn giờ | Làn gửi |
| Thả tim | Chỗ đọc tin | Làn gửi, qua bảng trạng thái |
| Nút đặt lại phó nhóm (`ZaloGroupCreationService.retryDeputy`) | Luồng web | **Ngoại lệ:** giữ ở luồng web |
| Cho tài khoản vào nhóm dùng chung bằng link (`ZaloSharedGroupJoin.start`) | Luồng web | **Ngoại lệ:** giữ ở luồng web |

Chỉ có hai ngoại lệ trên, đều do người bấm, giữ nguyên các chốt hiện có. Thêm ngoại lệ phải sửa ADR này. Có test khóa danh sách chỗ gọi lệnh ghi.

Đăng nhập, đăng xuất, **Dừng ngay** và nghe lại là lệnh điều khiển phiên, không qua làn gửi. Dừng ngay không bao giờ được xếp hàng.

## 7. Mục tiêu và nghiệm thu

| Mục tiêu | Cách kiểm |
|---|---|
| 95% tin từ lúc cầu nối nhận tới lúc ứng dụng lưu xong không quá **5 giây**, khi cầu nối và ứng dụng khỏe (số đề xuất, đổi được) | Nhật ký ở bước 1, tính riêng từng tài khoản. Hai máy phải đồng bộ giờ |
| Việc gửi chậm không làm đọc chậm | Test: lệnh gửi treo 90 giây, tin vẫn được lưu |
| AI tắt hoặc lỗi không mất tin | Test |
| Một tin luôn lỗi không làm khách khác chờ | Test |
| Khách có tin chờ không bị gửi, kết bạn hay thêm nhóm | Test cho từng loại việc ở 5.1 |
| Hạn mức, khoảng nghỉ, khung giờ, cầu dao không đổi | Test hiện có vẫn xanh |

Để đạt 5 giây, làn đọc cần chu kỳ riêng khoảng 3 giây (hiện là 30 giây). **Đo lại sau bước 3: đã đạt thì không làm bước 4.**

## 8. Phương án đã cân nhắc

| Phương án | Được | Mất | Vì sao không chọn |
|---|---|---|---|
| Chỉ tăng số luồng hẹn giờ | Sửa một dòng | Đọc vẫn nằm trong cùng chuỗi, sau việc gửi | Không sửa đúng chỗ nghẽn, lại cho các việc khác chạy song song khi chưa kiểm |
| Tách dịch vụ riêng, thêm Redis hay hàng đợi | Ranh giới rõ | Tốn RAM, thêm thứ phải vận hành | Máy 2 GB; giai đoạn 1 không thêm dịch vụ nặng |
| Cầu nối đẩy tin sang ứng dụng | Trễ thấp | Cần mở chiều gọi mới từ máy thứ hai, vẫn phải có đường lấy bù | Kéo tin dùng đường hầm sẵn có |
| Thêm bảng tin đến riêng có chữ | Hàng đợi gọn | Chữ của khách nằm ở hai nơi, thêm một quy định lưu | `zalo_message` đã có tin và chống trùng |
| Đưa cả hai nút web vào hàng chờ gửi | Một đường ghi duy nhất | Người bấm không thấy kết quả ngay, thêm trạng thái | Chỉ hai nút, do người bấm; hiện web và bộ hẹn giờ đã chạy song song |
| Chuyển ứng dụng sang máy 6 GB | Dư RAM | Đụng máy đang chạy dự án khách | Rủi ro cho dự án khác, trái quy tắc hiện có |
| Viết lại từ đầu | Mã sạch | Mất các chốt an toàn đã có test | Chi phí và rủi ro quá lớn |

## 9. Hệ quả

### Được

- Tin khách không còn chờ việc gửi hay AI.
- AI tắt hoặc chậm vẫn không mất tin, với điều kiện ứng dụng kịp kéo trước khi cầu nối bỏ tin (300 tin, 24 giờ).
- Không tăng số lần gọi Zalo, vì đọc chỉ lấy từ bộ đệm của cầu nối.

### Mất

- Thêm bảng trạng thái: một migration và các dòng ở `infra/analytics/setup.sql`, nên PR đó phải gộp tay.
- Việc đọc trục trặc thì việc gửi tới khách đã nhận Tin 1 bị hoãn theo.
- Long-poll phải sửa cầu nối và triển khai cả hai máy (trên MatBao chỉ đụng thư mục cầu nối adh). Ứng dụng phải chạy được với cầu nối bản cũ: cầu nối cũ trả lời ngay, nên ứng dụng giữ khoảng nghỉ tối thiểu giữa hai lần kéo, không lặp liên tục.
- Nhiều luồng hơn, khó kiểm hơn.

### Rủi ro và cách chặn

| Rủi ro | Cách chặn |
|---|---|
| Khách vừa xin ngừng mà làn gửi vẫn gửi | Hai chốt ở mục 5 |
| Luồng mới quên đặt tài khoản Zalo, rơi về tài khoản 1 | Mọi việc chạy qua `ZaloAccountContext.run`; test hai tài khoản |
| Luồng mới bỏ qua chốt khóa sau khôi phục dữ liệu | Kiểm `ZaloRestoreFence` ở mọi làn |
| Chỗ đang ngầm dựa vào một luồng | Rà trạng thái dùng chung trước bước 3 |
| PR #253 và #254 đang giữ V76, V77 | Gộp chúng trước, bảng trạng thái lấy số kế tiếp |

## 10. Thứ tự làm

Mỗi bước một PR nhỏ, nền `main`. Chốt an toàn có trước khi chạy song song.

1. Ghi nhật ký thời gian mỗi vòng và độ trễ từ lúc khách nhắn tới lúc ứng dụng nhận.
2. Lưu tin và trạng thái, ghi `inbound_at` ngay, thêm hai chốt ở mục 5. Vẫn một luồng.
3. Tách làn đọc và làn hiểu sang bộ hẹn giờ riêng; chuyển thả tim sang làn gửi.
4. Long-poll giữa ứng dụng và cầu nối, **chỉ khi** sau bước 3 chưa đạt mục tiêu ở mục 7.

## 11. Chưa quyết trong ADR này

1. Có lưu tin của người chưa nhận Tin 1 không.
2. Có đọc tin do chính tài khoản phụ gửi (mẹ trả lời trên điện thoại) không.
3. Hết giờ chờ ở một tài khoản có được chỉ dừng tài khoản đó không.
4. Chia lại gói `zalo` (làm sau khi ba làn chạy ổn).
5. AI tắt thì có chốt lời mời kết bạn và việc thêm nhóm của khách đã nhắn không. **Đề xuất: có**, vì chưa biết khách nói gì. Đây là thay đổi so với hiện nay (AI tắt thì không đọc, việc gửi vẫn chạy).

## 12. Không đổi

Hạn mức, khoảng nghỉ cố định, khung giờ, cầu dao, chế độ thử, không né phát hiện, không luân phiên tài khoản, không tự xóa số điện thoại khách.
