package vn.shop.crm.customers;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.imports.TikTokImportService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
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

/**
 * Nhập đơn TikTok tạo hoặc ghép khách (11/12/2026): khách chỉ có ID TikTok (TikTok che số) không bao giờ được mời hay nhắn Zalo; khách có số được
 * ghép với khách J&amp;T cùng số; không ghi đè dữ liệu có sẵn; hai cột mới "Khách từ" và "Đã nhắn" ở danh sách khách.
 */
class TikTokCustomersTest extends AbstractPostgresTest {

    private static final String SHIP_HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái,Nội dung hàng hóa\n";
    private static final String HEADER = "Order ID,Seller SKU,Product Name,Variation,Tracking ID,Buyer Username,Recipient,Phone #,"
            + "Province,District,Detail Address\n";

    @Autowired
    ImportService imports;
    @Autowired
    TikTokImportService tiktok;
    @Autowired
    ContactService contacts;
    @Autowired
    CustomerService customers;
    @Autowired
    WebApplicationContext context;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        // Một khách J&T đã giao thành công (mua 1 lần), mã vận đơn JT1, số 0900000001.
        String csv = SHIP_HEADER + "JT1,DH1,05/01/2026 09:00:00,Khách Jay,0900000001,1 Duong A Xa B Hà Nội,Giao thành công,adh\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
    }

    private TikTokImportService.Mapping mapping(long id) {
        return new TikTokImportService.Mapping(tiktok.open(id, null).headerRow(), tiktok.open(id, null).suggested());
    }

    private TikTokImportService.Report importTikTok(String rows) {
        long id = tiktok.createBatch("don.csv", (HEADER + rows).getBytes(StandardCharsets.UTF_8));
        return tiktok.commit(id, mapping(id));
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    @Test
    void doanCotNguoiMuaChoFileTikTok() {
        long id = tiktok.createBatch("h.csv", (HEADER + "1,S,P,V,T,u,n,p,pr,d,a\n").getBytes(StandardCharsets.UTF_8));
        var f = TikTokImportService.Field.class;
        assertThat(mapping(id).columns())
                .containsEntry(TikTokImportService.Field.BUYER_ID, "Buyer Username")
                .containsEntry(TikTokImportService.Field.BUYER_NAME, "Recipient")
                .containsEntry(TikTokImportService.Field.BUYER_PHONE, "Phone #")
                .containsEntry(TikTokImportService.Field.PROVINCE, "Province")
                .containsEntry(TikTokImportService.Field.DISTRICT, "District")
                .containsEntry(TikTokImportService.Field.ADDRESS, "Detail Address");
    }

    @Test
    void khachChiCoIdTikTokDuocTaoNhungKhongBaoGioDuocMoi() {
        var report = importTikTok(
                // số bị che: chỉ còn ID; tên và địa chỉ chi tiết cũng bị che nhưng tỉnh/quận còn
                "1,AO,Áo điều hòa,L,TT1,@Mua_Hang_A,N*** V**,(+84)******12,Hà Nội,Đống Đa,*** ***\n"
                        // cùng người mua mua lần hai (đơn khác): vẫn một khách
                        + "2,AO,Áo điều hòa,L,TT2,mua_hang_a,N*** V**,(+84)******12,Hà Nội,Đống Đa,*** ***\n"
                        // đơn chưa có mã vận đơn (hủy): không tạo khách
                        + "3,AO,Áo điều hòa,L,,nguoi_huy,Huy,0911222333,Hà Nội,x,y\n");
        assertThat(report.customers().buyers()).isEqualTo(1);
        assertThat(report.customers().createdIdOnly()).isEqualTo(1);
        assertThat(report.customers().created()).isZero();
        assertThat(report.customers().noIdentity()).isZero();

        var row = jdbc.sql("SELECT phone, tiktok_id, segment, successful_purchases, needs_review, name, address, province, tiktok_seen_at IS NOT NULL AS seen "
                + "FROM customer WHERE tiktok_id = 'mua_hang_a'").query().singleRow();
        assertThat(row.get("phone")).isNull();
        assertThat(row.get("segment")).isEqualTo("NO_SUCCESSFUL_PURCHASE");
        assertThat(row.get("successful_purchases")).isEqualTo(0);
        assertThat(row.get("needs_review")).isEqualTo(false);
        assertThat(row.get("name")).isNull(); // tên bị che không lưu
        assertThat(row.get("address")).isEqualTo("Đống Đa, Hà Nội"); // địa chỉ chi tiết bị che bị bỏ, giữ quận và tỉnh
        assertThat(row.get("province")).isEqualTo("ha-noi");
        assertThat(row.get("seen")).isEqualTo(true);
        assertThat(count("SELECT count(*) FROM customer WHERE tiktok_id = 'nguoi_huy'")).isZero();

        // không vào danh sách mời, không duyệt được, cơ sở dữ liệu cũng khóa không cho thành khách đã mua
        assertThat(contacts.stats().candidates()).isEqualTo(1); // chỉ khách J&T ở setUp
        assertThat(contacts.eligibleNotInvited(50, null)).isEmpty();
        assertThat(contacts.approveAllCandidates()).isEqualTo(1); // chỉ khách J&T trong setUp, không có khách TikTok
        long id = jdbc.sql("SELECT id FROM customer WHERE tiktok_id = 'mua_hang_a'").query(Long.class).single();
        assertThatThrownBy(() -> contacts.approve(id)).isInstanceOf(vn.shop.crm.common.ImportException.class);
        assertThatThrownBy(() -> contacts.block(id, "x")).hasMessageContaining("chưa có số điện thoại");
        assertThat(count("SELECT count(*) FROM contact_basis WHERE customer_id = " + id)).isZero();
        assertThatThrownBy(() -> jdbc.sql("UPDATE customer SET segment = 'ONE_TIME', successful_purchases = 1 WHERE id = :id")
                .param("id", id).update()).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("UPDATE customer SET tiktok_id = NULL WHERE id = :id").param("id", id).update())
                .isInstanceOf(DataIntegrityViolationException.class); // phải có số hoặc ID

        // tính lại tất cả khách không đụng tới khách chưa có số
        customers.recalculateAll();
        customers.refreshStale();
        assertThat(count("SELECT count(*) FROM customer WHERE tiktok_id = 'mua_hang_a'")).isEqualTo(1);
    }

    @Test
    void khachCoSoThatDuocGhepVoiKhachJtVaKhongGhiDeDuLieuCoSan() {
        var report = importTikTok(
                // vận đơn JT1 đã có đơn: ghép vào khách J&T, kể cả khi file TikTok ghi số và tên khác
                "1,AO,Áo,L,JT1,khach_jay,Tên Khác,0988777666,Cần Thơ,x,y\n"
                        // khách mới có số thật
                        + "2,AO,Áo,L,TT9,nguoi_moi,Lê Mới,0912345678,Hà Nội,Cầu Giấy,5 Phố Huế\n");
        assertThat(report.customers().matched()).isEqualTo(1);
        assertThat(report.customers().created()).isEqualTo(1);
        assertThat(report.customers().idAdded()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM customer")).isEqualTo(2);

        var jt = jdbc.sql("SELECT phone, name, address, segment, tiktok_id FROM customer WHERE phone = '+84900000001'").query().singleRow();
        assertThat(jt.get("name")).isEqualTo("Khách Jay");
        assertThat(jt.get("address")).isEqualTo("1 Duong A Xa B Hà Nội");
        assertThat(jt.get("segment")).isEqualTo("ONE_TIME");
        assertThat(jt.get("tiktok_id")).isEqualTo("khach_jay");
        assertThat(count("SELECT count(*) FROM customer WHERE phone = '+84988777666'")).isZero();

        var moi = jdbc.sql("SELECT name, address, segment, tiktok_id, province FROM customer WHERE phone = '+84912345678'").query().singleRow();
        assertThat(moi.get("name")).isEqualTo("Lê Mới");
        assertThat(moi.get("address")).isEqualTo("5 Phố Huế, Cầu Giấy, Hà Nội");
        assertThat(moi.get("segment")).isEqualTo("NO_SUCCESSFUL_PURCHASE");
        assertThat(moi.get("tiktok_id")).isEqualTo("nguoi_moi");
        // khách TikTok có số vẫn chưa được mời vì chưa có đơn giao thành công
        assertThat(contacts.eligibleNotInvited(50, null).stream().map(ContactService.Invitee::name)).doesNotContain("Lê Mới");

        // nhập lại cùng dữ liệu: không tạo thêm
        importTikTok("2,AO,Áo,L,TT9,nguoi_moi,Lê Mới,0912345678,Hà Nội,Cầu Giấy,5 Phố Huế\n");
        assertThat(count("SELECT count(*) FROM customer")).isEqualTo(2);
    }

    @Test
    void soDaBiXoaBiKhoaVinhVienKhongTaoLaiKhachTuDonTikTok() {
        jdbc.sql("INSERT INTO suppression (phone_hash, reason, source, recorded_by) VALUES (:h, 'ERASED', 'test', 'test')")
                .param("h", vn.shop.crm.common.PhoneHash.of("+84912345678")).update();
        var report = importTikTok(
                // chỉ có số đã xóa: bỏ hẳn dòng
                "1,AO,Áo,L,TT1,,Đã Xóa,0912345678,Hà Nội,x,y\n"
                        // có số đã xóa kèm ID TikTok: chỉ giữ ID, không gắn lại số
                        + "2,AO,Áo,L,TT2,id_con_lai,Đã Xóa,0912345678,Hà Nội,x,y\n");
        assertThat(count("SELECT count(*) FROM customer WHERE phone = '+84912345678'")).isZero();
        assertThat(count("SELECT count(*) FROM customer WHERE phone IS NULL AND tiktok_id = 'id_con_lai'")).isEqualTo(1);
        assertThat(report.customers().created()).isZero();
        assertThat(report.customers().createdIdOnly()).isEqualTo(1);
        assertThat(report.customers().noIdentity()).isEqualTo(1);
    }

    @Test
    void khiCoSoThatSauNayBanGhiChiCoIdDuocNangLenThanhKhachCoSoKhongTrung() {
        importTikTok("1,AO,Áo,L,TT1,nguoi_a,N*** A,(+84)******12,Hà Nội,x,y\n");
        long placeholder = jdbc.sql("SELECT id FROM customer WHERE tiktok_id = 'nguoi_a'").query(Long.class).single();
        // lần sau TikTok cho số thật của cùng ID
        var report = importTikTok("2,AO,Áo,L,TT2,nguoi_a,Nguyễn A,0933444555,Hà Nội,x,y\n");
        assertThat(report.customers().created()).isZero();
        assertThat(report.customers().createdIdOnly()).isZero();
        assertThat(count("SELECT count(*) FROM customer WHERE tiktok_id = 'nguoi_a'")).isEqualTo(1);
        var up = jdbc.sql("SELECT id, phone, name FROM customer WHERE tiktok_id = 'nguoi_a'").query().singleRow();
        assertThat(up.get("id")).isEqualTo(placeholder);
        assertThat(up.get("phone")).isEqualTo("+84933444555");
        assertThat(up.get("name")).isEqualTo("Nguyễn A");

        // bản ghi chỉ có ID gặp đơn J&T cùng ID: gộp vào khách J&T (khách có số), bỏ bản ghi trống
        importTikTok("3,AO,Áo,L,TT3,nguoi_b,N*** B,(+84)******34,Hà Nội,x,y\n");
        assertThat(count("SELECT count(*) FROM customer WHERE phone IS NULL")).isEqualTo(1);
        var report2 = importTikTok("5,AO,Áo,L,JT1,nguoi_b,Trần B,0944555666,Hà Nội,x,y\n");
        assertThat(report2.customers().conflicts()).isZero();
        assertThat(count("SELECT count(*) FROM customer WHERE phone IS NULL")).isZero();
        assertThat(jdbc.sql("SELECT phone FROM customer WHERE tiktok_id = 'nguoi_b'").query(String.class).single()).isEqualTo("+84900000001");
    }

    @Test
    void idDaThuocKhachCoSoKhacThiGiuNguyenVaBaoXungDot() {
        importTikTok("1,AO,Áo,L,TT1,nguoi_c,Lê C,0955666777,Hà Nội,x,y\n");
        // cùng ID xuất hiện trong đơn của khách J&T khác: ID đã thuộc khách có số khác, không tự gộp
        var report = importTikTok("2,AO,Áo,L,JT1,nguoi_c,Lê C,0955666777,Hà Nội,x,y\n");
        assertThat(report.customers().conflicts()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT phone FROM customer WHERE tiktok_id = 'nguoi_c'").query(String.class).single()).isEqualTo("+84955666777");
        assertThat(jdbc.sql("SELECT tiktok_id FROM customer WHERE phone = '+84900000001'").query(String.class).optional().orElse(null)).isNull();
    }

    @Test
    void khongChonCotNguoiMuaThiKhongTaoKhach() {
        long id = tiktok.createBatch("don.csv", (HEADER + "1,AO,Áo,L,TT1,nguoi_a,Nguyễn A,0933444555,Hà Nội,x,y\n")
                .getBytes(StandardCharsets.UTF_8));
        Map<TikTokImportService.Field, String> productOnly = new java.util.EnumMap<>(TikTokImportService.Field.class);
        mapping(id).columns().forEach((f, h) -> {
            if (!f.buyer()) {
                productOnly.put(f, h);
            }
        });
        var report = tiktok.commit(id, new TikTokImportService.Mapping(1, productOnly));
        assertThat(report.customers()).isNull();
        assertThat(count("SELECT count(*) FROM customer")).isEqualTo(1);
        // file gốc (có thông tin người mua) bị xóa nội dung sau khi xác nhận
        assertThat(count("SELECT count(*) FROM import_batch WHERE kind = 'TIKTOK' AND length(file_content) > 0")).isZero();
    }

    @Test
    void danhSachKhachCoCotKhachTuDauVaDaNhanVaLocDuoc() throws Exception {
        importTikTok("1,AO,Áo,L,TT1,chi_id,C*** I,(+84)******12,Hà Nội,x,y\n"
                + "2,AO,Áo,L,JT1,khach_jay,Tên Khác,0988777666,Cần Thơ,x,y\n");
        long jay = jdbc.sql("SELECT id FROM customer WHERE phone = '+84900000001'").query(Long.class).single();
        // Khách Jay đã được gửi Tin 1
        long camp = jdbc.sql("INSERT INTO invitation_campaign (name, message_template, expires_days, created_by) VALUES ('Đợt 1', 't', 14, 'test') RETURNING id")
                .query(Long.class).single();
        jdbc.sql("INSERT INTO invitation (campaign_id, customer_id, token, expires_at, status, sent_at) "
                + "VALUES (:c, :j, 'tok1', now() + interval '14 days', 'SENT', now())").param("c", camp).param("j", jay).update();

        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/customers").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Khách từ")))
                .andExpect(content().string(containsString("Đã nhắn")))
                .andExpect(content().string(containsString("Chưa có số")))
                .andExpect(content().string(containsString("ID TikTok: chi_id")))
                .andExpect(content().string(containsString("Viettel Post")))
                .andExpect(content().string(containsString("TikTok")))
                .andExpect(content().string(containsString("Chưa có số để nhắn")));

        assertThat(names("source", "NO_PHONE")).containsExactly((String) null);
        assertThat(customers.search(CustomerQuery.parse(Map.of("source", "NO_PHONE")), 50).items().getFirst().tiktokId()).isEqualTo("chi_id");
        assertThat(customers.search(CustomerQuery.parse(Map.of("source", "TIKTOK")), 50).total()).isEqualTo(2);
        assertThat(customers.search(CustomerQuery.parse(Map.of("source", "VTP")), 50).total()).isEqualTo(1);
        assertThat(customers.search(CustomerQuery.parse(Map.of("source", "JT")), 50).total()).isZero();
        assertThat(customers.search(CustomerQuery.parse(Map.of("messaged", "YES")), 50).items()).extracting(CustomerService.CustomerRow::id)
                .containsExactly(jay);
        assertThat(customers.search(CustomerQuery.parse(Map.of("messaged", "NO")), 50).total()).isEqualTo(1);
        for (String col : List.of("source", "messaged")) {
            assertThat(customers.search(CustomerQuery.parse(Map.of("sort", col, "dir", "asc")), 50).total()).isEqualTo(2);
            assertThat(customers.search(CustomerQuery.parse(Map.of("sort", col, "dir", "desc")), 50).total()).isEqualTo(2);
        }
        var jayRow = customers.search(CustomerQuery.parse(Map.of("messaged", "YES")), 50).items().getFirst();
        assertThat(jayRow.messagedAt()).isNotNull();
        assertThat(jayRow.sources()).containsExactly(CustomerQuery.Source.VTP, CustomerQuery.Source.TIKTOK);

        mvc.perform(get("/customers?source=NO_PHONE&messaged=NO").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Khách từ: Chưa có số điện thoại")))
                .andExpect(content().string(containsString("Đã nhắn: Chưa nhắn")))
                .andExpect(content().string(not(containsString("0900 000 001"))));
        mvc.perform(get("/customers/export.csv?source=NO_PHONE").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("id_tiktok")))
                .andExpect(content().string(containsString("chi_id")));
    }

    private List<String> names(String key, String value) {
        return customers.search(CustomerQuery.parse(Map.of(key, value)), 50).items().stream().map(CustomerService.CustomerRow::name).toList();
    }

    @Test
    void trangChiTietKhachChiCoIdChiHienGhiChuVaXoa() throws Exception {
        importTikTok("1,AO,Áo,L,TT1,chi_id,C*** I,(+84)******12,Hà Nội,x,y\n");
        long id = jdbc.sql("SELECT id FROM customer WHERE tiktok_id = 'chi_id'").query(Long.class).single();
        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/customers/" + id).with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("ID TikTok: chi_id")))
                .andExpect(content().string(containsString("Chưa có số điện thoại")))
                .andExpect(content().string(not(containsString("Duyệt: được mời vào nhóm"))))
                .andExpect(content().string(not(containsString("Khách xin ngừng liên hệ"))));
        // ghi chú vẫn được
        mvc.perform(post("/customers/" + id + "/note").with(owner).with(csrf()).param("note", "khách TikTok"))
                .andExpect(status().is3xxRedirection());
        assertThat(contacts.note(id)).isEqualTo("khách TikTok");
        // duyệt, chặn hay ghi nhận yêu cầu bằng tay báo lỗi rõ ràng chứ không chạy với số trống
        mvc.perform(post("/customers/" + id + "/approve").with(owner).with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(post("/customers/" + id + "/block").with(owner).with(csrf())).andExpect(status().isBadRequest());
        // xóa được (gõ XOA), không có số nên không khóa số nào
        mvc.perform(post("/customers/" + id + "/privacy/erase").with(owner).with(csrf()).param("confirm", "XOA"))
                .andExpect(status().is3xxRedirection());
        assertThat(count("SELECT count(*) FROM customer WHERE tiktok_id = 'chi_id'")).isZero();
        assertThat(count("SELECT count(*) FROM suppression")).isZero();
    }

    @Test
    void trangDanhSachMoiCuChuyenSangDanhSachKhach() throws Exception {
        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/contacts").with(owner)).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/customers?segment=ONE_TIME&approval=ELIGIBLE"));
        // mọi thứ của trang cũ có ở danh sách khách: số khách theo tình trạng duyệt (hàng "Duyệt mời" trong khối lọc), nút duyệt hàng loạt
        mvc.perform(get("/customers").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Duyệt mời")))
                .andExpect(content().string(containsString("Chờ duyệt")))
                .andExpect(content().string(containsString("Tôi xác nhận")))
                .andExpect(content().string(containsString("Tạo chiến dịch mời")));
        mvc.perform(get("/").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("href=\"/contacts\""))));
    }
}
