# Adh: danh sách chỗ đáng review code (29/11/2026)

Bản đầy đủ (có từng mục kiểm khi review) nằm ở tài liệu Claude Docs "Adh: danh sách chỗ đáng review code" mà chủ dự án đã nhận. Đây là bản gọn để lưu trong repo. Số mục trỏ tới [tài liệu nghiệp vụ viết lại 29/11](NGHIEP-VU-VIET-LAI-2026-11-29.md). Đây là kết quả đọc code, chưa đổi gì trong code.

**Cao** là chỗ review từng dòng trước khi gộp. **Vừa** là chỗ review khi có thay đổi lớn.

| # | Chỗ cần review | Mức | Sai thì hại gì |
|---|---|---|---|
| 1 | Cổng gửi tin duy nhất `ZaloMessageService` | Cao | Nhắn trùng, vượt hạn mức, không dừng khi Zalo cảnh báo |
| 2 | Lưới chế độ thử `SafeZaloLink`, `TestMode` | Cao | Tin chạm khách thật lúc đang thử |
| 3 | Cầu nối `zalo-bridge` (hạn mức, sổ tin, mã lỗi) | Cao | Lớp chặn cuối cùng hỏng thì không còn gì giữ |
| 4 | Cầu dao và phân loại lỗi `ZaloAutoService` | Cao | Lỗi hệ thống bị coi là lỗi người, bị đốt hạn mức, Zalo khóa tài khoản |
| 5 | Điều kiện được liên hệ `ContactService` | Cao | Nhắn khách đã từ chối, khách mua nhiều lần ngoài ý |
| 6 | Số điện thoại, sổ từ chối, xóa dữ liệu `PrivacyService` | Cao | Nhắn lại người đã từ chối, hoặc mất dữ liệu |
| 7 | AI trả lời và nhận diện từ chối | Cao | AI hứa bừa, nhận mình là người, ghi nhầm từ chối |
| 8 | Tách dữ liệu theo tài khoản `ZaloAccountContext` | Cao | Khách của tài khoản này bị tài khoản kia nhắn |
| 9 | Triển khai, `.env`, đăng nhập | Cao | Bật chạy thật nhầm, lộ trang quản trị |
| 10 | Chiến dịch, bộ lọc, duyệt | Vừa | Mời nhầm tập khách |
| 11 | Đối chiếu bạn bè, lệch trạng thái, phó nhóm, nhóm dùng chung | Vừa | Báo sai trạng thái, thêm nhóm sai |
| 12 | Nhập đơn J&T và phân loại khách | Vừa | Sai số lần mua dẫn tới sai tập được mời |

## Thứ tự review đề xuất

1. `ZaloMessageService.deliver/startAttempt/finish` và `SafeZaloLink`.
2. Phân loại mã lỗi và cầu dao (`ZaloAutoService`, `zalo-bridge/src/config.mjs`, `classify.mjs`).
3. `ContactService.eligibleForSendFrom`, `approveForCampaign`, `CustomerFilterSql`.
4. `PrivacyService.erase` và mọi truy vấn có điều kiện `suppression`.
5. `ReplyValidator`, `AiGate`, `PiiMasker`, `RefusalClassifier`.
6. Mọi chỗ động vào `account_id` và `ZaloAccountContext`.
7. `github-deploy.sh`, `deploy.sh`, `cd.yml`, `SecurityConfig`.
8. Các phần còn lại.

## Từng chỗ: nằm ở đâu, kiểm gì, test đã có

### 1 và 2. Gửi tin, lời mời kết bạn, thêm nhóm (nghiệp vụ mục 5 và 9)

Nằm ở `zalo/ZaloMessageService`, `SafeZaloLink`, `safety/TestMode`, các bộ gửi `Zalo*Sender`, `ZaloGroupCreationService`, `zalo-bridge/src/bridge.mjs` và `guard.mjs`.

- Không có đường gửi nào ngoài `ZaloMessageService.deliver` và `ZaloLink`.
- Thứ tự trong `deliver`: khóa, dòng `DANG_GOI` cũ thì dừng, `blocker`, kiểm cầu nối và đúng tài khoản, rồi mới `startAttempt`. Dòng lượt gửi ghi TRƯỚC khi gọi cầu nối.
- Chỉ nhánh "cầu nối chắc chắn chưa chạm Zalo" (`notSent`) mới xóa dòng và không tính hạn mức. Mọi nhánh khác dừng cầu dao, không tự thử lại.
- Câu lệnh nhận chỗ của lời mời kết bạn trong `startAttempt` vừa đánh dấu vừa ghi sổ. Sửa điều kiện ở đó dễ làm gửi trùng.
- Phương thức mới ở `ZaloLink` phải được bọc kiểm số thử trong `SafeZaloLink`.
- Test: `ZaloAutoSendTest`, `ZaloAutoTest`, `FriendRequestSendTest`, `FollowupSendTest`, `StrangerBlockedResendTest`, `TestModeTest`, `TestModeLiveTest`, `ZaloMultiAccountSendTest`, `ZaloRestoreFenceTest`, Node `no-send.test.mjs`, `bridge.test.mjs`. Khoảng trống: chưa có test nào chạy với Zalo thật.

### 3 và 4. Hạn mức, cầu dao, mã lỗi Zalo (nghiệp vụ mục 9)

Nằm ở `ZaloMessageService` (`limits`, `totalDaily`, `friendDaily`, `consecutivePersonErrors`, `tripAndStop`), `ZaloAutoService`, `ZaloAutoSettings`, `ZaloLabels`, `zalo-bridge/src/config.mjs`, `classify.mjs`, `guard.mjs`.

- Mọi giá trị chỉnh được phải bị kẹp bởi trần cứng ở mã, không tin cấu hình trên web.
- Mã lạ mặc định là lỗi hệ thống và dừng cầu dao. Chỉ Z122 và Z223 là ngoại lệ ghi rõ. Z216 và mã lạ khác phải dừng. Đừng thêm mã vào `BRIDGE_PERSON_ERROR_CODES` khi chưa có bằng chứng thật.
- Cầu dao chỉ người bấm "Mở lại". Cảnh báo sức khỏe `ZaloHealthService` chỉ đọc.
- Ngày tính theo giờ Việt Nam (`startOfDay`, `inWindow`, `vnDayStart`).
- Test: `ZaloAutoTest`, `ZaloHealthTest`, `ZaloAccountScopeTest`, `StrangerBlockedResendTest`, Node `config.test.mjs`. Khoảng trống: mã Z216 và mã mới chỉ có test giả lập.

### 5. Chống gửi trùng (nghiệp vụ mục 3 và 9)

Nằm ở `ZaloMessageService.startAttempt/finish/leftover`, bảng `zalo_msg_log`, `invitation.friend_request_at`, `ZaloRestoreFence`, sổ `MessageLedger` và `AddLedger` ở cầu nối.

- Dòng `DANG_GOI` còn sót làm lần gửi kế tiếp dừng hẳn (`TIN_INTERRUPTED`).
- `ZaloRestoreFence` chặn gửi lại sau khi khôi phục DB cũ. Kiểm kỹ khi đổi `restore-test.sh`.
- Volume `/data` của cầu nối phải sống qua deploy.
- Thử lại lỗi đường truyền: tối đa ba lần, lịch ghi vào DB.
- Test: `StrangerBlockedResendTest`, `FriendRequestSendTest`, `ZaloRestoreFenceTest`. Khoảng trống: chưa có test chạy đua hai tiến trình.

### 6. Số điện thoại, sổ từ chối, xóa dữ liệu (nghiệp vụ mục 3 và 10; CLAUDE.md mục 5a)

Nằm ở `contact/PrivacyService`, `ContactService`, bảng `suppression`, `common/PhoneHash`, `inbox/RefusalReviewService`, `ComebackService`.

- Không có đường nào tự xóa dòng `customer` hay đặt `phone` về rỗng. Test khóa: `RefusalDetectionTest.khongBaoGioTuXoaKhachHayDienThoai`.
- Mọi truy vấn chọn khách để liên hệ phải có `NOT EXISTS suppression ... lifted_at IS NULL`. Dòng `ERASED` không bao giờ được gỡ.
- `erase` xóa mọi lô nhập chưa xác nhận (không chỉ của khách này) và xóa `import_error` bằng `LIKE` theo 9 số cuối. Có chủ ý nhưng ảnh hưởng ngoài khách cần xóa.
- `suppressPhone` phải cùng giao dịch với việc xóa.
- Test: `ContactAcceptanceTest`, `ContactWebTest`, `RefusalDetectionTest`, `ComebackTest`. Khoảng trống: chưa thấy test riêng cho hai điểm phụ của `erase`.

### 7. AI trả lời và nhận diện từ chối (nghiệp vụ mục 6)

Nằm ở `inbox/ReplyValidator`, `ReplyService`, `RefusalClassifier`, `RefusalReviewService`, `ZaloInboxService`, `ai/AiGate`, `ai/DeepSeekClient`, `bot/PiiMasker`, `advisor/AdvisorService`, `ZaloReplySender`.

- `ReplyValidator` là lưới cứng sau AI. Thêm nhánh "cho qua" nào ở đó là rủi ro lớn.
- Mọi lời gọi AI đi qua `AiGate`. Văn bản gửi AI đã qua `PiiMasker`, hồ sơ khách không có tên, số, địa chỉ, mã vận đơn, mã Zalo.
- AI lỗi hoặc không chắc thì lời mời chuyển `CANCELLED` và báo người, không tự ghi từ chối.
- Test: `ReplyValidatorTest`, `ReplyAssistantTest`, `ReplyContextTest`, `RefusalClassifierTest`, `WarrantyAssistantTest`, `AiGateTest`, `DeepSeekClientTest`. Khoảng trống: chưa đánh giá bằng câu tiếng Việt thật với DeepSeek thật; `PiiMasker` chủ yếu được thử gián tiếp qua `BotTextTest`.

### 8 và 11. Nhiều tài khoản, nhóm, phó nhóm, đối chiếu (nghiệp vụ mục 5 và 9)

Nằm ở `ZaloAccountContext`, `ZaloAccountRegistry`, `ZaloAccountBalancer`, `ZaloBridgeIdentity`, `ZaloGroupCreationService`, `GroupPlanner`, `ZaloDeputyService`, `ZaloDeputyReconcileService`, `ZaloSharedGroupGrants`, `ZaloFriendReconciliation`, `ZaloDrift`.

- Mọi truy vấn bảng có `account_id` và mọi khóa `app_setting` riêng từng tài khoản đi qua `ZaloAccountContext.sql()` và `settingKey`.
- Không chuyển khách sang tài khoản khác, không xoay vòng, không đổi IP hay dấu vân tay.
- Cầu nối lạ hoặc khác dấu đã xác nhận phải bị từ chối.
- Đối chiếu và lệch trạng thái chỉ gọi hàm đọc, và cần điều kiện thời gian trước khi báo.
- Phó nhóm vào nhóm trước rồi mới đặt phó nhóm; nhóm dùng chung mặc định tắt.
- Test: `ZaloAccountDataIsolationTest`, `ZaloAccountScopeTest`, `ZaloMultiAccount*Test`, `ZaloDeputyTest`, `ZaloDriftTest`, `CampaignFriendReconciliationTest`, `ZaloSharedGroupGrantsTest`, `GroupPlannerTest`, `ZaloGroupCreationTest`. Khoảng trống: chưa chạy với tài khoản thứ hai thật.

### 10. Chiến dịch, bộ lọc, duyệt (nghiệp vụ mục 4)

Nằm ở `ContactService` (`stillEligible`, `eligibleForSendFrom`, `mayContact`, `approveForCampaign`), `CustomerFilter`, `CustomerFilterSql`, `InviteService`, `CampaignController`, `ZaloCampaignIntake`, `advisor/ProposalValidator`.

- Nhánh khách mua nhiều lần của `eligibleForSendFrom` chỉ cần tồn tại MỘT lời mời của khách ở chiến dịch có `max_purchases` đủ lớn. Cần chắc lời mời đó không đã hủy hay của chiến dịch khác ngoài ý.
- `CustomerFilterSql` đi qua tham số, không ghép chuỗi. Khóa lạ hoặc kiểu sai bị từ chối.
- `mayContact` phải được gọi ở mọi chỗ sắp chạm Zalo, không dùng `stillEligible` trần.
- Kiểm quyền các nút duyệt chiến dịch, bỏ tạm dừng, Mở lại cầu dao: `SecurityConfig` chỉ bắt `OWNER` cho `/zalo/**` và hai đường `reconcile`.
- Test: `CustomerFilterTest`, `MultiPurchaseCampaignTest`, `CampaignRulesTest`, `CampaignPolicyTest`, `CampaignStepsTest`, `ZaloCampaignIntakeTest`, `ProposalValidatorTest`.

### 12. Nhập đơn J&T và phân loại khách (nghiệp vụ mục 7)

Nằm ở `imports/ImportService`, `SettlementImportService`, `customers/CustomerClassifier`, `CustomerRefresh`, `common/PhoneNormalizer`, `tools/jt-edge-sync`.

- `PhoneNormalizer` và `PhoneHash` phải cho ra cùng một dạng ở nhập đơn, sổ từ chối và cầu nối.
- Nhập lại cùng file hai lần không được tạo đơn hay khách trùng.
- Đơn trả, hủy, chưa giao không tính là mua thành công.
- Không lưu mật khẩu hay cookie J&T.
- Test: `JtImportTest`, `ImportAcceptanceTest`, `SettlementImportTest`, `FieldKeyTest`, `TabularReaderTest`. Khoảng trống: `--doi-soat` chưa chạy với J&T thật; quy ước ghi đơn đổi trong file J&T chưa rõ.

### 9. Triển khai, cấu hình, đăng nhập (nghiệp vụ mục 9 và 10)

Nằm ở `.github/workflows/cd.yml`, `ci.yml`, `image.yml`, `infra/deploy.sh`, `github-deploy.sh`, `auto-deploy.sh`, `backup.sh`, `restore-test.sh`, `docker-compose*.yml`, `.env` trên máy chủ (không trong repo), `security/SecurityConfig`, `LoginThrottle`.

- `github-deploy.sh` là lệnh ép buộc của khóa SSH: chỉ nhận `deploy <40 ký tự hex>`, rồi kiểm mã đó đang là đầu `main` và CI cùng ảnh đã xanh. Không bao giờ chạy lệnh từ phía người gọi.
- Tệp compose, script và `.env` không tự lên máy chủ. `deploy.sh` phải đọc `COMPOSE_FILE`, `COMPOSE_PROFILES` từ `.env`, nếu không cập nhật làm mất cầu nối 2.
- Lùi bản không lùi migration, nên migration mới phải tương thích ngược một bản. Không đổi tên migration đã gộp.
- Hai máy chạy cùng một `ADH_TAG`.
- `SecurityConfig`: đường công khai `/login`, `/app.css`, `/error`, `/n`, `/moi`, `/moi/**`, `/i/**`; CSRF chỉ bỏ qua cho `/i/**` và `/moi/**`. Đường công khai mới là thay đổi bảo mật cần review riêng.
- Test: `WebSecurityTest`, `LoginThrottleTest`, `LoginThrottleWebTest`, `EntryWebTest`, `infra/test-deploy.sh`, `test-github-deploy.sh`, `test-auto-deploy.sh`. Khoảng trống: cấu hình `.env` thật làm tay, không có kiểm tra tự động.

## Khoảng trống test chung

- Không có test nào chạy với Zalo hay DeepSeek thật, nên thời gian chờ, mã lỗi và độ chắc của AI là giả định.
- Chưa có test chạy đua hai tiến trình.
- Hai điểm phụ của `PrivacyService.erase` (xóa mọi lô nhập chưa xác nhận, `LIKE` 9 số cuối) chưa có test riêng.
- `PiiMasker` được thử gián tiếp.

## Lưu ý

Từ PR #205 các màn nhắn tay (`/today`, `/friends`, nút Đã nhắn, Đã kết bạn, Đã vào nhóm) đã bị gỡ khỏi code. Tài liệu nghiệp vụ 29/11 ở mục 8 và mục 10 còn nhắc tới chúng và cần cập nhật.
