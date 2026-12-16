package vn.shop.crm.health;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.invite.InviteService;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Tóm tắt tuần: nêu đúng điều lạ và số so với tuần trước, bỏ số thử và tin chạy thử, không lộ dữ liệu cá nhân, chỉ đọc. */
class WeeklySummaryTest extends AbstractPostgresTest {

    @Autowired WeeklySummary weekly;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired WebApplicationContext context;
    MockMvc mvc;

    private final List<Long> ids = new ArrayList<>();
    private long campaign;

    @BeforeEach
    void seed() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (int i = 1; i <= 6; i++) {
            ids.add(jdbc.sql("""
                    INSERT INTO customer (phone, name, address, segment, successful_purchases, province, last_order_on)
                    VALUES (:phone, :name, 'So 1 Duong BiMat', 'ONE_TIME', 1, 'tphcm', now()) RETURNING id""")
                    .param("phone", String.format("+84913000%03d", i)).param("name", "Tran Thi BiMat" + i).query(Long.class).single());
            contacts.approve(ids.getLast());
        }
        campaign = invites.createCampaign("Chiến dịch Hè", "Chào {ten}", 14, 6);
    }

    private void log(String scope, String kind, String outcome, String code, String ago) {
        jdbc.sql("INSERT INTO zalo_msg_log (scope, kind, outcome, code, account_id, at) VALUES (:s, :k, :o, :c, 1, now() - (:a)::interval)")
                .param("s", scope).param("k", kind).param("o", outcome).param("c", code, java.sql.Types.VARCHAR).param("a", ago).update();
    }

    private String all(WeeklySummary.Summary s) {
        StringBuilder b = new StringBuilder();
        s.unusual().forEach(n -> b.append(n.text()).append('\n'));
        s.numbers().forEach(n -> b.append(n.text()).append('\n'));
        return b.toString();
    }

    @Test
    void khongCoGiLaThiNoiThang() {
        var s = weekly.summary();
        assertThat(s.unusual()).hasSize(1);
        assertThat(s.unusual().getFirst().text()).contains("không có nhóm Zalo nào đang nhận khách");
        assertThat(s.numbers().getFirst().text()).isEqualTo("Đã gửi Tin 1 cho 0 khách (tuần trước cũng không có).");
        assertThat(s.campaigns()).isEmpty();
    }

    @Test
    void demSoTuanNayVaSoVoiTuanTruocBoSoThu() {
        List<Long> inv = jdbc.sql("SELECT id FROM invitation WHERE campaign_id = :c ORDER BY id").param("c", campaign).query(Long.class).list();
        for (int i = 0; i < 4; i++) {
            jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() - interval '1 day' WHERE id = :id").param("id", inv.get(i)).update();
        }
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() - interval '9 days' WHERE id = :id").param("id", inv.get(4)).update();
        jdbc.sql("UPDATE invitation SET friended_at = now() - interval '1 day' WHERE id IN (:a, :b)").param("a", inv.get(0)).param("b", inv.get(1)).update();
        jdbc.sql("UPDATE invitation SET joined_at = now() - interval '1 day' WHERE id = :a").param("a", inv.get(0)).update();
        // khách thứ ba là số thử: không tính
        jdbc.sql("INSERT INTO zalo_test_number (phone, note, created_by) SELECT phone, 't', 't' FROM customer WHERE id = :id").param("id", ids.get(2)).update();

        var s = weekly.summary();
        assertThat(s.numbers().get(0).text()).isEqualTo("Đã gửi Tin 1 cho 3 khách (tuần trước 1, tăng 2).");
        assertThat(s.numbers().get(1).text()).startsWith("2 khách đồng ý kết bạn");
        assertThat(s.numbers().get(2).text()).startsWith("1 khách đã vào nhóm");
        assertThat(s.campaigns()).singleElement().satisfies(c -> {
            assertThat(c.name()).isEqualTo("Chiến dịch Hè");
            assertThat(c.sent()).isEqualTo(3);
            assertThat(c.friended()).isEqualTo(2);
            assertThat(c.joined()).isEqualTo(1);
        });
    }

    @Test
    void loiTangThiBaoVaBoTinChayThuVaMaLa() {
        for (int i = 0; i < 6; i++) {
            log("REAL", "FRIEND", "SYSTEM_ERROR", "Z223", "1 day");
        }
        for (int i = 0; i < 6; i++) {
            log("REAL", "INVITE", "OK", null, "2 days");
        }
        log("REAL", "FRIEND", "SYSTEM_ERROR", "Z223", "9 days");
        for (int i = 0; i < 20; i++) {
            log("TEST:1", "INVITE", "PERSON_ERROR", "Z999", "1 day");
        }
        log("REAL", "INVITE", "SYSTEM_ERROR", "0900111222 goi me", "1 day");

        var text = all(weekly.summary());
        assertThat(text).contains("bị lỗi").contains("Số tin lỗi phía hệ thống tăng mạnh: 7 tin tuần này, tuần trước chỉ 1")
                .contains("Lỗi \"Lời mời kết bạn\" (mã Z223) xuất hiện 6 lần tuần này, tuần trước 1 lần")
                .doesNotContain("Z999").doesNotContain("0900");
    }

    @Test
    void loiDoKhachKhongTinhLaLoiHeThong() {
        // Báo cáo rà soát 15/12 (T4): khách chặn người lạ hay không tìm thấy tài khoản là lỗi do khách, không phải hệ thống hỏng.
        for (int i = 0; i < 8; i++) {
            log("REAL", "INVITE", "PERSON_ERROR", "STRANGER_BLOCKED", "1 day");
        }
        for (int i = 0; i < 4; i++) {
            log("REAL", "INVITE", "OK", null, "1 day");
        }
        var s = weekly.summary();
        String unusual = s.unusual().stream().map(WeeklySummary.Note::text).reduce("", String::concat);
        assertThat(unusual).doesNotContain("bị lỗi phía hệ thống").doesNotContain("tăng mạnh: 8").doesNotContain("Hôm qua có 8");
        assertThat(s.numbers().get(3).text())
                .isEqualTo("Tổng cộng 12 tin được gửi đi, trong đó 0 tin lỗi phía hệ thống (tuần trước cũng không có) và 8 tin không tới được khách"
                        + " (khách chặn người lạ, không tìm thấy tài khoản...).");
    }

    @Test
    void tuanNayKhongGuiGiTrongKhiTuanTruocCoThiCanhBao() {
        List<Long> inv = jdbc.sql("SELECT id FROM invitation WHERE campaign_id = :c ORDER BY id").param("c", campaign).query(Long.class).list();
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() - interval '10 days' WHERE id = :id").param("id", inv.getFirst()).update();
        assertThat(all(weekly.summary())).contains("Tuần này chưa gửi Tin 1 nào, trong khi tuần trước gửi 1");
    }

    @Test
    void trangCanDangNhapVaKhongLoDuLieuCaNhan() throws Exception {
        mvc.perform(get("/weekly-summary")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/weekly-summary").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tóm tắt tuần")))
                .andExpect(content().string(containsString("Có gì lạ")))
                .andExpect(content().string(not(containsString("BiMat"))))
                .andExpect(content().string(not(containsString("+84913000"))));
        mvc.perform(get("/").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Tuần này có gì lạ")));
    }
}
