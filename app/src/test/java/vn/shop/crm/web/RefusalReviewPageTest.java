package vn.shop.crm.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.inbox.RefusalReviewService;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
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

/** Trang "Tin nhắn khách" (gộp "Việc cần người thật xử lý" từ 16/12/2026): khách nhắn riêng trợ lý AI nghi từ chối (tạm dừng) và những lần AI đã tự ghi (Hoàn tác). */
class RefusalReviewPageTest extends AbstractPostgresTest {

    @Autowired WebApplicationContext context;
    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired RefusalReviewService reviews;
    @Autowired vn.shop.crm.inbox.ComebackService comebacks;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String csv = "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n"
                + "T1,DH1,05/01/2026 09:00:00,Chi Lan,0900000001,1 Duong A Xa B Cần Thơ,Giao thành công\n"
                + "T2,DH2,05/01/2026 09:00:00,Anh Hung,0900000002,1 Duong A Xa B Cần Thơ,Giao thành công\n";
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        contacts.approveAllCandidates();
        invites.createCampaign("Đợt 1", "Chào {ten}", 14, 20);
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), zalo_target_uid = '7001' WHERE customer_id = (SELECT id FROM customer WHERE phone = '+84900000001')").update();
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), zalo_target_uid = '7002' WHERE customer_id = (SELECT id FROM customer WHERE phone = '+84900000002')").update();
    }

    private long customer(String phone) {
        return jdbc.sql("SELECT id FROM customer WHERE phone = :p").param("p", phone).query(Long.class).single();
    }

    private org.springframework.test.web.servlet.ResultActions page(Object... params) throws Exception {
        var req = get("/zalo/chat").with(user("me").roles("OWNER"));
        for (int i = 0; i < params.length; i += 2) {
            req = req.param((String) params[i], String.valueOf(params[i + 1]));
        }
        return mvc.perform(req).andExpect(status().isOk());
    }

    private RefusalReviewService.Target target(String uid) {
        return reviews.targetFor(uid).orElseThrow();
    }

    @Test
    void hienViecTamDungVaViecAiDaGhiVoiNutDungVaDemTrenMenu() throws Exception {
        reviews.hold(target("7001"), RefusalReviewService.Reason.AI_KHONG_CHAC, "TU_CHOI", 0.6, "thôi phiền quá");
        reviews.autoRecord(target("7002"), "TU_CHOI", 0.95);
        // Thẻ Cần xử lý: khách đang bị tạm dừng nằm trong danh sách, kèm nhãn và đoạn tin
        page("tab", "viec")
                .andExpect(content().string(containsString("Chi Lan")))
                .andExpect(content().string(containsString("Nghi từ chối")))
                .andExpect(content().string(containsString("thôi phiền quá")));
        // Mở khách đó: hai nút xử lý nằm ngay trên cuộc trò chuyện
        page("tab", "viec", "customer", customer("+84900000001"))
                .andExpect(content().string(containsString("Việc cần làm với khách này")))
                .andExpect(content().string(containsString("Khách từ chối thật, đừng nhắn lại")))
                .andExpect(content().string(containsString("Khách không từ chối, cho tiếp tục")))
                .andExpect(content().string(containsString("name=\"back\"")));
        // Việc máy đã tự làm (có Hoàn tác) nằm ở thẻ Việc từ nhóm Zalo
        page("tab", "nhom")
                .andExpect(content().string(containsString("Máy đã tự làm")))
                .andExpect(content().string(containsString("AI ghi từ chối")))
                .andExpect(content().string(containsString("Anh Hung")))
                .andExpect(content().string(containsString("Hoàn tác")));
        // Địa chỉ cũ vẫn mở được: chuyển sang trang mới
        mvc.perform(get("/handoffs").with(user("me").roles("OWNER"))).andExpect(redirectedUrl("/zalo/chat?tab=viec"));
        mvc.perform(get("/").with(user("me").roles("STAFF"))).andExpect(status().isOk())
                .andExpect(content().string(containsString("khách nhắn riêng cần người thật xem")));
    }

    @Test
    void nutHoanTacVaChoTiepTucChayDuoc() throws Exception {
        reviews.hold(target("7001"), RefusalReviewService.Reason.AI_LOI, null, null, "thôi");
        reviews.autoRecord(target("7002"), "TU_CHOI", 0.95);
        long held = reviews.held().get(0).id();
        long auto = reviews.recentAuto(14).get(0).id();
        mvc.perform(post("/handoffs/refusals/" + held + "/release").with(user("me").roles("STAFF")).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/zalo/chat?tab=viec"));
        mvc.perform(post("/handoffs/refusals/" + auto + "/undo").with(user("me").roles("STAFF")).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.sql("SELECT string_agg(status, ',' ORDER BY id) FROM invitation").query(String.class).single()).isEqualTo("SENT,SENT");
        assertThat(contacts.isSuppressed("+84900000002")).isFalse();
        page("tab", "viec").andExpect(content().string(not(containsString("Nghi từ chối"))));
        page("tab", "nhom").andExpect(content().string(not(containsString("AI ghi từ chối"))));
    }

    @Test
    void chuaDangNhapKhongBamDuoc() throws Exception {
        mvc.perform(post("/handoffs/refusals/1/confirm").with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/handoffs/refusals/1/undo")).andExpect(status().isForbidden());
    }

    @Test
    void viecDaXuLyThiBaoLoiTiengViet() throws Exception {
        mvc.perform(post("/handoffs/refusals/999/confirm").with(user("me").roles("STAFF")).with(csrf()))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string(containsString("Việc này đã được xử lý")));
    }

    /** Khách từng từ chối nhắn lại: việc nổi bật, nút gỡ tay, giữ nguyên, Hoàn tác; số điện thoại không bị xóa. */
    @Test
    void viecKhachQuayLaiHienRaVaCacNutChayDuoc() throws Exception {
        long c1 = jdbc.sql("SELECT id FROM customer WHERE phone = '+84900000001'").query(Long.class).single();
        long c2 = jdbc.sql("SELECT id FROM customer WHERE phone = '+84900000002'").query(Long.class).single();
        contacts.suppress(c1, "khách từ chối");
        contacts.suppress(c2, "khách từ chối");
        for (long c : new long[]{c1, c2}) {
            jdbc.sql("""
                    INSERT INTO comeback (customer_id, invitation_id, state, reason, excerpt)
                    VALUES (:c, (SELECT id FROM invitation WHERE customer_id = :c), 'TASK', 'CHI_TAO_VIEC', 'cho hỏi mua pin')""")
                    .param("c", c).update();
        }
        page("tab", "viec").andExpect(content().string(containsString("Khách quay lại")));
        page("tab", "viec", "customer", c1)
                .andExpect(content().string(containsString("Khách từng bảo đừng nhắn nữa, nay tự nhắn tới")))
                .andExpect(content().string(containsString("cho hỏi mua pin")))
                .andExpect(content().string(containsString("Gỡ không nhắn nữa, cho vào nhóm")));
        long first = comebacks.tasks().get(0).id();
        long second = comebacks.tasks().get(1).id();
        mvc.perform(post("/handoffs/comebacks/" + first + "/keep").with(user("me").roles("STAFF")).with(csrf()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/zalo/chat?tab=viec"));
        mvc.perform(post("/handoffs/comebacks/" + second + "/lift").with(user("me").roles("STAFF")).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.sql("SELECT count(*) FROM customer").query(Long.class).single()).isEqualTo(2L);
        assertThat(jdbc.sql("SELECT count(*) FROM suppression").query(Long.class).single()).isEqualTo(2L);
        page("tab", "nhom")
                .andExpect(content().string(containsString("Mẹ gỡ cờ")))
                .andExpect(content().string(containsString("Hoàn tác")));
        long lifted = comebacks.recentLifted(14).get(0).id();
        mvc.perform(post("/handoffs/comebacks/" + lifted + "/undo").with(user("me").roles("STAFF")).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.sql("SELECT count(*) FROM suppression WHERE lifted_at IS NULL").query(Long.class).single()).isEqualTo(2L);
        mvc.perform(post("/handoffs/comebacks/" + first + "/lift").with(user("me").roles("STAFF")).with(csrf()))
                .andExpect(status().is4xxClientError()).andExpect(content().string(containsString("Việc này đã được xử lý")));
        mvc.perform(post("/handoffs/comebacks/1/undo")).andExpect(status().isForbidden());
    }
}
