package vn.shop.crm.zalo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.ImportException;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.auto.tick-millis=3600000",
        "app.zalo.safety.live=true"})
class ZaloDriftTest extends AbstractPostgresTest {

    @Autowired ZaloDrift drift;
    @Autowired WebApplicationContext context;
    MockMvc mvc;
    long campaign;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        campaign = jdbc.sql("""
                INSERT INTO invitation_campaign (name, message_template, expires_days, created_by)
                VALUES ('Đợt thử', 'Chào {ten} ạ.', 14, 'test') RETURNING id
                """).query(Long.class).single();
    }

    @Test
    void loiMoiKhongConChoHienLechVaChoGuiLaiDungMotLan() {
        long inv = invite("Khách một", "0900000111");
        observe(inv, "NONE", "friend_request_at + interval '2 hours'");

        assertThat(ZaloAccountContext.call(1, drift::count)).isEqualTo(1);
        var rows = ZaloAccountContext.call(1, drift::rows);
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.kind()).isEqualTo(ZaloDrift.INVITE_GONE);
            assertThat(r.who()).isEqualTo("Khách một (số …0111)");
            assertThat(r.canResend()).isTrue();
        });

        drift.resend(inv, "mẹ");
        var after = jdbc.sql("SELECT friend_request_at, friend_request_outcome, friend_request_retry_at FROM invitation WHERE id = :id")
                .param("id", inv).query().singleRow();
        assertThat(after.get("friend_request_at")).isNull();
        assertThat(after.get("friend_request_outcome")).isNull();
        assertThat(after.get("friend_request_retry_at")).isNotNull();
        assertThat(ZaloAccountContext.call(1, drift::count)).isZero();
        // lần hai: đã gửi lại một lần rồi nên bị từ chối
        assertThatThrownBy(() -> drift.resend(inv, "mẹ")).isInstanceOf(ImportException.class);
    }

    @Test
    void cauNoiDaGhiNhoLoiMoiThiKhongXepGuiLaiVaBaoRoLyDo() {
        long inv = invite("Khách ghi nhớ", "0900000119");
        observe(inv, "NONE", "friend_request_at + interval '2 hours'");
        // ADH đã ghi lần gửi thành công: sổ chống trùng của cầu nối chắc chắn cũng đã ghi nên sẽ trả DUPLICATE
        jdbc.sql("INSERT INTO zalo_msg_log (at, scope, kind, ref_id, outcome, account_id) VALUES (now(), 'REAL', 'FRIEND', :i, 'OK', 1)")
                .param("i", inv).update();

        assertThat(ZaloAccountContext.call(1, drift::count)).isEqualTo(1); // vẫn hiện ở tab để người xem và bấm Đã xem
        assertThat(ZaloAccountContext.call(1, drift::rows)).singleElement().satisfies(r -> {
            assertThat(r.canResend()).isFalse();
            assertThat(r.advice()).contains("ghi nhớ").contains("DUPLICATE").contains("kết bạn tay");
        });
        assertThatThrownBy(() -> drift.resend(inv, "mẹ")).isInstanceOf(ImportException.class)
                .hasMessageContaining("ghi nhớ");
        assertThat(jdbc.sql("SELECT friend_request_retry_at IS NULL AND friend_request_outcome = 'SENT' FROM invitation WHERE id = :id")
                .param("id", inv).query(Boolean.class).single()).isTrue(); // không đổi gì
    }

    @Test
    void khongHienKhiDocQuaSomHoacTungLaBanHoacKhachDaThanhBan() {
        long soon = invite("Đọc sớm", "0900000112");
        observe(soon, "NONE", "friend_request_at + interval '5 minutes'");
        long wasFriend = invite("Từng là bạn", "0900000113");
        observe(wasFriend, "NONE", "friend_request_at + interval '2 hours'");
        jdbc.sql("""
                INSERT INTO zalo_friend_observation_event (account_id, invitation_id, state, observed_at, expected_outcome, needs_review, attempt_at)
                SELECT account_id, id, 'FRIENDS', now(), 'SENT', false, friend_request_at FROM invitation WHERE id = :id
                """).param("id", wasFriend).update();
        long friended = invite("Đã kết bạn", "0900000114");
        observe(friended, "NONE", "friend_request_at + interval '2 hours'");
        jdbc.sql("UPDATE invitation SET friended_at = now() WHERE id = :id").param("id", friended).update();
        long pending = invite("Còn chờ", "0900000115");
        observe(pending, "OUTGOING", "friend_request_at + interval '2 hours'");

        assertThat(ZaloAccountContext.call(1, drift::count)).isZero();
        assertThatThrownBy(() -> drift.resend(soon, "mẹ")).isInstanceOf(ImportException.class);
    }

    @Test
    void daXemAnLechVaLoiMoiMoiThiHienLai() {
        long inv = invite("Khách hai", "0900000116");
        observe(inv, "NONE", "friend_request_at + interval '2 hours'");
        drift.acknowledge(inv, ZaloDrift.INVITE_GONE, "mẹ");
        assertThat(ZaloAccountContext.call(1, drift::count)).isZero();
        // lời mời gửi lại ở thời điểm khác thì là lần lệch mới
        jdbc.sql("UPDATE invitation SET friend_request_at = friend_request_at + interval '1 day' WHERE id = :id").param("id", inv).update();
        jdbc.sql("UPDATE zalo_friend_observation SET attempt_at = attempt_at + interval '1 day', last_confirmed_at = last_confirmed_at + interval '1 day' WHERE invitation_id = :id")
                .param("id", inv).update();
        assertThat(ZaloAccountContext.call(1, drift::count)).isEqualTo(1);
    }

    @Test
    void khachHuyBanChiBaoKhongCoNutGuiLai() {
        long inv = invite("Khách ba", "0900000117");
        jdbc.sql("UPDATE invitation SET friended_at = now() - interval '2 days', zalo_uid = '800000117' WHERE id = :id").param("id", inv).update();
        jdbc.sql("""
                INSERT INTO zalo_friend_presence (account_id, invitation_id, checked_at, last_seen_at, missing_since, missing_checks)
                VALUES (1, :id, now(), now() - interval '1 day', now() - interval '3 hours', 2)
                """).param("id", inv).update();
        var rows = ZaloAccountContext.call(1, drift::rows);
        assertThat(rows).singleElement().satisfies(r -> {
            assertThat(r.kind()).isEqualTo(ZaloDrift.UNFRIENDED);
            assertThat(r.canResend()).isFalse();
        });
        // mới thiếu mặt một lần thì chưa báo
        jdbc.sql("UPDATE zalo_friend_presence SET missing_checks = 1 WHERE invitation_id = :id").param("id", inv).update();
        assertThat(ZaloAccountContext.call(1, drift::count)).isZero();
    }

    @Test
    void trangHienTabVaNutChiChoChuCuaHang() throws Exception {
        long inv = invite("Khách bốn", "0900000118");
        observe(inv, "NONE", "friend_request_at + interval '2 hours'");

        mvc.perform(get("/zalo").param("tab", "lech").with(user("admin").roles("OWNER")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Lệch trạng thái (1)")))
                .andExpect(content().string(containsString("Khách bốn (số …0118)")))
                .andExpect(content().string(containsString("Gửi lại lời mời")))
                .andExpect(content().string(not(containsString("0900000118"))));
        mvc.perform(post("/zalo/drift/" + inv + "/resend").with(csrf()).with(user("admin").roles("OWNER")))
                .andExpect(status().is3xxRedirection());
        assertThat(jdbc.sql("SELECT friend_request_retry_at IS NOT NULL FROM invitation WHERE id = :id").param("id", inv)
                .query(Boolean.class).single()).isTrue();
        mvc.perform(post("/zalo/drift/" + inv + "/resend").with(csrf()).with(user("employee")))
                .andExpect(status().isForbidden());
    }

    private void observe(long invitation, String state, String confirmedAtExpr) {
        jdbc.sql(("""
                INSERT INTO zalo_friend_observation
                    (account_id, invitation_id, state, observed_at, last_confirmed_state, last_confirmed_at, needs_review, attempt_at)
                SELECT account_id, id, :state, %s, :state, %s, true, friend_request_at FROM invitation WHERE id = :id
                """).formatted(confirmedAtExpr, confirmedAtExpr)).param("state", state).param("id", invitation).update();
    }

    private long invite(String name, String phone) {
        long customer = jdbc.sql("""
                INSERT INTO customer (name, phone, segment, successful_purchases)
                VALUES (:name, :phone, 'ONE_TIME', 1) RETURNING id
                """).param("name", name).param("phone", phone).query(Long.class).single();
        return jdbc.sql("""
                INSERT INTO invitation (campaign_id, customer_id, account_id, token, expires_at, status, sent_channel,
                    friend_request_at, friend_request_outcome, zalo_target_uid)
                VALUES (:camp, :customer, 1, :token, now() + interval '10 days', 'SENT', 'ZALO_AUTO',
                    now() - interval '1 day', 'SENT', :uid)
                RETURNING id
                """).param("camp", campaign).param("customer", customer).param("token", "drift-" + customer)
                .param("uid", "9" + customer).query(Long.class).single();
    }
}
