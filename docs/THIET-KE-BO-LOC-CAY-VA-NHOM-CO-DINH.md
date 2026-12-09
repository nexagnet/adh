# Bộ lọc dạng cây "và / hoặc / không", khu vực chọn nhiều và nhóm Zalo cố định

Ngày 09/12/2026. Người yêu cầu: Phùng Việt. Trạng thái: **đã có mã** (migration V78), tắt mặc định theo nghĩa "không điền gì thì chạy y như trước". Nằm trong phạm vi "chọn khách và mời" của `docs/PHAM-VI.md`; **không** đụng thời tiết hay nhiệt độ (đang đóng băng).

## 1. Vì sao làm

Hai chiến dịch chủ dự án cần mà bộ lọc cũ (chỉ "và") không diễn đạt được:

1. **Mời mọi khách Miền Trung và Miền Nam, trừ khách (mua ít VÀ có đơn hoàn).**
2. **Chiến dịch riêng cho khách mua ít có đơn hoàn, tất cả vào một nhóm chung.**

"Mua ít" tạm là 1 đến 2 lần, sửa được trên form.

## 2. Mô hình

`CustomerFilter` vẫn là một nút "và" của các điều kiện lá cũ. Thêm ba trường (cuối cùng của record):

| Trường | Ý nghĩa |
|---|---|
| `includeAreas` | **Chỉ gồm** các khu vực này (miền, vùng, tỉnh, `U` = chưa rõ). Trống là mọi nơi. Khách chưa rõ tỉnh chỉ vào khi chọn `U`. Dùng cùng `excludeAreas` (loại trừ vẫn áp dụng). |
| `anyOf` | **Hoặc**: khách phải thỏa ÍT NHẤT MỘT bộ lọc con (mỗi bộ lọc con là một nút "và"). |
| `not` | **Không**: khách không được thỏa bộ lọc con nào (mỗi bộ lọc con là một nút "và", nên "trừ (A VÀ B)" là một phần tử; "trừ A và trừ B" là hai phần tử). |

- Bộ lọc con lại có `anyOf` và `not`; tối đa **3 tầng** và **8 nút** (`MAX_DEPTH`, `MAX_NODES`), vượt thì báo lỗi.
- JSON cũ đọc lại y như trước (trường mới thiếu = rỗng). Hàm tạo 18 tham số cũ còn đó.
- Thay đổi nhỏ về số lần mua: "đúng 1 lần" do người điền không còn bị gộp thành "mặc định" (bộ lọc con cần nó). Ở nút gốc, (1,1) vẫn không đổi tập khách gốc.
- Số lần mua trong nút gốc quyết định **tập khách gốc** (chỉ khách mua đúng 1 lần, hay cả khách mua nhiều lần). Nhánh "hoặc" đòi số lần mua ngoài khoảng đó bị từ chối (nếu không sẽ không khớp ai mà không báo). Muốn mời khách mua nhiều lần cùng khách mua 1 lần, đặt nút gốc "từ 1 đến 20 lần".
- Nhóm điều kiện trống không được chấp nhận (một nhóm "không" trống sẽ loại hết khách). Form bỏ qua nhóm để trống.

### SQL (`CustomerFilterSql`)
- Mỗi nút sinh điều kiện "và" của nó, tham số có tiền tố theo nút (`o0_`, `n1_`...; nút gốc không tiền tố nên tên cũ không đổi).
- "Hoặc": `AND COALESCE(((TRUE ...) OR (TRUE ...)), FALSE)`. "Không": `AND NOT COALESCE((TRUE ...), FALSE)` cho từng nhóm. `COALESCE` để điều kiện nhận NULL (ví dụ khách chưa có ngày mua gần nhất hay chưa có đối soát) coi là KHÔNG khớp, nên nhóm "không" không loại nhầm khách mà nó không nhắm tới.
- Cây **chỉ làm hẹp**: mọi điều kiện cũ ở nút gốc vẫn là "và", khách từ chối, bị chặn, cần kiểm tra, đã từng được mời vẫn bị loại ở truy vấn gốc.
- Không có chữ tự do nào đi vào SQL (chỉ số, mã khu vực, danh sách trắng).

### Khách có đơn hoàn mà bị gắn "Cần kiểm tra"
`CustomerClassifier` chỉ gắn "Cần kiểm tra" khi **đơn mới nhất** của khách còn kẹt (đang chạy quá 30 ngày) hoặc có trạng thái lạ. **Đơn hoàn (đang hoàn, đã hoàn) tự nó không gắn cờ**, nên khách có đơn hoàn bình thường không rơi khỏi chiến dịch. Nhưng khách có đơn hoàn VÀ một đơn mới hơn đang kẹt hoặc lạ thì vẫn bị cờ loại (đúng luật cũ, không đổi). Phần xem trước nay có dòng cảnh báo **"N khách khớp điều kiện nhưng đang bị gắn Cần kiểm tra nên chiến dịch KHÔNG mời họ"** kèm đường dẫn tới danh sách khách cần kiểm tra (`CampaignPreview.Result.heldForReview`, `ContactService.countHeldForReview`). Chưa kiểm bằng dữ liệu thật trên máy chủ: hãy bấm "Xem trước" với bộ lọc thật và đọc dòng này.

## 3. Nhóm Zalo cố định (V78)

Cột `invitation_campaign.pinned_group_id` (khóa ngoại, không `ON DELETE SET NULL`: xóa nhóm đang ghim bị từ chối, không lặng lẽ bỏ ghim). Ghim ở form tạo chiến dịch hoặc ở tab "Nhóm Zalo và khách quay lại" của chiến dịch (`POST /campaigns/{id}/pinned-group`, ghi nhật ký `NHOM_CO_DINH_CHIEN_DICH`).

Luật:
- Chỉ ghim được nhóm **đang nhận khách, đã có mã nhóm Zalo và link** (`InviteService.requirePinnableGroup`).
- Khách của chiến dịch chưa được xếp nhóm chỉ được thêm vào **đúng nhóm đó**: `ZaloAutoService.choose` bỏ qua xếp theo khu vực. Khách đã có nhóm hoặc đang giữ chỗ nhóm khác giữ nguyên (đổi ghim chỉ ảnh hưởng khách chưa xếp).
- **Sức chứa = "số khách mục tiêu" của chính nhóm** (`zalo_group.target_customers`, đặt ở trang Nhóm Zalo). Đầy, tạm dừng, đóng, mất mã Zalo hay link thì khách **chờ** (hiện ở trang `/zalo`), không bao giờ tràn sang nhóm khác. Hãy đặt mục tiêu đủ lớn cho nhóm chung.
- Khách của chiến dịch ghim **không tính** là "chờ nhóm khu vực": không kéo theo đề xuất hay tạo nhóm mới (`ZaloGroupCreationService.waitingCustomers`, `eligibleMembers`, `GroupService.friendedWaiting`).
- Các chỗ cũ chọn nhóm theo khu vực cũng theo ghim: giữ chỗ khi đánh dấu kết bạn tay, bấm link, gợi ý ở danh sách lời mời, ngữ cảnh "Nhóm Zalo" của AI trả lời, danh sách chờ ở `/zalo`.
- Hai tài khoản phụ: mỗi nhóm thuộc một tài khoản. Khách của tài khoản kia chỉ vào được nhóm này khi nhóm đã bật **dùng chung** (`ZaloSharedGroupGrants`, trang Zalo); chưa thì họ chờ. Ghim không đổi cách chia khách giữa hai tài khoản.
- Ghim **không đổi** hạn mức, khoảng nghỉ, khung giờ, cầu dao, chế độ thử; không thêm đường gọi Zalo.
- AI đề xuất (`/advisor`, đang đóng băng) chưa biết ghim nhóm hay nhóm "hoặc/không": `ProposalValidator` có danh sách khóa riêng nên khóa mới bị từ chối.

## 4. Giao diện `/campaigns` (tab Tạo chiến dịch)

- Bước 1: ô **Nhóm Zalo cố định** (không bắt buộc).
- "Lọc khách kỹ hơn": **Chỉ gồm khu vực** (ô chọn Miền, "Chưa rõ", và danh sách vùng/tỉnh); **Trừ khách** (2 nhóm, mỗi nhóm là các điều kiện "và"); **Hoặc** (2 nhóm).
- "Bắt đầu từ mẫu" có thêm hai mẫu dựng sẵn: **Miền Trung và Nam, trừ khách mua ít có đơn hoàn** và **Khách mua ít có đơn hoàn**.
- "Xem trước số khách khớp" liệt kê từng điều kiện (kể cả khu vực và nhóm trừ) và số khách mỗi điều kiện loại, cộng cảnh báo khách bị "Cần kiểm tra".

### Cách tạo hai chiến dịch
1. **Trung và Nam trừ (mua ít và hoàn):** chọn mẫu "Miền Trung và Nam, trừ khách mua ít có đơn hoàn" (điền sẵn "mua từ 1 đến 20 lần", chỉ gồm Miền Trung và Miền Nam, nhóm "Trừ khách 1" = mua từ 1 đến 2 lần và có đơn hoàn). Sửa "1 đến 2" nếu muốn "mua ít" là số khác. Xem trước, tạo, duyệt như thường.
2. **Mua ít có đơn hoàn vào một nhóm chung:** tạo nhóm Zalo chung ở trang Nhóm Zalo (đang nhận khách, có mã và link, "số khách mục tiêu" đủ lớn), chọn mẫu "Khách mua ít có đơn hoàn", chọn nhóm đó ở ô "Nhóm Zalo cố định", xem trước, tạo, duyệt. Khách khớp cả hai chiến dịch chỉ nhận ở chiến dịch tạo trước, nên **tạo chiến dịch 2 trước** nếu muốn nhóm khách này chỉ đi qua nhóm chung.
3. Mỗi chiến dịch lấy tối đa số khách trần mỗi chiến dịch (`maxCampaign`, 300 mặc định); khách nhiều hơn thì dùng "tự nhận khách mới" hoặc tạo thêm chiến dịch.

## 5. Không làm
- Điều kiện nhiệt độ hay thời tiết (đóng băng; cần chủ dự án duyệt riêng).
- Giao diện cây nhiều tầng tùy ý: form chỉ có 2 nhóm "trừ" và 2 nhóm "hoặc" một tầng. Cây sâu hơn có trong mô hình và JSON nhưng chưa có form.
- Phân đoạn khách đặt tên riêng (đã có "mẫu" lưu bộ lọc, đủ dùng lúc này).

## 6. Test
`CustomerFilterTreeTest` (15 ca: khu vực chỉ gồm, hai chiến dịch trên dữ liệu mẫu, hoặc, không với giá trị NULL, tầng lồng nhau, tương thích JSON cũ, kiểm cứng cây sai, form và xem trước, tạo qua form kèm nhóm ghim, cảnh báo "Cần kiểm tra"). `ZaloAutoTest` thêm 4 ca nhóm ghim (đúng nhóm dù có nhóm khu vực còn chỗ, đầy thì chờ, tạm dừng thì chờ, không kéo tạo nhóm mới).
