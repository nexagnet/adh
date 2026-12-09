package vn.shop.crm.contact;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.invite.CampaignFilterForm;
import vn.shop.crm.invite.GroupService;
import vn.shop.crm.invite.GroupStatus;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Bộ lọc dạng cây "và / hoặc / không" và khu vực "chỉ gồm" (09/12/2026), trên Postgres thật. Hai chiến dịch của chủ dự án:
 * (1) mọi khách Miền Trung và Nam trừ khách (mua ít VÀ có đơn hoàn); (2) riêng khách mua ít có đơn hoàn.
 */
class CustomerFilterTreeTest extends AbstractPostgresTest {

    private static final String HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái,Nội dung hàng hóa\n";
    private static final CustomerFilter.Tri YES = CustomerFilter.Tri.YES;

    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired GroupService groups;
    @Autowired CampaignPreview preview;
    @Autowired CampaignFilterForm filterForm;
    @Autowired WebApplicationContext context;

    private void importRows(String... rows) {
        String csv = HEADER + String.join("\n", rows) + "\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
    }

    private static String ok(String ship, String order, String day, String name, String phone, String addr) {
        return ship + "," + order + "," + day + " 09:00:00," + name + "," + phone + "," + addr + ",Giao thành công,Áo điều hòa";
    }

    private static String returning(String ship, String order, String day, String name, String phone, String addr) {
        return ship + "," + order + "," + day + " 09:00:00," + name + "," + phone + "," + addr + ",Đang chuyển hoàn,Áo điều hòa";
    }

    /**
     * TA Trung 1 lần. TB Trung 1 lần + đơn hoàn. TC Nam 3 lần + đơn hoàn. TD Nam 1 lần. TE Bắc 1 lần. TF chưa rõ tỉnh 1 lần.
     * TG Trung 2 lần + đơn hoàn. TH Nam 3 lần. TI Trung 1 lần + đơn hoàn rồi đơn MỚI NHẤT có trạng thái lạ (bị gắn "Cần kiểm tra").
     */
    @BeforeEach
    void setUp() {
        String trung = "1 Duong A Xa B Đà Nẵng";
        String nam = "2 Duong A Xa B Cần Thơ";
        String bac = "3 Duong A Xa B Hà Nội";
        importRows(
                ok("A1", "A1", "01/01/2026", "TA", "0900000001", trung),
                ok("B1", "B1", "01/01/2026", "TB", "0900000002", trung),
                returning("B2", "B2", "02/01/2026", "TB", "0900000002", trung),
                ok("C1", "C1", "01/01/2026", "TC", "0900000003", nam),
                ok("C2", "C2", "02/01/2026", "TC", "0900000003", nam),
                ok("C3", "C3", "03/01/2026", "TC", "0900000003", nam),
                returning("C4", "C4", "04/01/2026", "TC", "0900000003", nam),
                ok("D1", "D1", "01/01/2026", "TD", "0900000004", nam),
                ok("E1", "E1", "01/01/2026", "TE", "0900000005", bac),
                ok("F1", "F1", "01/01/2026", "TF", "0900000006", "4 Khong ro dia chi"),
                ok("G1", "G1", "01/01/2026", "TG", "0900000007", trung),
                ok("G2", "G2", "02/01/2026", "TG", "0900000007", trung),
                returning("G3", "G3", "03/01/2026", "TG", "0900000007", trung),
                ok("H1", "H1", "01/01/2026", "TH", "0900000008", nam),
                ok("H2", "H2", "02/01/2026", "TH", "0900000008", nam),
                ok("H3", "H3", "03/01/2026", "TH", "0900000008", nam),
                ok("I1", "I1", "01/01/2026", "TI", "0900000009", trung),
                returning("I2", "I2", "02/01/2026", "TI", "0900000009", trung),
                "I3,I3,03/01/2026 09:00:00,TI,0900000009," + trung + ",Trạng thái lạ chưa biết,Áo điều hòa");
        contacts.approveAllCandidates();
    }

    private static final List<String> TRUNG_NAM = List.of("R:TRUNG", "R:NAM");

    private List<String> names(CustomerFilter f) {
        return contacts.eligibleNotInvited(100, null, f).stream().map(ContactService.Invitee::name).sorted().toList();
    }

    private static CustomerFilter muaItCoHoan() {
        return CustomerFilter.builder().purchases(1, 2).returned(YES).build();
    }

    private static CustomerFilter chienDichTrungNamTruMuaItCoHoan() {
        return CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES).includeAreas(TRUNG_NAM).not(muaItCoHoan()).build();
    }

    @Test
    void duLieuMauDungNhuMoTa() {
        assertThat(names(CustomerFilter.anyPurchases())).contains("TA", "TB", "TC", "TG", "TH").doesNotContain("TI");
        assertThat(jdbc.sql("SELECT province FROM customer WHERE name = 'TF'").query(String.class).optional().orElse(null)).isNull();
        assertThat(jdbc.sql("SELECT needs_review FROM customer WHERE name = 'TI'").query(Boolean.class).single()).isTrue();
    }

    @Test
    void khuVucChiGomChonNhieuVaKhachChuaRoTinhKhongLot() {
        var f = CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES).includeAreas(TRUNG_NAM).build();
        assertThat(names(f)).containsExactly("TA", "TB", "TC", "TD", "TG", "TH");
        // chọn thêm "Chưa rõ khu vực" thì khách chưa rõ tỉnh mới vào
        var withUnknown = CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES).includeAreas(List.of("R:NAM", "U")).build();
        assertThat(names(withUnknown)).containsExactly("TC", "TD", "TF", "TH");
        // "chỉ gồm" + "loại trừ" đều áp dụng
        var both = CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES).includeAreas(TRUNG_NAM).excludeAreas(List.of("R:NAM")).build();
        assertThat(names(both)).containsExactly("TA", "TB", "TG");
    }

    @Test
    void chienDichMotMoiTrungNamTruKhachMuaItVaCoDonHoan() {
        // TB (1 lần + hoàn) và TG (2 lần + hoàn) bị loại; TC (3 lần + hoàn) vẫn được mời vì không phải "mua ít"; TE (Bắc) và TF (chưa rõ) ngoài khu vực
        assertThat(names(chienDichTrungNamTruMuaItCoHoan())).containsExactly("TA", "TC", "TD", "TH");
    }

    @Test
    void khachChiThoaMotNuaCuaNhomTruVanDuocMoi() {
        // mua ít nhưng KHÔNG có đơn hoàn (TA, TD) và có đơn hoàn nhưng mua nhiều (TC) đều còn
        var names = names(chienDichTrungNamTruMuaItCoHoan());
        assertThat(names).contains("TA", "TD", "TC");
        // hai nhóm "không" riêng là "trừ A VÀ trừ B": loại cả khách mua ít lẫn khách có đơn hoàn
        var tachRieng = CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES).includeAreas(TRUNG_NAM)
                .not(CustomerFilter.builder().purchases(1, 2).build(), CustomerFilter.builder().returned(YES).build()).build();
        assertThat(names(tachRieng)).containsExactly("TH");
    }

    @Test
    void chienDichHaiRiengKhachMuaItCoDonHoan() {
        assertThat(names(muaItCoHoan())).containsExactly("TB", "TG");
        // ngưỡng "mua ít" chỉnh được: 1 lần thì chỉ còn TB
        assertThat(names(CustomerFilter.builder().purchases(1, 1).returned(YES).build())).containsExactly("TB");
    }

    @Test
    void hoacLaKhachThoaItNhatMotNhomVaVanPhaiThoaDieuKienNgoai() {
        var f = CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES)
                .anyOf(CustomerFilter.builder().returned(YES).build(), CustomerFilter.builder().purchases(3, CustomerFilter.MAX_PURCHASES).build()).build();
        assertThat(names(f)).containsExactly("TB", "TC", "TG", "TH");
        var narrowed = CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES).includeAreas(List.of("R:TRUNG"))
                .anyOf(CustomerFilter.builder().returned(YES).build(), CustomerFilter.builder().purchases(3, CustomerFilter.MAX_PURCHASES).build()).build();
        assertThat(names(narrowed)).containsExactly("TB", "TG");
        // xem trước vẫn dựng được từng bước khi có nhóm "hoặc" đòi số lần mua rộng hơn mặc định
        var result = preview.preview(null, 50, f);
        assertThat(result.ok()).as(result.error()).isTrue();
        assertThat(result.matched()).isEqualTo(4);
        assertThat(result.steps()).extracting(CampaignPreview.Step::label).anyMatch(l -> l.startsWith("Thuộc ít nhất một nhóm"));
    }

    @Test
    void nhomKhongKhongLoaiNhamKhachKhiDieuKienNhanGiaTriRong() {
        // chưa có file đối soát nên tiền đã thu của mọi khách là NULL: nhóm "không (tiền đã thu từ 1 đồng)" không được loại ai
        var base = CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES).includeAreas(TRUNG_NAM).build();
        var f = CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES).includeAreas(TRUNG_NAM)
                .not(CustomerFilter.builder().cod(1L, null).build()).build();
        assertThat(names(f)).isEqualTo(names(base));
    }

    @Test
    void khachCoDonHoanMaBiGanCanKiemTraKhongDuocMoiVaPhanXemTruocBaoRo() {
        assertThat(names(muaItCoHoan())).doesNotContain("TI");
        var result = preview.preview(null, 50, muaItCoHoan());
        assertThat(result.ok()).isTrue();
        assertThat(result.matched()).isEqualTo(2);
        assertThat(result.heldForReview()).isEqualTo(1); // TI
        // không có khách nào bị giữ lại thì số này là 0
        assertThat(preview.preview(null, 50, CustomerFilter.builder().purchases(1, 2).returned(CustomerFilter.Tri.NO).build()).heldForReview()).isZero();
    }

    @Test
    void xemTruocLietKeTungDieuKienKeCaKhuVucVaNhomTru() {
        var result = preview.preview(null, 100, chienDichTrungNamTruMuaItCoHoan());
        assertThat(result.matched()).isEqualTo(4);
        assertThat(result.steps()).extracting(CampaignPreview.Step::label)
                .anyMatch(l -> l.contains("Mua từ 1 lần trở lên")).anyMatch(l -> l.contains("Chỉ khu vực: Miền Trung, Miền Nam"))
                .anyMatch(l -> l.contains("Trừ khách (Mua từ 1 đến 2 lần VÀ Có đơn hoàn hoặc đang hoàn)"));
        var last = result.steps().get(result.steps().size() - 1);
        assertThat(last.removed()).isEqualTo(2); // TB và TG
        assertThat(last.remaining()).isEqualTo(4);
    }

    @Test
    void boLocCuVanDocDuocVaCayLuuRoiDocLaiDungY() {
        var old = CustomerFilter.fromJson("{\"purchasesMin\":1,\"purchasesMax\":3,\"returned\":\"NO\",\"excludeAreas\":[\"R:BAC\"],\"noOpenOrders\":false,\"skipOpenCases\":true}");
        assertThat(old.returned()).isEqualTo(CustomerFilter.Tri.NO);
        assertThat(old.anyOf()).isEmpty();
        assertThat(old.not()).isEmpty();
        assertThat(old.includeAreas()).isEmpty();
        var tree = chienDichTrungNamTruMuaItCoHoan();
        assertThat(CustomerFilter.fromJson(tree.toJson())).isEqualTo(tree);
        long id = invites.createCampaign("Trung Nam", null, 14, 50, null, tree);
        assertThat(invites.campaignFilter(id)).isEqualTo(tree);
        assertThat(invites.campaignFilter(id).describe()).contains("Chỉ khu vực: Miền Trung, Miền Nam");
        // chiến dịch chỉ mời đúng 4 khách khớp và mỗi khách một lời mời
        assertThat(jdbc.sql("SELECT count(*) FROM invitation WHERE campaign_id = :id").param("id", id).query(Long.class).single()).isEqualTo(4);
    }

    @Test
    void cayKhongHopLeBiTuChoiBangChuTiengViet() {
        // nhánh "hoặc" đòi số lần mua rộng hơn khoảng của chiến dịch sẽ chẳng bao giờ khớp ai
        assertThatThrownBy(() -> CustomerFilter.builder().anyOf(CustomerFilter.builder().purchases(3, 5).build()).build())
                .isInstanceOf(ImportException.class).hasMessageContaining("ngoài khoảng");
        // nhóm trống sẽ loại tất cả (không) hoặc làm "hoặc" vô nghĩa: không bao giờ chấp nhận
        assertThatThrownBy(() -> CustomerFilter.builder().not(CustomerFilter.NONE).build())
                .isInstanceOf(ImportException.class).hasMessageContaining("trống");
        var leaf = CustomerFilter.builder().returned(YES).build();
        var l2 = CustomerFilter.builder().not(leaf).build();
        var l3 = CustomerFilter.builder().not(l2).build();
        assertThatThrownBy(() -> CustomerFilter.builder().not(l3).build())
                .isInstanceOf(ImportException.class).hasMessageContaining("quá phức tạp");
        assertThatThrownBy(() -> CustomerFilter.builder().includeAreas(List.of("R:ABC")).build())
                .isInstanceOf(ImportException.class).hasMessageContaining("Khu vực");
    }

    @Test
    void nhomLongSauHaiTangVanChayDung() {
        // trừ (mua ít VÀ (trừ khu vực... không có đơn hủy)): tầng 2 dùng hai tầng tham số khác nhau
        var inner = CustomerFilter.builder().not(CustomerFilter.builder().cancelled(YES).build()).build();
        var f = CustomerFilter.builder().purchases(1, CustomerFilter.MAX_PURCHASES).includeAreas(TRUNG_NAM)
                .not(CustomerFilter.builder().purchases(1, 2).returned(YES).not(CustomerFilter.builder().purchases(2, 2).build()).build()).build();
        assertThat(inner.hasConditions()).isTrue();
        // trừ (mua 1 đến 2 lần, có đơn hoàn, và không phải mua đúng 2 lần) = chỉ loại TB
        assertThat(names(f)).containsExactly("TA", "TC", "TD", "TG", "TH");
    }

    @Test
    void formDocDuocNhomTruVaHoacVaBoQuaNhomTrong() {
        var p = new LinkedMultiValueMap<String, String>();
        p.add("purchasesMin", "1");
        p.add("purchasesMax", "20");
        p.add("includeAreas", "R:TRUNG");
        p.add("includeAreas", "R:NAM");
        p.add("not1.purchasesMin", "1");
        p.add("not1.purchasesMax", "2");
        p.add("not1.returned", "YES");
        // nhóm 2 để nguyên ô mặc định: phải bị bỏ qua (một nhóm "không" trống sẽ loại tất cả)
        p.add("not2.returned", "ANY");
        p.add("not2.exchange", "ANY");
        p.add("any1.returned", "YES");
        var f = filterForm.parse(p);
        assertThat(f.includeAreas()).containsExactly("R:TRUNG", "R:NAM");
        assertThat(f.not()).hasSize(1);
        assertThat(f.not().get(0).purchasesMin()).isEqualTo(1);
        assertThat(f.not().get(0).purchasesMax()).isEqualTo(2);
        assertThat(f.not().get(0).returned()).isEqualTo(YES);
        assertThat(f.anyOf()).hasSize(1);
        assertThat(names(f)).containsExactly("TC"); // Trung/Nam, trừ (mua ít VÀ hoàn), và phải có đơn hoàn: chỉ còn TC (3 lần + hoàn)
        // form để trống hoàn toàn vẫn ra bộ lọc không lọc gì
        var empty = new LinkedMultiValueMap<String, String>();
        empty.add("not1.returned", "ANY");
        assertThat(filterForm.parse(empty)).isEqualTo(CustomerFilter.NONE);
    }

    @Test
    void trangTaoChienDichCoNhomTruHoacKhuVucVaNhomCoDinhVaXemTruocChayDuoc() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/campaigns").param("tab", "moi").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Trừ khách (không)")))
                .andExpect(content().string(containsString("name=\"not1.purchasesMin\"")))
                .andExpect(content().string(containsString("name=\"any2.returned\"")))
                .andExpect(content().string(containsString("name=\"includeAreas\"")))
                .andExpect(content().string(containsString("name=\"pinnedGroupId\"")))
                .andExpect(content().string(containsString("Miền Trung và Nam, trừ khách mua ít có đơn hoàn")));
        mvc.perform(post("/campaigns/preview").with(owner).with(csrf()).param("count", "50")
                        .param("purchasesMin", "1").param("purchasesMax", "20").param("includeAreas", "R:TRUNG", "R:NAM")
                        .param("not1.purchasesMin", "1").param("not1.purchasesMax", "2").param("not1.returned", "YES"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-matched=\"4\"")))
                .andExpect(content().string(containsString("Trừ khách")));
    }

    @Test
    void taoChienDichQuaFormVoiNhomCoDinhVaXemLaiBangChu() throws Exception {
        long group = groups.create("Nhóm khách hoàn hàng", "https://zalo.me/g/hoan", 20, null);
        groups.setStatus(group, GroupStatus.OPEN);
        groups.setZaloGroupId(group, "5005");
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var owner = user("admin").roles("OWNER");
        mvc.perform(post("/campaigns").with(owner).with(csrf()).param("name", "Mua ít có đơn hoàn").param("count", "50").param("expiresDays", "14")
                        .param("purchasesMin", "1").param("purchasesMax", "2").param("returned", "YES").param("pinnedGroupId", String.valueOf(group)))
                .andExpect(status().is3xxRedirection());
        long id = jdbc.sql("SELECT id FROM invitation_campaign WHERE name = 'Mua ít có đơn hoàn'").query(Long.class).single();
        assertThat(invites.pinnedGroup(id)).get().extracting(GroupService.Group::name).isEqualTo("Nhóm khách hoàn hàng");
        assertThat(jdbc.sql("SELECT count(*) FROM invitation WHERE campaign_id = :id").param("id", id).query(Long.class).single()).isEqualTo(2);
        mvc.perform(get("/campaigns/" + id).param("tab", "nhom").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(containsString("Đang ghim nhóm")))
                .andExpect(content().string(containsString("Nhóm khách hoàn hàng")));
        // nhóm chưa mở nhận khách hoặc chưa có mã Zalo thì không ghim được, và chiến dịch không được tạo nửa vời
        long closed = groups.create("Nhóm đóng", "https://zalo.me/g/dong", 20, null);
        assertThatThrownBy(() -> invites.createCampaign("Không ghim được", null, 14, 10, null, CustomerFilter.NONE, closed))
                .isInstanceOf(ImportException.class).hasMessageContaining("Đang nhận khách");
        assertThat(jdbc.sql("SELECT count(*) FROM invitation_campaign WHERE name = 'Không ghim được'").query(Long.class).single()).isZero();
        invites.pinGroup(id, null);
        assertThat(invites.pinnedGroup(id)).isEmpty();
    }

    @Test
    void gopHaiBoLocCungCoNhomHoacThiTuChoiThayVaoLamRong() {
        var a = CustomerFilter.builder().anyOf(CustomerFilter.builder().returned(CustomerFilter.Tri.YES).build()).build();
        var b = CustomerFilter.builder().anyOf(CustomerFilter.builder().cancelled(CustomerFilter.Tri.YES).build()).build();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> CustomerFilter.and(a, b)).isInstanceOf(IllegalArgumentException.class);
        assertThat(CustomerFilter.and(a, CustomerFilter.NONE).anyOf()).hasSize(1);
    }
}
