# Rà soát kiến trúc và đề xuất tái cấu trúc (02/12/2026)

Nguồn: đọc mã trên `main` (`0838526`, tới PR #250) và trạng thái PR trên GitHub.
**Chưa làm:** chưa chạy ứng dụng, chưa vào máy chủ, chưa đọc nhật ký thật. Mọi con số thời gian bên dưới là mức chờ tối đa ghi trong mã, không phải số đo.

## 1. Kết luận

- Nghi ngờ về hạn mức đúng một phần. **Hạn mức không trực tiếp làm chậm việc đọc tin.** Gửi quá nhanh thì cầu nối từ chối ngay, không ngủ chờ.
- Nguyên nhân chính là **đọc và gửi chạy chung một luồng, nối đuôi nhau**.
- Việc "theo dõi tin nhắn" chưa phải một phần riêng. Nó là sản phẩm phụ của tính năng AI nhận diện khách từ chối.
- Hai máy chủ không phải vấn đề. Chỗ cần sửa là cách hai tài khoản bị buộc vào nhau trong mã.
- Không cần viết lại, không cần thêm dịch vụ (máy 2 GB không chịu thêm Redis hay hàng đợi).

## 2. Hiện đang chạy thế nào

```mermaid
flowchart TD
  T["Một luồng hẹn giờ, nghỉ 30 giây sau mỗi vòng"] --> A1["Tài khoản 1"]
  A1 --> K["Nghe kết bạn, đối chiếu bạn, thêm vào nhóm"]
  K --> S["Gửi: tin nhắc, nhận bạn, lời mời, Tin 1"]
  S --> I["ĐỌC tin khách"]
  I --> AI["Gọi AI từng tin, tối đa 20 tin"]
  AI --> O["Trả lời, tạo nhóm, đối chiếu lịch sử, sức khỏe"]
  O --> A2["Tài khoản 2: lặp lại từ đầu, qua đường hầm sang MatBao"]
  A2 --> T
```

## 3. Phát hiện, xếp theo mức nặng

### Nghiêm trọng 1: đọc tin đứng xếp hàng sau việc gửi

- `@EnableScheduling` ở `send/SendConfig.java`; không thấy `spring.task.scheduling.pool.size` trong `application*.yml` hay `infra/*.yml`. Mặc định Spring Boot là **một luồng** cho mọi việc định kỳ. Riêng hai bộ hẹn giờ đối chiếu kết bạn đã tự đẩy việc sang `applicationTaskExecutor`.
- `zalo/ZaloAutoScheduler.java` (`tickOne`): kết bạn và nhóm, rồi gửi, rồi mới đến các móc, trong đó có đọc tin (`ZaloInboxService`).
- Mức chờ tối đa của từng bước: thêm vào nhóm 45 giây, gửi 90 giây, tạo nhóm 120 giây, đọc lịch sử 120 giây, mỗi lượt AI 10 giây (trần 30).
- Hậu quả: tin khách đến phải chờ tới vòng sau, cộng thời gian của mọi việc đứng trước.
- Độ chắc: 0,95 về cấu trúc. Độ trễ thật: chưa đo.

### Nghiêm trọng 2: "theo dõi tin nhắn" bị phụ thuộc và bị khuyết

| Giới hạn | Chỗ trong mã |
|---|---|
| Tắt AI thì không đọc, không ghi tin nào | `ZaloInboxService.running()` đòi `classifier.aiEnabled()` |
| Tin sau chỉ được ghi khi tin trước đã qua xong AI và trả lời | vòng lặp trong `ZaloInboxService.poll()` |
| Cầu nối chỉ giữ tin của người đã nhận Tin 1 (hoặc tin link cũ; Tin 2 đã bỏ từ V47 nhưng mã vẫn kiểm sổ này); người khác bị bỏ | `zalo-bridge/src/bridge.mjs` (`onMessage`) |
| Tin đến được lưu ở `zalo_message` (V75), nhưng chỉ khi đến lượt xử lý, và lỗi ghi bị bỏ qua | `zalo/ZaloMessageJournal.java` |
| Không có tin do chính tài khoản gửi (mẹ trả lời trên điện thoại), không tin nhóm, không ảnh hay nhãn dán | `zalo-bridge/src/zca-adapter.mjs` (`selfListen: false`, lọc `ThreadType.User`) |
| Bộ đệm cầu nối tối đa 300 tin, 24 giờ | `zalo-bridge/src/events.mjs` |
| Trang chat không tự cập nhật, phải tải lại | `static/chat.js` chỉ cuộn xuống |

Độ chắc: 0,95.

### Cao 3: máy thứ hai kéo theo tài khoản 1

- Hai tài khoản chạy lần lượt trong cùng luồng, nên đường hầm sang MatBao chậm thì tài khoản 1 cũng chậm.
- Gửi tin mà hết giờ chờ thì lý do là `SYSTEM_ERROR:TIMEOUT`. Mã này không nằm trong `LOCAL_BRIDGE_CODES`, nên `haltsAllAccounts` **dừng cả hai tài khoản** (`ZaloAutoSettings.java`, `ZaloMessageService.java`).
- Một lần mạng chập chờn được xử lý giống một cảnh báo của Zalo.
- Đây có thể là chủ ý "không rõ thì dừng". Muốn đổi cần chủ dự án duyệt.
- Độ chắc: 0,85 (đọc mã, chưa tái hiện).

### Cao 4: cầu dao và hạn mức dính sang việc khác

- Cầu nối đếm **mọi** tin, kể cả tin trả lời, vào phanh 150 tin mỗi ngày. Chạm phanh thì cầu nối ngắt và Adh ngắt theo, chờ người mở lại.
- Khi cầu nối đang ngắt, tin riêng vẫn nhận, nhưng **sự kiện kết bạn bị bỏ** (`onFriendAdd: () => {}` trong `startReceiveOnly`). Việc đối chiếu bạn định kỳ chỉ bù được nếu đang bật.
- Độ chắc: 0,85.

### Cao 5: mã dồn vào một gói và phụ thuộc vòng

- Gói `zalo`: 75 tệp, khoảng 14.300 dòng, chiếm khoảng 40% mã Java.
- Phụ thuộc hai chiều: `zalo` với `inbox`, `zalo` với `invite`, `zalo` với `safety`, `zalo` với `common` (`AppSettings` gọi `ZaloAccountContext`).
- `ZaloAutoService` 1.077 dòng, `ZcaBridgeGateway` 1.014, `ZaloMessageService` 874.
- Sửa một chỗ phải hiểu gần cả khối. Đây là một lý do chính khiến dự án khó đọc.

### Vừa 6: tài liệu tự mâu thuẫn

- `CLAUDE.md` giữ cả quy tắc cũ lẫn mới và tự dặn phần nào đã lỗi thời (ví dụ RAM 6 GB rồi lại 2 GB, "chưa chạy thật" cạnh ghi chú production).
- Mọi phiên AI đều nạp cả tệp này, nên dễ làm theo ghi chú cũ.

## 4. Các PR #252 đến #256

- Cả năm đang CI xanh, không xung đột, và **không đụng tệp nào của `zalo` hay `inbox`**.
- Vướng quy trình: xếp chồng (cổng review chỉ chấm PR nền `main`) và có PR đụng `infra/` nên cần chủ dự án xem tay (#253, #254, #255).
- Chúng không gây ra các vấn đề ở mục 3. Chỗ sẽ vấp là các bước sau trong kế hoạch: **R1, C1, C2, D1** (đọc thời gian thực và chốt đơn).
- Lần rà soát này không review lại mã của năm PR.

## 5. Kiến trúc đề xuất

Một ứng dụng như cũ, chia thành ba làn không chờ nhau:

```mermaid
flowchart LR
  B1["Cầu nối 1 - Tencent"] --> R
  B2["Cầu nối 2 - MatBao"] --> R
  R["Làn ĐỌC, riêng từng tài khoản: lấy tin, lưu ngay"] --> DB[("zalo_message + trạng thái xử lý")]
  DB --> P["Làn HIỂU: AI phân loại, bảo hành, chốt đơn"]
  P --> Q[("Hàng chờ việc cần gửi")]
  Q --> W["Làn GỬI, một luồng: hạn mức, khoảng nghỉ, khung giờ, cầu dao"]
  W --> B1
  W --> B2
```

Quy tắc của ba làn:

1. Làn đọc không biết gì về hạn mức và AI.
2. Làn gửi là nơi duy nhất cho việc tự động ghi lên Zalo (hai nút người bấm trên web là ngoại lệ, xem ADR-0003 mục 6). Giữ nguyên mọi hạn mức.
3. Làn hiểu không gọi Zalo, chỉ ghi việc vào hàng chờ (gồm cả thả tim, hiện đang gọi thẳng từ chỗ đọc tin).

Máy chủ giữ nguyên: Tencent chạy ứng dụng, cơ sở dữ liệu và cầu nối 1; MatBao chỉ chạy cầu nối 2. Không chuyển ứng dụng sang MatBao vì máy đó còn chạy dự án khách.

## 6. Thứ tự làm (mỗi bước một PR nhỏ, nền `main`)

| Bước | Việc | Được gì | Đổi hành vi gửi? |
|---|---|---|---|
| 0 | Ghi nhật ký thời gian mỗi vòng và độ trễ từ lúc khách nhắn tới lúc Adh nhận | Có số thật để so | Không |
| 1 | Lưu tin và trạng thái xử lý ngay, thêm chốt trước khi gửi (vẫn một luồng) | Không mất tin khi AI tắt hay chậm; chốt an toàn có trước | Chỉ chặt hơn |
| 2 | Tách làn đọc và làn hiểu sang bộ hẹn giờ riêng | Đọc không còn chờ gửi | Không đổi hạn mức; đổi thứ tự chạy |
| 3 | Chỉ khi chưa đạt mục tiêu độ trễ: Adh giữ yêu cầu chờ tin (long-poll) tới cầu nối | Gần thời gian thực, dùng đúng đường hầm hiện có, không mở thêm chiều mạng | Không |
| 4 | Lỗi mạng của một tài khoản chỉ dừng tài khoản đó | Hai máy hết kéo nhau | **Có, cần duyệt** |
| 5 | Chia gói `zalo` thành `gateway`, `read`, `send`, `group`; thêm test cấm phụ thuộc vòng | Dễ hiểu, dễ sửa | Không (chỉ chuyển tệp) |
| 6 | Rút `CLAUDE.md` còn quy tắc đang hiệu lực, chuyển lịch sử sang `docs/` | Hết mâu thuẫn | Không (chủ dự án gộp tay) |

Bước 1 đến 3 thay cho R1 trong kế hoạch chốt đơn. Làm xong rồi mới tới R2, C1, C2, D1.

Rủi ro cần có test: khách vừa xin ngừng trong lúc làn gửi đang chuẩn bị nhắc. Chốt, làn hiểu khi hỏng và mục tiêu độ trễ ghi ở ADR-0003 mục 4, 5 và 7.

## 7. Cần chủ dự án quyết

1. Có lưu tin của người **chưa** nhận Tin 1 không (khách tự nhắn tới để mua)? Hiện bị bỏ. Chốt đơn cần việc này, nhưng nó mở rộng phạm vi đọc đã quy định.
2. Có đọc tin do chính tài khoản gửi (mẹ trả lời trên điện thoại) không?
3. Bước 4: hết giờ chờ ở một tài khoản có được chỉ dừng tài khoản đó không?

## 8. Những gì không đổi

Hạn mức, khoảng nghỉ cố định, khung giờ, cầu dao, chế độ thử, không né phát hiện, không luân phiên tài khoản, không tự xóa số điện thoại khách.
