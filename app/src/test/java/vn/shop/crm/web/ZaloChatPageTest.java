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

/** Trang "Lịch sử tin nhắn" (V75): chỉ chủ vào được, chỉ xem, đúng tài khoản, đúng khách, nội dung được thoát ký tự HTML. */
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
                .andExpect(content().string(containsString("Lịch sử tin nhắn")))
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

    @Test
    void trangChiXemKhongNhanThaoTacGuiNaoCa() throws Exception {
        mvc.perform(post("/zalo/chat").with(user("admin").roles("OWNER"))).andExpect(status().is4xxClientError());
    }
}
