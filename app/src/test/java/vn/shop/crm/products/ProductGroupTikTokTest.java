package vn.shop.crm.products;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.ai.AiClient;
import vn.shop.crm.ai.AiGate;
import vn.shop.crm.ai.AiProperties;
import vn.shop.crm.ai.AiUsage;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.contact.CustomerFilter;
import vn.shop.crm.contact.ProductGroup;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.imports.TikTokImportService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Nhóm hàng theo sản phẩm TikTok: nhập file, nối mã vận đơn, gán nhóm, lọc khách, đề xuất AI chờ duyệt, không lưu thông tin người mua. */
class ProductGroupTikTokTest extends AbstractPostgresTest {

    private static final String SHIP_HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái,Nội dung hàng hóa\n";

    // Cột người mua (tên, số điện thoại, địa chỉ) có trong file nhưng không bao giờ được lưu.
    private static final String TIKTOK = "Order ID,Order Status,Seller SKU,Product Name,Variation,Quantity,Tracking ID,Buyer Username,Recipient,Phone #,Detail Address\n"
            + "5001,Completed,AO-DH-L,Áo điều hòa quạt 2 chiều,Size L,1,T1,nguoimua_bi_mat,Nguyen Van Bi Mat,0987000111,99 Duong Bi Mat\n"
            + "5002,Completed,PIN-20K,Pin sạc 20000mAh cho áo,,1,T2,nguoimua2,Tran Thi Bi Mat,0987000222,98 Duong Bi Mat\n"
            + "5003,Completed,AO-DH-L,Áo điều hòa quạt 2 chiều,Size L,1,T3,nguoimua3,Le Bi Mat,0987000333,97 Duong Bi Mat\n"
            + "5003,Completed,PIN-20K,Pin sạc 20000mAh cho áo,,1,T3,nguoimua3,Le Bi Mat,0987000333,97 Duong Bi Mat\n"
            + "5004,Cancelled,AO-DH-L,Áo điều hòa quạt 2 chiều,Size L,1,,nguoimua4,Pham Bi Mat,0987000444,96 Duong Bi Mat\n";

    @Autowired
    ImportService imports;
    @Autowired
    TikTokImportService tiktok;
    @Autowired
    ProductGroupService groups;
    @Autowired
    ContactService contacts;
    @Autowired
    AiUsage usage;

    private void importShipments(String... rows) {
        String csv = SHIP_HEADER + String.join("\n", rows) + "\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
    }

    private TikTokImportService.Report importTikTok(String csv) {
        long id = tiktok.createBatch("don-tiktok.csv", csv.getBytes(StandardCharsets.UTF_8));
        var view = tiktok.open(id, null);
        // Không chọn cột người mua: lần nhập chỉ lưu thông tin sản phẩm, không đọc cột người mua và không tạo khách (xem TikTokCustomersTest cho trường hợp chọn).
        Map<TikTokImportService.Field, String> productOnly = new EnumMap<>(TikTokImportService.Field.class);
        view.suggested().forEach((f, h) -> {
            if (!f.buyer()) {
                productOnly.put(f, h);
            }
        });
        return tiktok.commit(id, new TikTokImportService.Mapping(view.headerRow(), productOnly));
    }

    /** A viết tắt "adh" (từ khóa không nhận ra), B "Pin", C "adh" kèm pin. */
    @BeforeEach
    void setUp() {
        importShipments(
                "T1,DH1,05/01/2026 09:00:00,A,0900000001,1 Duong A Xa B Hà Nội,Giao thành công,adh",
                "T2,DH2,05/01/2026 09:00:00,B,0900000002,2 Duong A Xa B Cần Thơ,Giao thành công,Pin",
                "T3,DH3,05/01/2026 09:00:00,C,0900000003,3 Duong A Xa B Bình Dương,Giao thành công,bo adh");
        contacts.approveAllCandidates();
    }

    private List<String> names(CustomerFilter f) {
        return contacts.eligibleNotInvited(50, null, f).stream().map(ContactService.Invitee::name).sorted().toList();
    }

    private static CustomerFilter bought(ProductGroup g) {
        return CustomerFilter.builder().bought(CustomerFilter.Mode.ANY, g).build();
    }

    private static CustomerFilter notBought(ProductGroup g) {
        return CustomerFilter.builder().notBought(g).build();
    }

    @Test
    void tuKhoaCuKhongNhanRaChuVietTat() {
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).isEmpty(); // "adh" không khớp từ khóa
        assertThat(names(bought(ProductGroup.PIN))).containsExactly("B");
    }

    @Test
    void nhapFileNoiTheoMaVanDonVaChiLuuThongTinSanPham() {
        var report = importTikTok(TIKTOK);
        assertThat(report.validRows()).isEqualTo(4);
        assertThat(report.withoutTracking()).isEqualTo(1); // đơn đã hủy chưa có vận đơn
        assertThat(report.orders()).isEqualTo(3);
        assertThat(report.linkedOrders()).isEqualTo(3);
        assertThat(report.products()).isEqualTo(2);
        assertThat(report.newProducts()).isEqualTo(2);

        assertThat(jdbc.sql("SELECT count(*) FROM tiktok_product").query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM tiktok_order_item").query(Long.class).single()).isEqualTo(4);
        // không có dấu vết thông tin người mua ở bất kỳ bảng TikTok nào
        String dump = jdbc.sql("SELECT coalesce(string_agg(t::text, ' '), '') FROM (SELECT * FROM tiktok_product) t")
                .query(String.class).single()
                + jdbc.sql("SELECT coalesce(string_agg(t::text, ' '), '') FROM (SELECT * FROM tiktok_order_item) t")
                .query(String.class).single();
        assertThat(dump).doesNotContain("Bi Mat").doesNotContain("0987").doesNotContain("nguoimua");
        // file gốc (có thông tin người mua) bị xóa sau khi xác nhận
        assertThat(jdbc.sql("SELECT max(length(file_content)) FROM import_batch WHERE kind = 'TIKTOK'")
                .query(Long.class).single()).isZero();
        // nhập lại cùng file không nhân đôi
        importTikTok(TIKTOK);
        assertThat(jdbc.sql("SELECT count(*) FROM tiktok_order_item").query(Long.class).single()).isEqualTo(4);
        assertThat(jdbc.sql("SELECT count(*) FROM tiktok_product").query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void chuaGanThiKhongDoiKetQuaLocVaGanRoiThiLocDung() {
        importTikTok(TIKTOK);
        // chưa duyệt gì: kết quả lọc y như từ khóa cũ
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).isEmpty();
        assertThat(names(bought(ProductGroup.PIN))).containsExactly("B");

        groups.assign("AO-DH-L", List.of(ProductGroup.AO_DIEU_HOA), "admin");
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).containsExactly("A");
        // C có đơn T3 gồm áo và pin, mà pin chưa duyệt: cả đơn T3 còn theo từ khóa cũ ("bo adh" không nhận ra gì)
        assertThat(names(notBought(ProductGroup.AO_DIEU_HOA))).containsExactly("B", "C");

        // đơn nhiều dòng hàng: khi cả áo lẫn pin đã duyệt thì C là khách mua cả hai (T3)
        groups.assign("PIN-20K", List.of(ProductGroup.PIN), "admin");
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).containsExactly("A", "C");
        assertThat(names(CustomerFilter.builder().bought(CustomerFilter.Mode.ANY, ProductGroup.AO_DIEU_HOA)
                .notBought(ProductGroup.PIN).build())).containsExactly("A");
        assertThat(names(bought(ProductGroup.PIN))).containsExactly("B", "C");
        assertThat(names(CustomerFilter.builder().bought(CustomerFilter.Mode.ALL, ProductGroup.AO_DIEU_HOA, ProductGroup.PIN)
                .build())).containsExactly("C");

        // bỏ gán thì quay về từ khóa
        groups.unassign("AO-DH-L");
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).isEmpty();
    }

    @Test
    void nhapFileTikTokTruocKhiCoDonJtVanNoiDuoc() {
        importTikTok(TIKTOK.replace("T1", "T9"));
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).isEmpty();
        groups.assign("AO-DH-L", List.of(ProductGroup.AO_DIEU_HOA), "admin");
        importShipments("T9,DH9,05/01/2026 09:00:00,D,0900000009,9 Duong A Xa B Hà Nội,Giao thành công,adh");
        contacts.approveAllCandidates();
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).contains("D");
    }

    @Test
    void khongChoGanNhomKhongHopLe() {
        importTikTok(TIKTOK);
        assertThatThrownBy(() -> groups.assign("AO-DH-L", List.of(), "admin")).isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> groups.assign("AO-DH-L", List.of(ProductGroup.CHUA_RO), "admin"))
                .isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> groups.assign("KHONG-CO", List.of(ProductGroup.PIN), "admin"))
                .isInstanceOf(ImportException.class);
    }

    @Test
    void goiYTuKhoaChiDuyetNhomCuTheVaTenHangRoiVaoPhuKienKhacDuocBaoRa() {
        importTikTok(TIKTOK);
        // "Pin sạc..." nhận ra pin; "Áo điều hòa..." nhận ra áo: cả hai được duyệt; sản phẩm chỉ có chữ lạ thì để người xem
        importTikTok("Seller SKU,Product Name,Tracking ID\nQUAT-1,Quạt rời mini,T2\n");
        importShipments("T8,DH8,05/01/2026 09:00:00,H,0900000008,8 Duong A Xa B Hà Nội,Giao thành công,adh");
        assertThat(groups.acceptKeywordGuesses("admin")).isEqualTo(2);
        var rows = groups.products(true);
        assertThat(rows).extracting(ProductGroupService.Row::key).containsExactly("QUAT-1");
        // T8 (chữ bố mẹ gõ "adh") chưa có trong file TikTok nên nằm ở danh sách "Phụ kiện khác"; T3 đã nối nhưng còn dòng QUAT-1 ở T2
        var other = groups.otherGoods(10);
        assertThat(other).extracting(ProductGroupService.GoodsLine::goods).contains("adh");
        assertThat(other).extracting(ProductGroupService.GoodsLine::goods).doesNotContain("bo adh"); // T3 đã đủ nhóm từ TikTok
    }

    // ---------------- AI ----------------

    private ProductGroupService withAi(AiClient client, boolean enabled) {
        AiProperties props = new AiProperties(enabled, "khoa", "m", "https://api.deepseek.com", 100, 10, 300);
        return new ProductGroupService(jdbc, new ProductClassifiers(Map.of("llm", ProductClassifierBackend.of(
                new ProductAiClassifier(new AiGate(client, props, usage, Clock.systemUTC())))), "llm"));
    }

    @Test
    void aiChiDeXuatVaChiCoTacDungKhiDuyet() {
        importTikTok(TIKTOK);
        AtomicInteger calls = new AtomicInteger();
        List<String> sent = new java.util.ArrayList<>();
        ProductGroupService svc = withAi((system, user, json) -> {
            calls.incrementAndGet();
            sent.add(user);
            return "{\"items\":[{\"id\":1,\"groups\":[\"AO_DIEU_HOA\"],\"confidence\":0.95},"
                    + "{\"id\":2,\"groups\":[\"PIN\"],\"confidence\":0.6},"
                    + "{\"id\":3,\"groups\":[\"PIN\"],\"confidence\":0.9}]}"; // id 3 không có trong lô
        }, true);
        var run = svc.askAi(null, 4);
        assertThat(run.aiOn()).isTrue();
        assertThat(run.suggested()).isEqualTo(2);
        assertThat(calls).hasValue(1);
        // chỉ tên sản phẩm đi cho AI: không có SKU, mã vận đơn hay thông tin người mua
        assertThat(sent.getFirst()).contains("Áo điều hòa quạt 2 chiều")
                .doesNotContain("AO-DH-L").doesNotContain("T1").doesNotContain("Bi Mat").doesNotContain("0987");
        // chưa duyệt: không đổi kết quả lọc
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).isEmpty();
        assertThat(svc.overview().aiPending()).isEqualTo(2);

        // duyệt hàng loạt chỉ lấy đề xuất chắc chắn (>= 0,85)
        assertThat(svc.acceptConfidentAi("admin")).isEqualTo(1);
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).containsExactly("A"); // C còn dòng pin chưa duyệt
        assertThat(svc.products(true)).extracting(ProductGroupService.Row::key).containsExactly("PIN-20K");
        // không hỏi lại sản phẩm đã có đề xuất hoặc đã hỏi
        svc.askAi(null, 4);
        assertThat(calls).hasValue(1);
        // bỏ đề xuất còn lại
        svc.dismissAi("PIN-20K");
        assertThat(svc.overview().aiPending()).isZero();
    }

    @Test
    void aiTatHoacLoiThiKhongLamHongGi() {
        importTikTok(TIKTOK);
        assertThat(withAi((s, u, j) -> "{}", false).askAi(null, 4).aiOn()).isFalse();
        var run = withAi((s, u, j) -> {
            throw new AiClient.AiUnavailableException("down");
        }, true).askAi(null, 4);
        assertThat(run.stoppedEarly()).isTrue();
        assertThat(run.suggested()).isZero();
        assertThat(groups.overview().unassigned()).isEqualTo(2);
    }

    @Test
    void doiChieuKhuonAiBoMucSaiKhuon() {
        var asked = List.of(new ProductAiClassifier.Item(1, "a", null), new ProductAiClassifier.Item(2, "b", null),
                new ProductAiClassifier.Item(3, "c", null), new ProductAiClassifier.Item(4, "d", null));
        String raw = "{\"items\":["
                + "{\"id\":1,\"groups\":[\"AO_DIEU_HOA\",\"PIN\"],\"confidence\":0.9},"
                + "{\"id\":2,\"groups\":[\"CHUA_RO\"],\"confidence\":0.9},"          // nhóm không gán được
                + "{\"id\":3,\"groups\":[\"PIN\"],\"confidence\":1.5},"               // độ chắc ngoài 0..1
                + "{\"id\":4,\"groups\":[],\"confidence\":0.9},"                      // rỗng
                + "{\"id\":1,\"groups\":[\"PIN\"],\"confidence\":0.9},"               // trùng id
                + "{\"id\":9,\"groups\":[\"PIN\"],\"confidence\":0.9}]}";             // id lạ
        var out = ProductAiClassifier.parse(raw, asked);
        assertThat(out).hasSize(1);
        assertThat(out.getFirst().groups()).containsExactlyInAnyOrder(ProductGroup.AO_DIEU_HOA, ProductGroup.PIN);
        assertThat(ProductAiClassifier.parse("không phải json", asked)).isEmpty();
        assertThat(ProductAiClassifier.prepare("a <<< b >>> c   d")).isEqualTo("a b c d");
    }

    @Test
    void docDuocCacKieuTraLoiLechKhuon() {
        var asked = List.of(new ProductAiClassifier.Item(1, "a", null), new ProductAiClassifier.Item(2, "b", null),
                new ProductAiClassifier.Item(3, "c", null));
        // mảng ở gốc
        assertThat(ProductAiClassifier.parse("[{\"id\":1,\"groups\":[\"PIN\"],\"confidence\":0.9}]", asked))
                .extracting(ProductAiClassifier.Suggestion::id).containsExactly(1L);
        // id dạng chuỗi số, nhãn viết thường, độ chắc dạng chuỗi
        var out = ProductAiClassifier.parse("{\"items\":[{\"id\":\"2\",\"groups\":[\"ao_dieu_hoa\",\"Pin\"],\"confidence\":\"0,8\"}]}", asked);
        assertThat(out).hasSize(1);
        assertThat(out.getFirst().id()).isEqualTo(2L);
        assertThat(out.getFirst().groups()).containsExactlyInAnyOrder(ProductGroup.AO_DIEU_HOA, ProductGroup.PIN);
        assertThat(out.getFirst().confidence()).isEqualTo(0.8);
        // id số thực nguyên (1.0) và nhóm là một chuỗi đơn thay vì mảng
        assertThat(ProductAiClassifier.parse("{\"items\":[{\"id\":3.0,\"groups\":\"PHU_KIEN_KHAC\",\"confidence\":1}]}", asked))
                .extracting(ProductAiClassifier.Suggestion::id).containsExactly(3L);
        // rào markdown và chữ thừa
        assertThat(ProductAiClassifier.parse("Đây là kết quả:\n```json\n{\"items\":[{\"id\":1,\"groups\":[\"PIN\"],\"confidence\":0.9}]}\n```\nHết.", asked))
                .hasSize(1);
        // vẫn bỏ mục sai nghĩa
        assertThat(ProductAiClassifier.parse("[{\"id\":\"x\",\"groups\":[\"PIN\"],\"confidence\":0.9},"
                + "{\"id\":1,\"groups\":[\"GI_DO\"],\"confidence\":0.9},{\"id\":2,\"groups\":[\"PIN\"],\"confidence\":\"cao\"}]", asked)).isEmpty();
        assertThat(ProductAiClassifier.parse("", asked)).isEmpty();
        assertThat(ProductAiClassifier.parse("null", asked)).isEmpty();
    }

    @Test
    void logBaTramKyTuDauKhiKhongDocDuoc() {
        String long400 = "x".repeat(400);
        assertThat(ProductAiClassifier.head(long400)).hasSize(300);
        assertThat(ProductAiClassifier.head("a\n  b")).isEqualTo("a b");
        assertThat(ProductAiClassifier.head(null)).isEqualTo("(null)");
    }

    @Test
    void hoiLaiSanPhamAiChuaTraLoiDuoc() {
        importTikTok(TIKTOK);
        AtomicInteger calls = new AtomicInteger();
        ProductGroupService svc = withAi((s, u, j) -> {
            // lần đầu AI trả sai khuôn, lần sau trả đúng
            return calls.incrementAndGet() == 1 ? "xin lỗi, tôi không hiểu"
                    : "[{\"id\":\"1\",\"groups\":[\"ao_dieu_hoa\"],\"confidence\":0.9},{\"id\":2,\"groups\":[\"PIN\"],\"confidence\":0.9}]";
        }, true);
        assertThat(svc.askAi(null, 4).suggested()).isZero();
        assertThat(svc.aiMisses()).isEqualTo(2);
        // đã đánh dấu đã hỏi nên bấm lại không hỏi nữa
        svc.askAi(null, 4);
        assertThat(calls).hasValue(1);
        assertThat(svc.resetAiMisses()).isEqualTo(2);
        assertThat(svc.aiMisses()).isZero();
        assertThat(svc.askAi(null, 4).suggested()).isEqualTo(2);
        assertThat(calls).hasValue(2);
        assertThat(svc.aiMisses()).isZero();
    }

    // ---------------- chạy một lần cho tên hàng bố mẹ gõ ----------------

    private static String json(String... items) {
        return "{\"items\":[" + String.join(",", items) + "]}";
    }

    @Test
    void chayMotLanXemTruocGhiKetQuaUuTienVaHoanTac() {
        // A "adh" (áo, nhưng từ khóa không nhận ra), B "Pin", C "bo adh"; D (thêm) "quat mini" là phụ kiện thật
        importShipments("T4,DH4,05/01/2026 09:00:00,D,0900000004,4 Duong A Xa B Hà Nội,Giao thành công,quat mini");
        // ví dụ bố mẹ gõ lẫn số điện thoại: không được đi cho AI, không được lưu vào bảng kết quả
        importShipments("T5,DH5,05/01/2026 09:00:00,E,0900000005,5 Duong A Xa B Hà Nội,Giao thành công,adh goi 0912345678");
        // tên hàng sạch nhưng AI không chắc: dưới ngưỡng, chờ duyệt tay
        importShipments("T6,DH6,05/01/2026 09:00:00,F,0900000006,6 Duong A Xa B Hà Nội,Giao thành công,adh goi");
        contacts.approveAllCandidates();
        List<String> sent = new java.util.ArrayList<>();
        ProductGroupService svc = withAi((system, user, j) -> {
            sent.add(user);
            // trả lời theo TÊN trong lô (thứ tự lô phụ thuộc cách sắp xếp của cơ sở dữ liệu)
            Map<String, String> answers = Map.of(
                    "adh", "\"groups\":[\"AO_DIEU_HOA\"],\"confidence\":0.95",
                    "adh goi", "\"groups\":[\"AO_DIEU_HOA\"],\"confidence\":0.7",
                    "bo adh", "\"groups\":[\"AO_DIEU_HOA\",\"PIN\"],\"confidence\":0.9",
                    "Pin", "\"groups\":[\"PIN\"],\"confidence\":0.99",
                    "quat mini", "\"groups\":[\"PHU_KIEN_KHAC\"],\"confidence\":0.9");
            List<String> out = new java.util.ArrayList<>();
            var m = java.util.regex.Pattern.compile("\\{\"id\":(\\d+),\"name\":\"([^\"]*)\"").matcher(user);
            while (m.find()) {
                String a = answers.get(m.group(2));
                if (a != null) {
                    out.add("{\"id\":" + m.group(1) + "," + a + "}");
                }
            }
            return json(out.toArray(new String[0]));
        }, true);

        var preview = svc.goodsPreview();
        assertThat(preview.distinctGoods()).isEqualTo(5);
        assertThat(sent).isEmpty(); // xem trước chưa gửi gì

        long run = svc.startGoodsRun(null, "admin");
        waitRun(svc, run);
        assertThat(sent).hasSize(1);
        assertThat(sent.getFirst()).doesNotContain("0912345678").contains("adh goi");
        assertThat(jdbc.sql("SELECT count(*) FROM goods_ai_rule WHERE goods LIKE '%0912345678%'").query(Long.class).single()).isZero();
        var row = svc.goodsRuns().getFirst();
        assertThat(row.status()).isEqualTo("DONE");
        assertThat(row.total()).isEqualTo(5);
        assertThat(row.applied()).isEqualTo(4);
        assertThat(row.skipped()).isEqualTo(1);

        // từ 0,85 có tác dụng ngay và đè từ khóa: A ("adh") giờ mua áo; B mua pin; C ("bo adh") mua cả áo lẫn pin
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).containsExactly("A", "C");
        assertThat(names(bought(ProductGroup.PIN))).containsExactly("B", "C");
        assertThat(names(notBought(ProductGroup.PIN))).contains("A", "D"); // D chỉ có quạt
        // dưới ngưỡng: chưa có tác dụng cho tới khi duyệt tay
        assertThat(svc.lowConfidence(10)).extracting(ProductGroupService.LowConfidence::goods).containsExactly("adh goi");
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).doesNotContain("F");
        assertThat(svc.approveGoods("adh goi")).isTrue();
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).contains("F");
        // không còn gì để hỏi
        assertThat(svc.goodsPreview().distinctGoods()).isZero();

        // sản phẩm TikTok đã duyệt thắng kết quả AI của tên hàng
        importTikTok("Seller SKU,Product Name,Tracking ID\nQUAT-X,Quạt mini rời,T1\n");
        groups.assign("QUAT-X", List.of(ProductGroup.PHU_KIEN_KHAC), "admin");
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).doesNotContain("A");

        // hoàn tác: quay về từ khóa cũ
        svc.undoGoodsRun(run);
        assertThat(svc.goodsRuns().getFirst().status()).isEqualTo("UNDONE");
        assertThat(jdbc.sql("SELECT count(*) FROM goods_ai_rule").query(Long.class).single()).isZero();
        assertThat(names(bought(ProductGroup.AO_DIEU_HOA))).isEmpty();
        assertThat(names(bought(ProductGroup.PIN))).containsExactly("B");
    }

    @Test
    void chayMotLanLoiThiDungVaGiuKetQuaDaCo() {
        ProductGroupService svc = withAi((system, user, j) -> {
            throw new AiClient.AiUnavailableException("down");
        }, true);
        long run = svc.startGoodsRun(null, "admin");
        waitRun(svc, run);
        assertThat(svc.goodsRuns().getFirst().status()).isEqualTo("FAILED");
        assertThat(jdbc.sql("SELECT count(*) FROM goods_ai_rule").query(Long.class).single()).isZero();
        // AI tắt: không bắt đầu được
        assertThatThrownBy(() -> withAi((s, u, j) -> "{}", false).startGoodsRun(null, "admin")).isInstanceOf(ImportException.class);
    }

    private static void waitRun(ProductGroupService svc, long run) {
        long end = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < end) {
            if (svc.goodsRuns().stream().noneMatch(ProductGroupService.RunRow::running)) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        throw new AssertionError("Lần chạy " + run + " không xong trong 20 giây");
    }

    // ---------------- đoán cột ----------------

    @Test
    void doanCotChoFileTiktokTiengAnhVaTiengVietVaKhongChonCotNguoiMua() {
        Map<TikTokImportService.Field, String> en = new EnumMap<>(TikTokImportService.Field.class);
        en.putAll(guess("Order ID", "Seller SKU", "SKU ID", "Product Name", "Variation", "Tracking ID", "Recipient", "Phone #"));
        assertThat(en).containsEntry(TikTokImportService.Field.TRACKING_NO, "Tracking ID")
                .containsEntry(TikTokImportService.Field.PRODUCT_NAME, "Product Name")
                .containsEntry(TikTokImportService.Field.SKU, "Seller SKU")
                .containsEntry(TikTokImportService.Field.VARIATION, "Variation");
        var vi = guess("Mã đơn hàng", "SKU người bán", "Tên sản phẩm", "Phân loại hàng", "Mã vận đơn", "Tên người mua");
        assertThat(vi).containsEntry(TikTokImportService.Field.TRACKING_NO, "Mã vận đơn")
                .containsEntry(TikTokImportService.Field.PRODUCT_NAME, "Tên sản phẩm")
                .containsEntry(TikTokImportService.Field.SKU, "SKU người bán");
        assertThat(vi.values()).doesNotContain("Tên người mua");
    }

    private Map<TikTokImportService.Field, String> guess(String... headers) {
        String csv = String.join(",", headers) + "\n" + "x,".repeat(headers.length - 1) + "x\n";
        long id = tiktok.createBatch("h.csv", csv.getBytes(StandardCharsets.UTF_8));
        return tiktok.open(id, null).suggested();
    }

    @Test
    void thieuCotBatBuocThiBaoLoi() {
        long id = tiktok.createBatch("h.csv", "Tracking ID,Product Name\nT1,x\n".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> tiktok.preview(id, new TikTokImportService.Mapping(1, Map.of())))
                .isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> tiktok.preview(id,
                new TikTokImportService.Mapping(1, Map.of(TikTokImportService.Field.TRACKING_NO, "Không có cột này"))))
                .isInstanceOf(ImportException.class);
    }
}
