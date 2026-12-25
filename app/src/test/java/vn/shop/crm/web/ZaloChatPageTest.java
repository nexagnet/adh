package vn.shop.crm.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.shipping.Carrier;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Trang "Tin nhắn khách" (V75; gộp việc cần xử lý từ 16/12/2026): chỉ chủ vào được, không gửi tin, đúng tài khoản, đúng khách, nội dung được thoát ký tự HTML. */
class ZaloChatPageTest extends AbstractPostgresTest {

    @Autowired WebApplicationContext context;
    @Autowired ImportService imports;
    MockMvc mvc;
    long mai;
    long lan;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String csv = "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n"
                + "T1,DH1,05/01/2026 09:00:00,Chi Mai,0900000001,1 Duong A Xa B Cần Thơ,Giao thành công\n"
                + "T2,DH2,05/01/2026 09:00:00,Co Lan,0900000002,1 Duong A Xa B Cần Thơ,Giao thành công\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        mai = jdbc.sql("SELECT id FROM customer WHERE phone = '+84900000001'").query(Long.class).single();
        lan = jdbc.sql("SELECT id FROM customer WHERE phone = '+84900000002'").query(Long.class).single();
        jdbc.sql("INSERT INTO zalo_account (id, label) VALUES (2, 'Tài khoản phụ 2')").update();
        line(1, mai, "OUT", "TIN_1", "Dạ em chào bác Mai, em mời bác vào nhóm ạ.", "2026-12-01 09:00:00+07", null);
        line(1, mai, "IN", "KHACH", "Ưu đãi như nào <script>alert(1)</script>", "2026-12-01 09:05:00+07", 11L);
        line(1, mai, "OUT", "TRO_LY_AI", "Dạ mua qua nhóm rẻ hơn TikTok ạ.", "2026-12-01 09:06:00+07", null);
        line(2, lan, "IN", "KHACH", "Tin chỉ có ở tài khoản hai", "2026-12-01 10:00:00+07", 5L);
    }

    private void line(long account, long customer, String dir, String source, String body, String at, Long seq) {
        jdbc.sql("INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at, bridge_seq) VALUES (:a, :c, :d, :s, :b, CAST(:t AS timestamptz), :q)")
                .param("a", account).param("c", customer).param("d", dir).param("s", source).param("b", body).param("t", at)
                .param("q", seq, java.sql.Types.BIGINT).update();
    }

    @Test
    void chiChuVaoDuocVaChiThayKhachCuaTaiKhoanDangXem() throws Exception {
        mvc.perform(get("/zalo/chat")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/zalo/chat").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tin nhắn khách")))
                .andExpect(content().string(containsString("Mọi cuộc trò chuyện")))
                .andExpect(content().string(containsString("Chi Mai")))
                .andExpect(content().string(not(containsString("Co Lan"))));
    }

    @Test
    void moMotCuocTroChuyenThayDuTinHaiChieuVaThoatHtml() throws Exception {
        mvc.perform(get("/zalo/chat").param("customer", String.valueOf(mai)).with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Dạ em chào bác Mai")))
                .andExpect(content().string(containsString("Tin mời (Tin 1)")))
                .andExpect(content().string(containsString("Trợ lý AI")))
                .andExpect(content().string(containsString("Ưu đãi như nào")))
                .andExpect(content().string(containsString("01/12/2026")))
                .andExpect(content().string(not(containsString("<script>alert(1)"))))
                .andExpect(content().string(not(containsString("Tin chỉ có ở tài khoản hai"))))
                .andExpect(content().string(not(containsString("<textarea"))));
    }

    @Test
    void khachCuaTaiKhoanKhacHoacKhongCoTinThiKhongLoLichSu() throws Exception {
        mvc.perform(get("/zalo/chat").param("customer", String.valueOf(lan)).with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Tin chỉ có ở tài khoản hai"))))
                .andExpect(content().string(containsString("Chọn một khách")));
        mvc.perform(get("/zalo/chat").param("customer", "999999").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk());
    }

    /** Khách có việc: thẻ Cần xử lý mở sẵn, mở khách thì thấy việc và cuộc trò chuyện ở đúng tài khoản của việc; nút xử lý quay lại đúng khách. */
    @Test
    void khachCoViecThiHienViecNgayTrenCuocTroChuyen() throws Exception {
        jdbc.sql("""
                INSERT INTO reply_draft (account_id, customer_id, zalo_uid, state, reason, inbound_text, inbound_at)
                VALUES (1, :c, '8201', 'HANDOFF', 'NGOAI_PHAM_VI', 'Shop còn pin 48V không', now())""").param("c", mai).update();
        mvc.perform(get("/zalo/chat").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Cần xử lý (<span>1</span> khách)")))
                .andExpect(content().string(containsString("Chi Mai")))
                .andExpect(content().string(containsString("Shop còn pin 48V không")))
                .andExpect(content().string(containsString("customer=" + mai + "&amp;account=1")));
        mvc.perform(get("/zalo/chat").param("tab", "viec").param("customer", String.valueOf(mai)).param("account", "1")
                        .with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Việc cần làm với khách này")))
                .andExpect(content().string(containsString("Dạ em chào bác Mai")))
                .andExpect(content().string(containsString("Zalo: ")))
                .andExpect(content().string(containsString("value=\"/zalo/chat?tab=viec&amp;customer=" + mai + "&amp;account=1\"")));
        long id = jdbc.sql("SELECT id FROM reply_draft WHERE customer_id = :c").param("c", mai).query(Long.class).single();
        mvc.perform(post("/handoffs/replies/{id}/done", id).param("back", "/zalo/chat?tab=viec&customer=" + mai + "&account=1")
                        .with(user("admin").roles("OWNER")).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/zalo/chat?tab=viec&customer=" + mai + "&account=1"));
        mvc.perform(get("/zalo/chat").param("tab", "viec").param("customer", String.valueOf(mai)).param("account", "1")
                        .with(user("admin").roles("OWNER")))
                .andExpect(content().string(containsString("Không còn việc nào với khách này")));
    }

    /** Nút xử lý chỉ quay về trong trang Tin nhắn khách: địa chỉ ngoài bị bỏ, về thẻ Cần xử lý. */
    @Test
    void diaChiQuayLaiLaThiVeTheCanXuLy() throws Exception {
        jdbc.sql("""
                INSERT INTO reply_draft (account_id, customer_id, zalo_uid, state, reason, inbound_text, inbound_at)
                VALUES (1, :c, '8202', 'HANDOFF', 'NGOAI_PHAM_VI', 'Hỏi giá', now())""").param("c", mai).update();
        long id = jdbc.sql("SELECT id FROM reply_draft WHERE customer_id = :c").param("c", mai).query(Long.class).single();
        mvc.perform(post("/handoffs/replies/{id}/done", id).param("back", "https://evil.example/zalo/chat")
                        .with(user("admin").roles("OWNER")).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/zalo/chat?tab=viec"));
    }

    /** Lời mời kết bạn không phải tin nhắn: không hiện thành bong bóng "Shop:" (chủ dự án nhìn nhầm thành tin nhắn, 16/12/2026). */
    @Test
    void loiMoiKetBanHienThanhDongSuKienKhongPhaiTinNhan() throws Exception {
        line(1, mai, "OUT", "LOI_MOI_KET_BAN", "Dạ em là shop, bác bấm Đồng ý kết bạn ạ.", "2026-12-01 09:10:00+07", null);
        mvc.perform(get("/zalo/chat").param("tab", "tat-ca").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Đã gửi lời mời kết bạn")))
                .andExpect(content().string(not(containsString("Shop: Dạ em là shop, bác bấm Đồng ý kết bạn ạ."))));
        mvc.perform(get("/zalo/chat").param("tab", "tat-ca").param("customer", String.valueOf(mai)).with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("class=\"chat-event\"")))
                .andExpect(content().string(containsString("Đã gửi lời mời kết bạn · 09:10")))
                .andExpect(content().string(containsString("không phải tin nhắn")))
                .andExpect(content().string(containsString("Dạ em là shop, bác bấm Đồng ý kết bạn ạ.")));
    }

    /** Như Hộp thư: mặc định chỉ khách đã nhắn tới; "Mọi cuộc trò chuyện" thêm cả khách mới chỉ nhận tin, và mọi link giữ nguyên lựa chọn đó. */
    @Test
    void macDinhChiHienKhachCoNhan() throws Exception {
        line(1, lan, "OUT", "TIN_1", "Dạ em chào bác Lan.", "2026-12-01 09:00:00+07", null);
        mvc.perform(get("/zalo/chat").param("tab", "tat-ca").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Chi Mai")))
                .andExpect(content().string(not(containsString("Co Lan"))));
        mvc.perform(get("/zalo/chat").param("tab", "tat-ca").param("moi", "true").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Chi Mai")))
                .andExpect(content().string(containsString("Shop: Dạ em chào bác Lan.")))
                .andExpect(content().string(containsString("customer=" + lan + "&amp;account=1&amp;moi=true")));
    }

    /** Tin liền nhau cùng nguồn, cùng phút chỉ hiện nguồn và giờ một lần, ở tin cuối. */
    @Test
    void tinCungNguonCungPhutChiHienGioMotLan() throws Exception {
        line(1, mai, "OUT", "TIN_NHAC", "Tin nhắc một", "2026-12-01 09:20:00+07", null);
        line(1, mai, "OUT", "TIN_NHAC", "Tin nhắc hai", "2026-12-01 09:20:30+07", null);
        String html = mvc.perform(get("/zalo/chat").param("customer", String.valueOf(mai)).with(user("admin").roles("OWNER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(html).contains("Tin nhắc một", "Tin nhắc hai").containsOnlyOnce("Tin nhắc · 09:20");
    }

    @Test
    void trangChiXemKhongNhanThaoTacGuiNaoCa() throws Exception {
        mvc.perform(post("/zalo/chat").with(user("admin").roles("OWNER"))).andExpect(status().is4xxClientError());
    }
}
