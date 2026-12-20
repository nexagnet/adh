package vn.shop.crm.tiktok;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.contact.ProductGroup;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.imports.TikTokImportService;
import vn.shop.crm.products.ProductGroupService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Khách TikTok (18/12/2026): khóa theo số điện thoại hoặc ID TikTok, lưu tối thiểu, tùy chọn, và màn sản phẩm gian hàng. */
class TikTokBuyerTest extends AbstractPostgresTest {

    private static final String SHIP_HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái,Nội dung hàng hóa\n";
    private static final String HEADER = "Order ID,Order Status,Created Time,Seller SKU,Product Name,Variation,Tracking ID,Buyer Username,"
            + "Recipient,Phone #,Detail Address\n";

    @Autowired
    ImportService imports;
    @Autowired
    TikTokImportService tiktok;
    @Autowired
    TikTokBuyerService buyers;
    @Autowired
    TikTokShopService shop;
    @Autowired
    ProductGroupService groups;
    @Autowired
    ContactService contacts;
    @Autowired
    WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private TikTokImportService.Report importBuyers(String rows) {
        long id = tiktok.createBatch("don.csv", (HEADER + rows).getBytes(StandardCharsets.UTF_8));
        var view = tiktok.open(id, null);
        return tiktok.commit(id, new TikTokImportService.Mapping(view.headerRow(), view.suggested(), true));
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private static final String SAMPLE =
            // số đầy đủ: khóa theo số
            "5001,Completed,17/12/2026 10:00:00,AO,Áo điều hòa,L,T1,NguoiMua1,Nguyen Van Bi Mat,0987000111,99 Duong Bi Mat\n"
                    // số bị che: khóa theo ID (chữ thường)
                    + "5002,Completed,17/12/2026 11:00:00,PIN,Pin 20000,,T2,NguoiMua2,Tran Bi Mat,(+84)******12,98 Duong Bi Mat\n"
                    // cùng người (cùng ID), đơn thứ hai, không có số
                    + "5003,Completed,18/12/2026 09:00:00,AO,Áo điều hòa,L,T3,nguoimua2,Tran Bi Mat,,98 Duong Bi Mat\n"
                    // đơn nhiều dòng hàng: một đơn
                    + "5003,Completed,18/12/2026 09:00:00,PIN,Pin 20000,,T3,nguoimua2,Tran Bi Mat,,98 Duong Bi Mat\n"
                    // đơn hủy: không tính
                    + "5004,Cancelled,18/12/2026 09:00:00,AO,Áo điều hòa,L,,huy_don,Le Bi Mat,0987000444,97 Duong Bi Mat\n"
                    // không có ID cũng không có số: bỏ qua
                    + "5005,Completed,18/12/2026 09:00:00,AO,Áo điều hòa,L,T5,,Pham Bi Mat,**********,96 Duong Bi Mat\n"
                    // ID có @ ở đầu, số che bằng dấu *
                    + "5006,Completed,18/12/2026 09:00:00,AO,Áo điều hòa,XL,T6,@NguoiMua3,Vo Bi Mat,09****5678,95 Duong Bi Mat\n";

    @Test
    void khoaTheoSoNeuCoKhongThiTheoIdTikTok() {
        var report = importBuyers(SAMPLE);
        var b = report.buyers();
        assertThat(b).isNotNull();
        assertThat(b.result().buyers()).isEqualTo(3);
        assertThat(b.result().newBuyers()).isEqualTo(3);
        assertThat(b.result().withPhone()).isEqualTo(1);
        assertThat(b.result().orders()).isEqualTo(4); // 5001, 5002, 5003, 5006
        assertThat(b.cancelledRows()).isEqualTo(1);
        assertThat(b.skippedRows()).isEqualTo(1);
        assertThat(b.maskedPhoneRows()).isEqualTo(3); // số che ở 5002, 5005 (toàn *) và 5006
        assertThat(count("SELECT count(*) FROM tiktok_buyer")).isEqualTo(3);
        assertThat(jdbc.sql("SELECT phone FROM tiktok_buyer WHERE phone IS NOT NULL").query(String.class).single()).isEqualTo("+84987000111");
        assertThat(jdbc.sql("SELECT tiktok_id FROM tiktok_buyer ORDER BY tiktok_id").query(String.class).list())
                .containsExactly("nguoimua1", "nguoimua2", "nguoimua3");
        // người thứ hai có hai đơn (5002, 5003)
        assertThat(count("SELECT count(*) FROM tiktok_buyer_order o JOIN tiktok_buyer b ON b.id = o.buyer_id WHERE b.tiktok_id = 'nguoimua2'"))
                .isEqualTo(2);
        // giờ đặt đơn đọc đúng múi giờ Việt Nam
        assertThat(jdbc.sql("SELECT to_char(ordered_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DD/MM/YYYY HH24:MI') FROM tiktok_buyer_order WHERE order_ref = '5001'")
                .query(String.class).single()).isEqualTo("17/12/2026 10:00");
    }

    @Test
    void cungIdHaiDongMotCoSoMotKhongThiVanNhapDuocVaLaMotNguoi() {
        // Cùng một ID: dòng đầu có số đầy đủ, dòng sau số bị che. Trước đây ghi đơn thứ hai bị lỗi NPE làm hỏng cả lần nhập.
        String rows = "7001,Completed,17/12/2026 10:00:00,AO,Áo điều hòa,L,T1,CungNguoi,x,0987000111,y\n"
                + "7002,Completed,18/12/2026 10:00:00,AO,Áo điều hòa,L,T2,cungnguoi,x,(+84)******12,y\n"
                + "7003,Completed,19/12/2026 10:00:00,AO,Áo điều hòa,L,T3,cungnguoi,x,,y\n";
        long id = tiktok.createBatch("don.csv", (HEADER + rows).getBytes(StandardCharsets.UTF_8));
        var view = tiktok.open(id, null);
        var mapping = new TikTokImportService.Mapping(view.headerRow(), view.suggested(), true);
        var preview = tiktok.preview(id, mapping);
        assertThat(preview.buyers().result().buyers()).isEqualTo(1);
        assertThat(preview.buyers().result().orders()).isEqualTo(3);
        var report = tiktok.commit(id, mapping);
        assertThat(report.buyers().result().buyers()).isEqualTo(1);
        assertThat(report.buyers().result().newOrders()).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM tiktok_buyer")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM tiktok_buyer_order")).isEqualTo(3);
        assertThat(jdbc.sql("SELECT phone FROM tiktok_buyer").query(String.class).single()).isEqualTo("+84987000111");
    }

    @Test
    void nhapLaiKhongTrungVaBoSungSoChoNguoiDaCoId() {
        importBuyers(SAMPLE);
        var again = importBuyers(SAMPLE);
        assertThat(again.buyers().result().newBuyers()).isZero();
        assertThat(again.buyers().result().newOrders()).isZero();
        assertThat(count("SELECT count(*) FROM tiktok_buyer")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM tiktok_buyer_order")).isEqualTo(4);
        // lần sau file có số đầy đủ của người chỉ có ID: bổ sung số vào đúng người đó, không tạo người mới
        importBuyers("5010,Completed,19/12/2026 09:00:00,AO,Áo điều hòa,L,T10,nguoimua2,X,0912345678,y\n");
        assertThat(count("SELECT count(*) FROM tiktok_buyer")).isEqualTo(3);
        assertThat(jdbc.sql("SELECT phone FROM tiktok_buyer WHERE tiktok_id = 'nguoimua2'").query(String.class).single()).isEqualTo("+84912345678");
        assertThat(count("SELECT count(*) FROM tiktok_buyer_order o JOIN tiktok_buyer b ON b.id = o.buyer_id WHERE b.tiktok_id = 'nguoimua2'"))
                .isEqualTo(3);
    }

    @Test
    void soVaIdThuocHaiNguoiKhacNhauThiKhongGop() {
        importBuyers("1,Completed,17/12/2026 10:00:00,AO,Áo điều hòa,L,T1,idA,x,0987000111,y\n"
                + "2,Completed,17/12/2026 10:00:00,AO,Áo điều hòa,L,T2,idB,x,,y\n");
        assertThat(count("SELECT count(*) FROM tiktok_buyer")).isEqualTo(2);
        var report = importBuyers("3,Completed,18/12/2026 10:00:00,AO,Áo điều hòa,L,T3,idB,x,0987000111,y\n");
        assertThat(report.buyers().result().conflicts()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM tiktok_buyer")).isEqualTo(2);
        // đơn mới gắn người khớp số; người còn lại giữ nguyên, không bị đổi số hay ID
        assertThat(jdbc.sql("SELECT tiktok_id FROM tiktok_buyer WHERE phone = '+84987000111'").query(String.class).single()).isEqualTo("ida");
        assertThat(jdbc.sql("SELECT phone FROM tiktok_buyer WHERE tiktok_id = 'idb'").query(String.class).optional()).isEmpty();
    }

    @Test
    void khongTickThiCotNguoiMuaKhongDuocDoc() {
        long id = tiktok.createBatch("don.csv", (HEADER + SAMPLE).getBytes(StandardCharsets.UTF_8));
        var view = tiktok.open(id, null);
        var report = tiktok.commit(id, new TikTokImportService.Mapping(view.headerRow(), view.suggested())); // saveBuyers = false
        assertThat(report.buyers()).isNull();
        assertThat(count("SELECT count(*) FROM tiktok_buyer")).isZero();
        assertThat(count("SELECT count(*) FROM tiktok_buyer_order")).isZero();
    }

    @Test
    void tickMaKhongChonCotDinhDanhThiBaoLoi() {
        long id = tiktok.createBatch("don.csv", (HEADER + SAMPLE).getBytes(StandardCharsets.UTF_8));
        var view = tiktok.open(id, null);
        Map<TikTokImportService.Field, String> cols = new EnumMap<>(view.suggested());
        cols.remove(TikTokImportService.Field.BUYER_ID);
        cols.remove(TikTokImportService.Field.PHONE);
        assertThatThrownBy(() -> tiktok.preview(id, new TikTokImportService.Mapping(view.headerRow(), cols, true)))
                .isInstanceOf(ImportException.class).hasMessageContaining("ID người mua");
    }

    @Test
    void chiLuuToiThieuKhongCoTenHayDiaChi() {
        importBuyers(SAMPLE);
        List<String> columns = jdbc.sql("""
                        SELECT table_name || '.' || column_name FROM information_schema.columns
                        WHERE table_schema = current_schema() AND table_name IN ('tiktok_buyer', 'tiktok_buyer_order') ORDER BY 1""").query(String.class).list();
        assertThat(columns).containsExactlyInAnyOrder("tiktok_buyer.id", "tiktok_buyer.tiktok_id", "tiktok_buyer.phone",
                "tiktok_buyer.first_seen_at", "tiktok_buyer_order.order_ref", "tiktok_buyer_order.buyer_id",
                "tiktok_buyer_order.tracking_no", "tiktok_buyer_order.ordered_at", "tiktok_buyer_order.last_batch_id",
                "tiktok_buyer_order.imported_at");
        // không giá trị nào chứa họ tên hay địa chỉ trong file
        long leaked = count("""
                SELECT (SELECT count(*) FROM tiktok_buyer WHERE coalesce(tiktok_id, '') || coalesce(phone, '') ILIKE '%bi mat%')
                     + (SELECT count(*) FROM tiktok_buyer_order WHERE coalesce(order_ref, '') || coalesce(tracking_no, '') ILIKE '%bi mat%')""");
        assertThat(leaked).isZero();
        // file gốc bị xóa nội dung sau khi nhập
        assertThat(count("SELECT count(*) FROM import_batch WHERE kind = 'TIKTOK' AND length(file_content) > 0")).isZero();
    }

    @Test
    void khachTikTokKhongChamKhachJtVaKhongVaoDanhSachMoi() {
        // một khách J&T đã giao thành công, số 0987000111 (trùng số với khách TikTok trong file)
        String csv = SHIP_HEADER + "JT1,DH1,05/01/2026 09:00:00,Khách Jay,0987000111,1 Duong A Xa B Hà Nội,Giao thành công,adh\n";
        long batch = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(StandardCharsets.UTF_8));
        var v = imports.open(batch, null);
        imports.commit(batch, new ImportService.Mapping(v.headerRow(), v.suggested()));
        contacts.approveAllCandidates();
        long customersBefore = count("SELECT count(*) FROM customer");
        var invitableBefore = contacts.eligibleNotInvited(50, null).stream().map(ContactService.Invitee::name).toList();
        assertThat(invitableBefore).containsExactly("Khách Jay");

        importBuyers(SAMPLE);

        // không tạo, không sửa khách; danh sách mời không đổi; không có lời mời nào cho khách TikTok
        assertThat(count("SELECT count(*) FROM customer")).isEqualTo(customersBefore);
        assertThat(count("SELECT count(*) FROM customer WHERE tiktok_id IS NOT NULL OR tiktok_seen_at IS NOT NULL")).isZero();
        assertThat(contacts.eligibleNotInvited(50, null).stream().map(ContactService.Invitee::name).toList()).isEqualTo(invitableBefore);
        assertThat(count("SELECT count(*) FROM invitation")).isZero();
        // cùng số điện thoại nhưng là hai bản ghi riêng ở hai bảng, không liên kết
        assertThat(count("SELECT count(*) FROM tiktok_buyer WHERE phone = '+84987000111'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM customer WHERE phone = '+84987000111'")).isEqualTo(1);
    }

    @Test
    void manhinhSanPhamDemDonVaKhachVaLoc() {
        importBuyers(SAMPLE);
        var all = shop.products("", "");
        assertThat(all).extracting(TikTokShopService.Row::name).containsExactlyInAnyOrder("Áo điều hòa", "Pin 20000");
        // AO có các đơn T1, T3, T5, T6; PIN có T2, T3
        var pin = all.stream().filter(r -> r.name().startsWith("Pin")).findFirst().orElseThrow();
        assertThat(pin.orders()).isEqualTo(2);
        assertThat(pin.buyers()).isEqualTo(1); // T2 và T3 cùng của nguoimua2
        var overview = shop.overview();
        assertThat(overview.products()).isEqualTo(2);
        assertThat(overview.unassigned()).isEqualTo(2);
        assertThat(overview.buyers()).isEqualTo(3);
        // tìm không phân biệt dấu và hoa thường
        assertThat(shop.products("DIEU HOA", "")).hasSize(1);
        assertThat(shop.products("pin 2000", "")).hasSize(1);
        // gán nhóm thì lọc theo nhóm và chưa gán đổi theo
        groups.assign(pin.key(), List.of(ProductGroup.PIN), "admin");
        assertThat(shop.products("", ProductGroup.PIN.name())).extracting(TikTokShopService.Row::name).containsExactly("Pin 20000");
        assertThat(shop.products("", TikTokShopService.UNASSIGNED)).hasSize(1);
        assertThat(shop.products("", "NHOM_LA")).hasSize(2); // tên nhóm lạ: không lọc, không lỗi
        assertThat(shop.overview().assigned()).isEqualTo(1);
    }

    @Test
    void chuanHoaSoVaId() {
        assertThat(TikTokBuyerService.phone("0912 345 678")).contains("+84912345678");
        assertThat(TikTokBuyerService.phone("(+84)******12")).isEmpty();
        assertThat(TikTokBuyerService.phone("09xxxxx678")).isEmpty();
        assertThat(TikTokBuyerService.phone("12345")).isEmpty();
        assertThat(TikTokBuyerService.phone("")).isEmpty();
        assertThat(TikTokBuyerService.tiktokId("  @Abc_Def ")).contains("abc_def");
        assertThat(TikTokBuyerService.tiktokId("a***b")).isEmpty();
        assertThat(TikTokBuyerService.tiktokId("-")).isEmpty();
        assertThat(TikTokBuyerService.cancelled("Cancelled")).isTrue();
        assertThat(TikTokBuyerService.cancelled("Đã hủy")).isTrue();
        assertThat(TikTokBuyerService.cancelled("Completed")).isFalse();
    }

    @Test
    void manHinhWebVaXoaTungKhach() throws Exception {
        importBuyers(SAMPLE);
        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/tiktok/buyers").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Khách TikTok")))
                .andExpect(content().string(containsString("nguoimua2")))
                .andExpect(content().string(containsString("0987 000 111")))
                .andExpect(content().string(containsString("không dùng để mời Zalo")))
                .andExpect(content().string(not(containsString("Bi Mat"))));
        mvc.perform(get("/tiktok/buyers").param("q", "0987000").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("0987 000 111")))
                .andExpect(content().string(not(containsString("nguoimua2"))));
        mvc.perform(get("/tiktok/products").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Sản phẩm gian hàng TikTok")))
                .andExpect(content().string(containsString("Pin 20000")));
        mvc.perform(get("/tiktok/products").param("group", "PIN").with(owner)).andExpect(status().isOk());
        mvc.perform(get("/tiktok/buyers")).andExpect(status().is3xxRedirection()); // chưa đăng nhập

        long id = jdbc.sql("SELECT id FROM tiktok_buyer WHERE tiktok_id = 'nguoimua2'").query(Long.class).single();
        mvc.perform(post("/tiktok/buyers/{id}/delete", id).with(owner).with(csrf())).andExpect(redirectedUrl("/tiktok/buyers"));
        assertThat(count("SELECT count(*) FROM tiktok_buyer")).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM tiktok_buyer_order WHERE buyer_id = " + id)).isZero();
        // xóa khách TikTok không đụng danh mục sản phẩm
        assertThat(count("SELECT count(*) FROM tiktok_product")).isEqualTo(2);
    }

    @Test
    void trangChonCotCoPhanKhachTikTokTuyChon() throws Exception {
        long id = tiktok.createBatch("don.csv", (HEADER + SAMPLE).getBytes(StandardCharsets.UTF_8));
        mvc.perform(get("/imports/tiktok/{id}/mapping", id).with(user("admin").roles("OWNER"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Khách TikTok (tùy chọn)")))
                .andExpect(content().string(containsString("name=\"saveBuyers\"")))
                .andExpect(content().string(containsString("col_BUYER_ID")));
    }
}
