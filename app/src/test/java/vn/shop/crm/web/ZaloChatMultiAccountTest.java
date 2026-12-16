package vn.shop.crm.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.shipping.Carrier;
import vn.shop.crm.zalo.ZaloTestConfig;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Trang "Tin nhắn khách" khi có hai tài khoản Zalo phụ: chọn tài khoản 2 thì tab, link khách và nội dung đều thuộc tài khoản 2; việc mở đúng tài khoản của việc. */
@Import(ZaloTestConfig.class)
@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.auto.tick-millis=3600000",
        "app.zalo.accounts[0].id=2",
        "app.zalo.accounts[0].bridge-url=http://127.0.0.1:1",
        "app.zalo.accounts[0].bridge-key=k2"})
class ZaloChatMultiAccountTest extends AbstractPostgresTest {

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
        jdbc.sql("INSERT INTO zalo_account (id, label) VALUES (2, 'Tài khoản phụ 2') ON CONFLICT DO NOTHING").update();
        line(1, mai, "OUT", "Tin riêng của tài khoản một");
        line(2, lan, "IN", "Tin riêng của tài khoản hai");
    }

    private void line(long account, long customer, String dir, String body) {
        jdbc.sql("INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at) VALUES (:a, :c, :d, :s, :b, now())")
                .param("a", account).param("c", customer).param("d", dir).param("s", "IN".equals(dir) ? "KHACH" : "TIN_1").param("b", body).update();
    }

    @Test
    void chonTaiKhoanHaiThiTabLinkVaNoiDungDeuThuocTaiKhoanHai() throws Exception {
        mvc.perform(get("/zalo/chat").param("account", "2").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Co Lan")))
                .andExpect(content().string(not(containsString("Chi Mai"))))
                .andExpect(content().string(containsString("account=2")))
                .andExpect(content().string(containsString("aria-current=\"page\"")));
        mvc.perform(get("/zalo/chat").param("account", "2").param("customer", String.valueOf(lan)).with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tin riêng của tài khoản hai")))
                .andExpect(content().string(not(containsString("Tin riêng của tài khoản một"))))
                .andExpect(content().string(containsString("account=2")));
    }

    @Test
    void khachCuaTaiKhoanMotKhongXemDuocQuaTaiKhoanHai() throws Exception {
        mvc.perform(get("/zalo/chat").param("account", "2").param("customer", String.valueOf(mai)).with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Tin riêng của tài khoản một"))))
                .andExpect(content().string(containsString("Chọn một khách")));
    }

    /** Việc của khách ở tài khoản 2: thẻ Cần xử lý (đang xem tài khoản 1) vẫn liệt kê, link mở đúng tài khoản 2 và thấy tin của tài khoản 2. */
    @Test
    void viecOTaiKhoanHaiMoDungCuocTroChuyenTaiKhoanHai() throws Exception {
        jdbc.sql("""
                INSERT INTO reply_draft (account_id, customer_id, zalo_uid, state, reason, inbound_text, inbound_at)
                VALUES (2, :c, '8301', 'HANDOFF', 'NGOAI_PHAM_VI', 'Shop còn pin 48V không', now())""").param("c", lan).update();
        mvc.perform(get("/zalo/chat").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Co Lan")))
                .andExpect(content().string(containsString("customer=" + lan + "&amp;account=2")));
        mvc.perform(get("/zalo/chat").param("tab", "viec").param("customer", String.valueOf(lan)).param("account", "2")
                        .with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Việc cần làm với khách này")))
                .andExpect(content().string(containsString("Tin riêng của tài khoản hai")))
                .andExpect(content().string(containsString("Zalo: Tài khoản phụ 2")));
    }
}