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

/**
 * Báo cáo sức khỏe (29/11/2026): đếm đúng phễu, tin theo ngày, lỗi theo mã, nhóm và cảnh báo; khách thuộc số thử và tin chạy thử không lọt vào số thật;
 * trang cần đăng nhập và không lộ tên, số điện thoại hay chữ tự do.
 */
class HealthReportTest extends AbstractPostgresTest {

    @Autowired HealthReportService service;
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
                    .param("phone", String.format("+84912000%03d", i)).param("name", "Le Van BiMat" + i).query(Long.class).single());
            contacts.approve(ids.getLast());
        }
        campaign = invites.createCampaign("Thử", "Chào {ten}", 14, 6);
    }

    private List<Long> invitations() {
        return jdbc.sql("SELECT id FROM invitation WHERE campaign_id = :c ORDER BY id").param("c", campaign).query(Long.class).list();
    }

    private void log(String scope, String kind, String outcome, String code) {
        jdbc.sql("INSERT INTO zalo_msg_log (scope, kind, outcome, code, account_id) VALUES (:s, :k, :o, :c, 1)")
                .param("s", scope).param("k", kind).param("o", outcome).param("c", code, java.sql.Types.VARCHAR).update();
    }

    @Test
    void demPhenKetBanVaoNhomTheoTaiKhoanVaBoSoThu() {
        List<Long> inv = invitations();
        for (int i = 0; i < 4; i++) {
            jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() WHERE id = :id").param("id", inv.get(i)).update();
        }
        jdbc.sql("UPDATE invitation SET friended_at = now() WHERE id IN (:a, :b)").param("a", inv.get(0)).param("b", inv.get(1)).update();
        jdbc.sql("UPDATE invitation SET joined_at = now() WHERE id = :a").param("a", inv.get(0)).update();
        jdbc.sql("UPDATE invitation SET friend_request_outcome = 'UNKNOWN' WHERE id = :a").param("a", inv.get(2)).update();
        // khách thứ tư là số thử: không được tính
        jdbc.sql("INSERT INTO zalo_test_number (phone, note, created_by) SELECT phone, 't', 't' FROM customer WHERE id = :id").param("id", ids.get(3)).update();

        var total = service.report().total();
        assertThat(total.invited()).isEqualTo(3);
        assertThat(total.friended()).isEqualTo(2);
        assertThat(total.joined()).isEqualTo(1);
        assertThat(total.friendRequestUnknown()).isEqualTo(1);
        assertThat(total.friendedPercent()).isCloseTo(66.7, org.assertj.core.data.Offset.offset(0.1));
        assertThat(service.report().byAccount()).hasSize(1);
    }

    @Test
    void tinTheoNgayVaLoiTheoMaChiTinhTinThat() {
        log("REAL", "INVITE", "OK", null);
        log("REAL", "INVITE", "PERSON_ERROR", "Z216");
        log("REAL", "FRIEND", "SYSTEM_ERROR", "Z223");
        log("REAL", "FRIEND", "SYSTEM_ERROR", "Z223");
        log("REAL", "REPLY", "OK", null);
        log("TEST:1", "INVITE", "PERSON_ERROR", "Z999"); // chạy thử: bỏ
        log("REAL", "FRIEND", "SYSTEM_ERROR", "0900111222 goi me"); // mã lạ: không lọt chuỗi tự do
        log("REAL", "INVITE", "DANG_GOI", null);

        var report = service.report();
        var today = report.days().getFirst();
        assertThat(report.days()).hasSize(HealthReportService.DAYS);
        assertThat(today.invite().total()).isEqualTo(3);
        assertThat(today.invite().bad()).isEqualTo(2);
        assertThat(today.friend().total()).isEqualTo(3);
        assertThat(today.other().total()).isEqualTo(1);
        assertThat(report.errors()).anySatisfy(e -> {
            assertThat(e.kind()).isEqualTo("FRIEND");
            assertThat(e.code()).isEqualTo("Z223");
            assertThat(e.count()).isEqualTo(2);
        });
        assertThat(report.errors()).noneMatch(e -> e.code().equals("Z999"));
        assertThat(report.errors()).noneMatch(e -> e.code().contains("0900"));
        assertThat(report.unknownMessages()).isEqualTo(1);
    }

    @Test
    void nhomPhoNhomVaCanhBao() {
        jdbc.sql("INSERT INTO zalo_group (name, status, target_customers, actual_customers) VALUES ('Nhom A', 'OPEN', 5, 3), ('Nhom B', 'OPEN', 5, 4), ('Nhom C', 'CLOSED', 5, 5)").update();
        jdbc.sql("""
                INSERT INTO zalo_group_proposal (scope, group_name, reason, waiting_count, state, group_id, deputy_state, deputy_code)
                SELECT 'S:X', 'Nhom A', 'r', 3, 'DONE', id, 'FAILED', 'Z88' FROM zalo_group WHERE name = 'Nhom A'""").update();
        jdbc.sql("INSERT INTO zalo_health_alert (kind, severity, detail, opened_at, last_seen_at) VALUES ('MAT_PHIEN', 'CRITICAL', 'x', now(), now())").update();

        var report = service.report();
        assertThat(report.groups()).anySatisfy(g -> {
            assertThat(g.status()).isEqualTo("OPEN");
            assertThat(g.groups()).isEqualTo(2);
            assertThat(g.actual()).isEqualTo(7);
        });
        assertThat(report.deputies()).anySatisfy(d -> {
            assertThat(d.state()).isEqualTo("FAILED");
            assertThat(d.code()).isEqualTo("Z88");
        });
        assertThat(report.alerts()).hasSize(1);
    }

    @Test
    void trangCanDangNhapVaKhongLoDuLieuCaNhan() throws Exception {
        mvc.perform(get("/health-report")).andExpect(status().is3xxRedirection());
        log("REAL", "INVITE", "PERSON_ERROR", "Z216");
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() WHERE id = :id").param("id", invitations().getFirst()).update();
        mvc.perform(get("/health-report").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Báo cáo sức khỏe")))
                .andExpect(content().string(containsString("Z216")))
                .andExpect(content().string(not(containsString("BiMat"))))
                .andExpect(content().string(not(containsString("+84912000"))));
    }
}
