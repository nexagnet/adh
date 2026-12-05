# Lộ trình triển khai kiến trúc ba làn (đọc, hiểu, gửi)

Ngày 02/12/2026. **Chủ dự án đã duyệt lộ trình ngày 02/12/2026**, kèm các đề xuất ở mục 10.

Căn cứ: `docs/ADR-0003-tach-lan-doc-hieu-gui.md` và mục 5, 6 của `docs/DE-XUAT-TAI-CAU-TRUC.md` (PR #257, đầu nhánh `da11357`, CI xanh, **chưa gộp**). Mã đối chiếu: `main` tại `0838526`.

> **05/12/2026:** phạm vi repo đã khóa ([PHAM-VI.md](PHAM-VI.md)). Kế hoạch chốt đơn và các phần phụ thuộc nó trong tài liệu này (đọc tin nhóm, API J&T, PR #251 đến #256) đã hủy. Phần ba làn vẫn áp dụng.

## 1. Mục tiêu và phạm vi

Tách việc Zalo trong cùng một ứng dụng thành ba làn: **đọc** (lưu tin ngay), **hiểu** (AI xử lý tin đã lưu), **gửi** (một luồng, nơi duy nhất tự động ghi lên Zalo). Tin của khách không còn chờ việc gửi hay AI.

Đích đo được: 95% tin từ lúc cầu nối nhận tới lúc ứng dụng lưu xong không quá 5 giây.

Không đổi: hạn mức, khoảng nghỉ cố định, khung giờ, cầu dao, chế độ thử, không né phát hiện, không thêm dịch vụ.

Ngoài phạm vi: đọc tin nhóm, chốt đơn, tạo đơn J&T.

## 2. Tổng quan

| Bước | PR | Việc | Độ phức tạp | Rủi ro | Đổi hành vi | Xong khi |
|---|---|---|---|---|---|---|
| 0 | không | Kiểm điều kiện trên máy chủ, chốt quyết định | Thấp | Thấp | Không | Đủ danh sách ở mục 4 |
| 1 | PR-1 | Ghi nhật ký đo | Thấp | Thấp | Không | Có số của ít nhất 3 ngày |
| 2 | PR-2 | Chuẩn bị mã | Trung bình | Thấp | Không | Test cũ xanh, không sửa kỳ vọng |
| 3 | PR-3 | Lưu tin trước, xử lý từ cơ sở dữ liệu | Cao | Cao | Ít | Một tin lỗi không chặn khách khác |
| 4 | PR-4 | Chốt "khách còn tin chưa xử lý" | Trung bình | Cao | Chặt hơn | Mọi loại việc có test chốt |
| 5 | PR-5 | Chốt "đọc còn mới", đọc không cần AI | Trung bình | Cao | **Có** | AI tắt không mất tin |
| 6 | PR-6 | Tách bộ hẹn giờ, chuyển thả tim | Cao | Cao | Thứ tự chạy | Lệnh gửi treo 90 giây vẫn lưu được tin |
| 7 | PR-7 | Long-poll, **chỉ khi** sau bước 6 chưa đạt 5 giây | Trung bình | Trung bình | Không | Đạt 5 giây |

Tổng độ phức tạp: **Cao**. Phần nặng nhất là PR-3 và PR-6.

Thứ tự gộp: PR-1 → PR-2 → PR-3 → PR-4 → PR-5 → PR-6 → đo lại → PR-7 nếu cần. Mở từng PR sau khi PR trước đã gộp (reviewer chỉ chấm PR nền `main`).

## 3. Chỗ đối chiếu mã làm thay đổi kế hoạch

| # | Phát hiện | Hệ quả cho lộ trình |
|---|---|---|
| 1 | `ZcaBridgeGateway.inbound` (dòng 116 đến 138) nuốt lỗi và trả danh sách rỗng, giống hệt khi không có tin | Chốt "đọc còn mới" không biết lần kéo có thành công. Phải sửa giao diện đọc trước (PR-2) |
| 2 | Xử lý tin chưa chống lặp: `ReplyService.handle` nối thêm chữ vào việc đang mở, `WarrantyService.take` cộng `message_count`. Soạn câu có gọi AI nên không bọc cả khối trong một giao dịch được | Chạy lại sau sự cố sẽ lặp. PR-3 phải thêm khóa chống lặp theo tin |
| 3 | `ZaloInboxService.answer` nuốt lỗi rồi vẫn tăng con trỏ | Muốn "thử lại 5 lần" phải để lỗi đi lên |
| 4 | Nhiều hàng chờ gửi chỉ xét 25 dòng đầu (`SCAN = 25`) | Chốt phải nằm trong câu truy vấn, nếu không khách bị chốt đứng đầu sẽ làm nghẽn người sau |
| 5 | Đọc tin chạy **sau** các lệnh gửi trong cùng một vòng | Khi còn một luồng, phải đưa bước kéo tin lên đầu vòng, nếu không chốt 60 giây sẽ hoãn nhầm |
| 6 | Quay lại ảnh cũ sau PR-3: con trỏ đã tăng, mã cũ không đọc bảng trạng thái | Tin đang chờ bị bỏ sót. Xem quy trình quay lui ở mục 8 |
| 7 | PR #253 giữ V76, PR #254 giữ V77. Flyway mặc định không cho chạy lùi số | Gộp cái nào trước thì lấy số trước, cái sau đổi số **trước khi** gộp |
| 8 | Lời mời kết bạn đã lọc `inbound_at IS NULL`. PR-5 làm `inbound_at` được ghi cả khi AI tắt | Khi AI tắt, khách đã nhắn sẽ **không bao giờ** được gửi lời mời kết bạn (hiện nay vẫn gửi). Chốt tạm thời chỉ còn ý nghĩa cho nhận kết bạn và thêm nhóm |
| 9 | Mục tiêu 5 giây chỉ đo đến lúc **lưu**. Câu trả lời còn chờ AI, vòng gửi 30 giây và khoảng nghỉ trả lời 30 giây | Ba làn chưa làm khách được trả lời nhanh hơn nhiều. Trước bước chốt đơn cần đo thêm độ trễ trả lời |
| 10 | Cầu nối đóng dấu giờ lúc **nó nhận** tin (`events.mjs`, `InboxBuffer.push`) | PR-1 đo được ngay không cần sửa cầu nối, nhưng không đo được đoạn từ lúc khách bấm gửi |

## 4. Bước 0: việc trước khi code

Chủ dự án hoặc người vào máy chủ làm:

1. Gộp PR #257 hoặc nêu chỗ cần sửa. PR-1 không phụ thuộc việc này.
2. Xem `.env`: `APP_ZALO_INBOX_ENABLED`, `APP_AI_ENABLED`, `BRIDGE_INBOX_ENABLED` ở **cả hai** cầu nối, khung giờ gửi. Nếu việc đọc đang tắt thì PR-1 không có số.
3. Hai máy đồng bộ giờ (NTP).
4. Xác nhận đường triển khai đang dùng: repo có cả workflow `cd` (chạy khi CI `main` xanh) và cron `auto-deploy.sh`. Cần biết cách giữ bản mới tới sau 22:00.
5. Chốt thứ tự gộp với PR #253, #254.

## 5. Mẫu mã phải theo

Đường dẫn tính từ `app/src/main/java/vn/shop/crm/`.

| Loại | Nguồn | Mẫu |
|---|---|---|
| Đặt tên | `zalo/ZaloFriendRequestSender.java` | `Zalo<Việc><Vai>`; migration `V<n>__ten_khong_dau.sql` kèm chú thích tiếng Việt (`V75`) |
| Lọc theo tài khoản | `zalo/ZaloFriendRequestSender.java:115` | `ZaloAccountContext.sql("i.account_id")`, `ZaloAccountContext.current()` |
| Điều kiện SQL dùng chung | cùng dòng trên | `testMode.onlyTestSql("c.phone")`; chốt mới viết theo kiểu này |
| Xử lý lỗi | `zalo/ZaloInboxService.java:168`, `:282` | Bắt `RuntimeException`, `log.warn` chỉ ghi tên lớp lỗi |
| Nhật ký | `zalo/ZaloInboxService.java` | Không nội dung tin, không số điện thoại; sự kiện nghiệp vụ qua `cfg.log(...)` |
| Dữ liệu | `zalo/ZaloMessageJournal.java:55` | `JdbcClient`, tham số đặt tên, `ON CONFLICT ... DO NOTHING` |
| Giành chỗ trước khi gọi Zalo | `zalo/ZaloMessageService.java:666` | `UPDATE ... WHERE` theo trạng thái, commit rồi mới gọi cầu nối |
| Lý do bị chặn | `zalo/ZaloMessageService.java:73` | enum `Block` có nhãn tiếng Việt |
| Giao dịch | `inbox/RefusalReviewService.java:96`, `inbox/ComebackService.java` | `@Transactional` hoặc `TransactionTemplate` |
| Test | `app/src/test/java/vn/shop/crm/zalo/ZaloMultiAccountInboxTest.java` | `AbstractPostgresTest`, `@Import(ZaloTestConfig.class)`, tắt hẹn giờ bằng `initial-delay-millis=3600000`, AssertJ, tên test tiếng Việt |
| Khóa hình dạng | `ZaloGatewayShapeTest`, `zalo-bridge/test/no-send.test.mjs` | Test đọc mã để khóa danh sách chỗ gọi |

Chưa có mẫu trong repo cho: nhiều bộ hẹn giờ riêng, và bảng trạng thái xử lý tin đến có thử lại giãn dần. Hai phần này phải thiết kế mới ở PR-3 và PR-6.

## 6. Chi tiết từng PR

### PR-1: Đo (không migration)

**Sửa:** `zalo/ZaloAutoScheduler.java`, `zalo/ZaloInboxService.java`.

- Mỗi vòng, mỗi tài khoản: một dòng nhật ký thời gian từng phần (sự kiện kết bạn và thêm nhóm, gửi, từng hook).
- Mỗi lần kéo có tin: số tin, độ trễ lớn nhất và trung vị (`now - m.at`), số tài khoản nội bộ.
- Test: dòng nhật ký không chứa nội dung tin, mã Zalo hay số điện thoại.

Hai dòng nhật ký:

- `DO_NHIP account=1 tong_ms=76 nghe_them_nhom_ms=35 tu_gui_ms=0 ZaloInboxService_ms=14 ...`
- `DO_TRE_LUU account=1 ms=1234` (từ lúc cầu nối nhận tới lúc lưu; số âm là đồng hồ hai máy lệch)

**Sau khi gộp:** để chạy ít nhất 3 ngày. Trên máy chủ, lấy số của tài khoản 1 (đổi `account=2` cho tài khoản kia):

```bash
zcat -f ~/adh-logs/adh_app-*.log* | grep -o 'DO_TRE_LUU account=1 ms=-*[0-9]*' | sed 's/.*ms=//' | sort -n \
  | awk '{a[NR]=$1} END{if(NR) print "so_tin="NR, "p50="a[int((NR+1)/2)], "p95="a[int((NR*95+99)/100)], "max="a[NR]}'
```

Ghi số nền vào tài liệu này.

### PR-2: Chuẩn bị mã, không đổi hành vi

**Sửa:** `zalo/ZaloInboxReader.java`, `zalo/ZcaBridgeGateway.java`, `SafeZaloLink`, `zalo/ZaloInboxService.java`, bản giả trong `ZaloTestConfig`.

- `inbound` trả thêm cờ "kéo thành công" (ví dụ `Pull(boolean ok, List<Inbound> messages)`). Cầu nối trả `enabled=false` được coi là **không** thành công.
- Tách `process` thành hai phần: **định đường** (chỉ đọc cơ sở dữ liệu: lời mời đang chạy, khách quay lại, khách đã vào nhóm, hay bỏ) và **xử lý**.

**Nghiệm thu:** test hiện có xanh mà không sửa kỳ vọng.

### PR-3: Lưu trước, xử lý từ cơ sở dữ liệu

**Migration (số theo mục 3 dòng 7):**

- Bảng `zalo_inbound_task`: `message_id` (khóa chính, trỏ `zalo_message`, `ON DELETE CASCADE`), `account_id`, `route`, `invitation_id`, `state` (`PENDING`, `DONE`, `FAILED`), `attempts`, `next_attempt_at`, `created_at`, `updated_at`. Không chữ, không mã Zalo, không số điện thoại.
- Cột chống lặp ở `reply_draft` và `warranty_case` (mã tin đã áp dụng gần nhất).
- Thêm dòng vào `infra/analytics/setup.sql`, nên **chủ dự án đọc diff và gộp tay**.
- Thêm bảng vào danh sách `TRUNCATE` của `AbstractPostgresTest`.

**Mã:**

- Đường ghi chặt mới (không dùng `ZaloMessageJournal.in`): tin và dòng trạng thái trong một giao dịch; ghi lỗi thì không tăng con trỏ.
- Ghi `inbound_at` ngay lúc lưu.
- Đường không cần xử lý (khách đã vào nhóm mà trợ lý trả lời và bảo hành đều tắt) ghi thẳng `DONE`.
- Xử lý đọc `PENDING` theo thứ tự đến của từng khách, tối đa 20 tin mỗi nhịp. Mã Zalo lấy lại từ lời mời (kiểm kỹ khi code: `zalo_uid` hay `zalo_target_uid`).
- Lỗi chương trình: thử lại tối đa 5 lần, giãn dần, rồi `FAILED`. Khách khác vẫn chạy.
- Điều kiện đọc **giữ nguyên** (vẫn đòi AI bật), nên PR này gần như không đổi hành vi nhìn thấy.

**Test:** một tin luôn lỗi không chặn khách khác; chạy lại giữa chừng chỉ có một việc, một câu nháp; hai tài khoản không lẫn; người ngoài ba nhóm không được lưu; ghi lỗi thì con trỏ đứng yên.

### PR-4: Chốt "khách còn tin chưa xử lý"

**Sửa:** lớp mới `zalo/ZaloInboundGate`; `ZaloFriendRequestSender`, `ZaloFriendAcceptSender`, `ZaloFriendAskSender`, phần thu hồi lời mời, `ZaloFollowupSender`, `ZaloReplySender`, `ZaloWelcomeSender`, `ZaloInviteSender`, `ZaloAutoService.addNext`, `ZaloGroupCreationService.eligibleMembers`, `ZaloMessageService`, `ZaloQueueView`, trang `/handoffs`.

- Hai lớp: điều kiện `NOT EXISTS` trong truy vấn chọn ứng viên, và kiểm lại ngay trước lời gọi Zalo (`Block.INBOUND_PENDING`, nhãn "Khách còn tin chưa xử lý").
- `refId` khác nghĩa theo loại tin (trả lời: mã câu nháp; tin mẫu: mã việc quay lại; còn lại: mã lời mời), nên chốt phải đổi đúng ra mã khách.
- Danh sách tin chờ và tin lỗi ở `/handoffs`, nút "Đã xem" để người mở chốt.
- Thả tim không bị chốt.

**Test:** từng loại việc một test; 25 khách bị chốt đứng trước thì khách thứ 26 vẫn được xử lý.

### PR-5: Chốt "đọc còn mới", đọc không cần AI

**Điều kiện trước:** `BRIDGE_INBOX_ENABLED` bật ở cả hai cầu nối, nếu không mọi việc ngoài Tin 1 sẽ bị hoãn.

- Kéo và lưu tin chuyển lên **đầu** `tickOne`; xử lý vẫn là hook như cũ.
- Nhớ giờ kéo thành công gần nhất của từng tài khoản. Sau khi khởi động lại, chưa kéo được thì chưa gửi.
- Quá 60 giây: hoãn (`Block.INBOUND_STALE`, "Chưa đọc được tin mới của khách"), không ngắt cầu dao, không tính hạn mức. Không áp dụng cho Tin 1. Việc đọc tắt ở cấu hình thì như cũ.
- Tách `running()` thành "đang đọc" và "đang hiểu". Tin nhắc đòi **cả hai** (`ZaloFollowupSender.java:85`); rà `ReplyController` và `ZaloAutoController`.
- Test hiện có gọi thẳng bộ gửi khi bật đọc tin sẽ phải kéo tin trước.

**Test:** AI tắt vẫn lưu tin và tin nhắc dừng; đọc lỗi thì hoãn, đọc được thì tự chạy lại; Tin 1 không bị ảnh hưởng.

**Triển khai:** gộp sau 22:00, sáng hôm sau xem trang `/zalo` và nhật ký.

### PR-6: Tách bộ hẹn giờ

**Rà trước khi sửa:** `ZaloAutoSettings` (cầu dao, con trỏ), `ZaloAccountContext`, bộ đếm trong `AiGate`, `ZaloAccountRegistry`, mọi biến nhớ trong các bộ gửi.

- Làn đọc: chu kỳ riêng khoảng 3 giây, tài khoản này không chờ tài khoản kia, không chạy chồng chính nó, kiểm `ZaloRestoreFence`, chạy trong `ZaloAccountContext.run`.
- Làn hiểu: một luồng riêng.
- **Bẫy:** khai báo một bean `TaskScheduler` sẽ thay bộ mặc định của Spring Boot cho mọi `@Scheduled`. Phải khai báo cả bộ mặc định một luồng và chỉ rõ `scheduler = ...` cho làn mới.
- Thả tim: làn hiểu ghi yêu cầu vào bảng trạng thái, làn gửi thực hiện (cần thêm cột nếu PR-3 chưa có).
- Cảnh báo "không đọc được" không in lại mỗi 3 giây.
- Test khóa danh sách chỗ gọi lệnh ghi Zalo (ADR mục 6).

**Test:** lệnh gửi treo 90 giây, tin vẫn được lưu; hai tài khoản; một cầu nối chậm không làm tài khoản kia chậm.

**Sau khi gộp:** đo lại bằng nhật ký của PR-1.

### PR-7: Long-poll (chỉ khi chưa đạt)

- Cầu nối: `GET /inbox?after=&wait=`. Ứng dụng giữ khoảng nghỉ tối thiểu để chạy được với cầu nối cũ.
- Triển khai cả hai máy; trên MatBao chỉ đụng thư mục cầu nối adh.

## 7. Phụ thuộc

```mermaid
flowchart LR
  A["Bước 0"] --> P1["PR-1 đo"]
  P1 --> P2["PR-2 chuẩn bị"]
  ADR["Gộp PR #257"] --> P3
  M["Chốt số migration với #253, #254"] --> P3
  P2 --> P3["PR-3 lưu"] --> P4["PR-4 chốt khách"] --> P5["PR-5 chốt đọc"] --> P6["PR-6 tách làn"]
  P6 --> D{"Đạt 5 giây?"}
  D -- chưa --> P7["PR-7 long-poll"]
  D -- rồi --> R["R2, C1, C2, D1"]
  P7 --> R
```

**Với kế hoạch chốt đơn (PR #251):**

- Chuỗi A1 đến B2 (PR #252 đến #256) làm song song được: không đụng `zalo/` hay `inbox/`, chỉ chung `AbstractPostgresTest`, `setup.sql` và số migration.
- PR-1 đến PR-6 thay cho phần tin riêng của R1.
- **Đọc tin nhóm (cũng thuộc R1) chưa có thiết kế.** Cần trước D1.
- Tự dừng tạo đơn khi Zalo cảnh báo (mục 13.7) phải xong trước C2.
- Nên viết ADR cho việc dùng API J&T và AI tự tạo đơn trước khi gộp PR #255, #256.
- Trước C1 phải trả lời hai câu: có lưu tin của người chưa nhận Tin 1 không, có đọc tin mẹ tự trả lời trên điện thoại không.

**Làm sau, tách riêng:**

- Lỗi mạng của một tài khoản chỉ dừng tài khoản đó: đổi hành vi cầu dao, **cần duyệt**.
- Chia gói `zalo` thành `gateway`, `read`, `send`, `group` và test cấm phụ thuộc vòng: khi không còn PR nào đang mở đụng gói này.
- Rút gọn `CLAUDE.md`: chủ dự án gộp tay.

## 8. Rủi ro, triển khai và quay lui

| Rủi ro | Mức | Cách chặn |
|---|---|---|
| Khách vừa xin ngừng vẫn bị gửi | Cao | PR-4 và PR-5 có trước PR-6. Còn hở tối đa một chu kỳ đọc |
| Chốt làm ngừng việc gửi vì cầu nối không đọc được | Cao | Kiểm cờ trước PR-5; lý do hiện rõ trên `/zalo`; Tin 1 không bị chốt |
| Câu trả lời hoặc việc bị lặp | Cao | Khóa chống lặp và test chạy lại ở PR-3 |
| Luồng mới rơi về tài khoản 1 | Cao | `ZaloAccountContext.run`, test hai tài khoản |
| Lỗi chạy song song mới lộ ra ở PR-6 | Trung bình | Tách PR-6 riêng, rà trạng thái dùng chung trước |
| Thử lại gọi AI nhiều lần làm hết hạn mức AI | Thấp | Trần 5 lần, giãn dần |
| Máy 2 GB | Thấp | Chỉ thêm vài luồng, không thêm dịch vụ; xem RAM sau PR-6 |

**Mỗi PR:** mô tả theo `.github/pull_request_template.md`, đánh dấu vùng rủi ro, review kỹ, chờ reviewer tự động, gộp ngoài khung gửi.

**Quay lui:** lùi ảnh không lùi migration; migration chỉ thêm. Từ PR-3 trở đi, trước khi lùi phải đếm dòng `PENDING`. Còn dòng chờ thì người xem các tin đó ở `/zalo/chat` và xử lý tay.

## 9. Kiểm tra

```powershell
cd app; ./mvnw verify
```

```powershell
cd zalo-bridge; npm ci --ignore-scripts; npm test
```

Trên máy Windows này một số test lỗi do môi trường; kết quả chuẩn là CI.

## 10. Cần chủ dự án quyết

| # | Câu hỏi | Đề xuất | Cần trước |
|---|---|---|---|
| 1 | Duyệt các phần bổ sung của ADR-0003 (PR #257)? | Duyệt | PR-3 |
| 2 | Khi AI tắt, khách đã nhắn có bị dừng lời mời kết bạn (vĩnh viễn) và tạm chốt nhận kết bạn, thêm nhóm không? | Có | PR-5 |
| 3 | PR-3 hay #253 gộp trước? | Cái nào sẵn sàng trước thì gộp trước | PR-3 |
| 4 | Một tài khoản lỗi mạng chỉ dừng tài khoản đó? | Để sau khi xong ba làn | Việc làm sau |

## 11. Chưa kiểm

- Chưa chạy ứng dụng hay test; mọi nhận định dựa trên đọc mã.
- Chưa vào máy chủ, chưa đo độ trễ thật.
- Chưa review mã các PR #251 đến #256.
