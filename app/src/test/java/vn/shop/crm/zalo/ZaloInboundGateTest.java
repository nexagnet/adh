package vn.shop.crm.zalo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.inbox.RefusalReviewService;
import vn.shop.crm.invite.GroupService;
import vn.shop.crm.invite.GroupStatus;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;
import vn.shop.crm.zalo.ZaloMessenger.Kind;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Ba làn, bước 4 (ADR-0003 mục 5.1): khách còn tin chưa xử lý thì không gửi gì và không thêm vào nhóm; khách khác vẫn đi tiếp; người xem xong
 * thì chốt mở.
 */
@Import(ZaloTestConfig.class)
@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.auto.tick-millis=3600000"})
class ZaloInboundGateTest extends AbstractPostgresTest {

    private static final String HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n";
    /** Nhiều hơn số việc một bộ gửi xét mỗi nhịp (25). */
    private static final int CUSTOMERS = 27;

    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired GroupService groups;
    @Autowired ZaloInviteSender sender;
    @Autowired ZaloMessageService messages;
    @Autowired ZaloAutoService zalo;
    @Autowired ZaloAutoSettings cfg;
    @Autowired ZaloInboundStore inbound;
    @Autowired RefusalReviewService reviews;
    @Autowired AppSettings settings;
    @Autowired FakeZaloGateway fake;
    @Autowired ZaloTestClock clock;
    @Autowired WebApplicationContext context;

    long campaign;

    @BeforeEach
    void setUp() {
        StringBuilder csv = new StringBuilder(HEADER);
        for (int i = 1; i <= CUSTOMERS; i++) {
            csv.append("T").append(i).append(",DH").append(i).append(",05/01/2026 09:00:00,Khach ").append(i)
                    .append(",").append("09000001%02d".formatted(i)).append(",1 Duong A Xa B Hà Nội,Giao thành công\n");
        }
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        contacts.approveAllCandidates();
        campaign = invites.createCampaign("Đợt 1", "Chào {ten}, {cua_hang} tư vấn.", 30, CUSTOMERS);
        clock.set(LocalDateTime.of(2026, 11, 22, 10, 0));
        fake.reset();
        zalo.resetFriendSync();
        settings.set("zalo.msg.enabled", "false", "test");
        settings.set("zalo.msg.daily", "10", "test");
        settings.set("zalo.msg.gap_seconds", "120", "test");
        settings.set("zalo.friend.daily", "10", "test");
        settings.set("zalo.friend.paused_until", "", "test");
        settings.set("zalo.auto.mode", "OFF", "test");
        settings.set("campaigns.paused", "false", "test");
        cfg.reopen("test");
        cfg.setMode(ZaloMode.AUTO, true, "mẹ");
        messages.setEnabled(true, "mẹ");
        sender.approveCampaign(campaign, "mẹ");
    }

    @AfterEach
    void goTriggerGia() {
        jdbc.sql("DROP TRIGGER IF EXISTS test_tin_moi ON zalo_msg_log").update();
    }

    // ---------- tiện ích ----------

    private static String phone(int n) {
        return "+849000001%02d".formatted(n);
    }

    private long inv(int n) {
        return jdbc.sql("SELECT i.id FROM invitation i JOIN customer c ON c.id = i.customer_id WHERE c.phone = :p")
                .param("p", phone(n)).query(Long.class).single();
    }

    private long cust(long invitation) {
        return jdbc.sql("SELECT customer_id FROM invitation WHERE id = :i").param("i", invitation).query(Long.class).single();
    }

    /** Khách của lời mời này vừa nhắn một tin mà chưa xử lý xong. */
    private void tinCho(long invitation, String state) {
        long message = jdbc.sql("""
                        INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at)
                        VALUES (1, :c, 'IN', 'KHACH', 'tin gia', now()) RETURNING id""")
                .param("c", cust(invitation)).query(Long.class).single();
        jdbc.sql("""
                        INSERT INTO zalo_inbound_task (message_id, account_id, invitation_id, route, uid_column, state)
                        VALUES (:m, 1, :i, 'ACTIVE', 'TARGET', :s)""")
                .param("m", message).param("i", invitation).param("s", state).update();
    }

    private void xuLyXong() {
        jdbc.sql("UPDATE zalo_inbound_task SET state = 'DONE'").update();
    }

    private void gap() {
        clock.advance(Duration.ofSeconds(125));
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private long sentInvitation() {
        return jdbc.sql("SELECT id FROM invitation WHERE status = 'SENT'").query(Long.class).single();
    }

    private void chiGiu(int n) {
        jdbc.sql("UPDATE invitation SET status = 'CANCELLED' WHERE status = 'READY' AND id <> :i").param("i", inv(n)).update();
    }

    private Optional<ZaloMessageService.Block> blocker(Kind kind, long invitation) {
        return messages.blocker(ZaloMessageService.SCOPE_REAL, kind, invitation, null, null);
    }

    // ---------- Tin 1 ----------

    @Test
    void hon25KhachBiChotDungDauHangKhongLamKetKhachPhiaSau() {
        for (int n = 1; n < CUSTOMERS; n++) {
            tinCho(inv(n), n % 2 == 0 ? "PENDING" : "FAILED");
        }
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.INVITE_SENT);
        assertThat(sentInvitation()).isEqualTo(inv(CUSTOMERS));
        gap();
        // khách không bị chốt vẫn đi tiếp bước sau; 26 khách kia không được gửi Tin 1
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.FRIEND_SENT);
        assertThat(fake.messages).hasSize(1);
        xuLyXong();
        gap();
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.INVITE_SENT);
    }

    // ---------- mọi loại việc gửi ----------

    @Test
    void moiViecGuiTheoLoiMoiDeuBiChot() {
        long invitation = inv(1);
        tinCho(invitation, "PENDING");
        for (Kind kind : new Kind[]{Kind.INVITE, Kind.FRIEND, Kind.ASK_FRIEND, Kind.ACCEPT_FRIEND, Kind.UNDO_FRIEND,
                Kind.FOLLOWUP2, Kind.FOLLOWUP3}) {
            assertThat(blocker(kind, invitation)).as(kind.name()).contains(ZaloMessageService.Block.INBOUND_PENDING);
        }
        assertThat(blocker(Kind.INVITE, inv(2))).isEmpty(); // khách khác không bị gì
        // gọi thẳng cổng gửi cũng không chạm Zalo và không giành chỗ
        assertThat(messages.sendByUid(ZaloMessageService.SCOPE_REAL, Kind.INVITE, invitation, "70000001", "x", null, null).block())
                .isEqualTo(ZaloMessageService.Block.INBOUND_PENDING);
        assertThat(messages.sendFriendRequest(ZaloMessageService.SCOPE_REAL, invitation, "70000001", "x").block())
                .isEqualTo(ZaloMessageService.Block.INBOUND_PENDING);
        assertThat(fake.messages).isEmpty();
        assertThat(fake.friendRequests).isEmpty();
        assertThat(count("SELECT count(*) FROM zalo_msg_log")).isZero();
        assertThat(count("SELECT count(*) FROM invitation WHERE friend_request_at IS NOT NULL")).isZero();
    }

    @Test
    void tinMoiToiSauKhiDaGianhChoThiVanKhongGui() {
        // Giả lập tin của khách được ghi đúng lúc giành chỗ: trigger ghi tin chờ ngay khi dòng sổ "đang gọi" được thêm.
        chiGiu(1);
        jdbc.sql("""
                CREATE OR REPLACE FUNCTION test_tin_moi() RETURNS trigger LANGUAGE plpgsql AS '
                DECLARE m BIGINT;
                BEGIN
                    INSERT INTO zalo_message (account_id, customer_id, direction, source, body, at)
                    SELECT 1, customer_id, ''IN'', ''KHACH'', ''tin gia'', now() FROM invitation WHERE id = NEW.ref_id RETURNING id INTO m;
                    INSERT INTO zalo_inbound_task (message_id, account_id, invitation_id, route, uid_column, state)
                    VALUES (m, 1, NEW.ref_id, ''ACTIVE'', ''TARGET'', ''PENDING'');
                    RETURN NEW;
                END'""").update();
        jdbc.sql("CREATE TRIGGER test_tin_moi AFTER INSERT ON zalo_msg_log FOR EACH ROW EXECUTE FUNCTION test_tin_moi()").update();

        assertThat(sender.step()).isNotEqualTo(ZaloInviteSender.Step.INVITE_SENT);

        assertThat(count("SELECT count(*) FROM zalo_inbound_task")).isEqualTo(1);
        assertThat(fake.messages).isEmpty();
        assertThat(count("SELECT count(*) FROM zalo_msg_log")).isZero();
        assertThat(jdbc.sql("SELECT status FROM invitation WHERE id = :i").param("i", inv(1)).query(String.class).single())
                .isEqualTo("READY");
    }

    @Test
    void loiMoiKetBanChoToiKhiTinCuaKhachDuocXuLyXong() {
        chiGiu(1);
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.INVITE_SENT);
        tinCho(sentInvitation(), "FAILED");
        gap();
        assertThat(sender.step()).isNotEqualTo(ZaloInviteSender.Step.FRIEND_SENT);
        assertThat(fake.friendRequests).isEmpty();
        xuLyXong();
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.FRIEND_SENT);
    }

    // ---------- thêm vào nhóm ----------

    @Test
    void khachConTinChoThiChuaDuocThemVaoNhom() {
        long group = groups.create("Nhóm miền Bắc", "https://zalo.me/g/bac", 50, "R:BAC");
        groups.setStatus(group, GroupStatus.OPEN);
        groups.setZaloGroupId(group, "1001");
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), sent_channel = 'MANUAL_EXPORT' WHERE id = :i")
                .param("i", inv(1)).update();
        fake.pushAdd("70000001", phone(1).substring(1), 1);
        zalo.poll();
        tinCho(inv(1), "PENDING");

        zalo.addNext();
        assertThat(fake.adds).isEmpty();

        xuLyXong();
        assertThat(zalo.addNext()).isEqualTo(ZaloAutoService.Step.ADDED);
    }

    // ---------- người xem xong thì chốt mở ----------

    @Test
    void trangViecCanNguoiThatLietKeKhachBiKetVaNutDaXemMoChot() throws Exception {
        long invitation = inv(1);
        tinCho(invitation, "FAILED");
        tinCho(inv(2), "PENDING"); // mới tới, hệ thống còn đang xử lý: chưa phải việc của người
        assertThat(inbound.stuck()).singleElement().satisfies(s -> assertThat(s.customerId()).isEqualTo(cust(invitation)));
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var owner = user("admin").roles("OWNER");
        mvc.perform(get("/zalo/chat").param("tab", "viec").with(owner)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("tin chưa xử lý được")));
        mvc.perform(get("/zalo/chat").param("tab", "viec").param("customer", String.valueOf(cust(invitation))).with(owner)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Hệ thống đang không gửi gì cho khách này")));

        mvc.perform(post("/handoffs/inbound/" + cust(invitation) + "/seen").with(owner).with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(inbound.stuckCount()).isZero();
        assertThat(blocker(Kind.INVITE, invitation)).isEmpty();
        assertThat(blocker(Kind.INVITE, inv(2))).contains(ZaloMessageService.Block.INBOUND_PENDING);
    }

    @Test
    void tinChoQuaLauCungHienRaChoNguoiXem() {
        tinCho(inv(1), "PENDING");
        jdbc.sql("UPDATE zalo_inbound_task SET created_at = now() - interval '31 minutes'").update();
        assertThat(inbound.stuckCount()).isEqualTo(1);
    }

    @Test
    void khachDangONghiTuChoiThiXuLyODoVaQuyetXongThiChotMo() {
        long invitation = inv(1);
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now() WHERE id = :i").param("i", invitation).update();
        reviews.hold(new RefusalReviewService.Target(invitation, cust(invitation), "SENT"), RefusalReviewService.Reason.AI_LOI,
                null, null, "tin gia");
        tinCho(invitation, "FAILED");
        assertThat(inbound.stuck()).isEmpty(); // không liệt kê hai lần

        reviews.release(reviews.held().getFirst().id());

        assertThat(count("SELECT count(*) FROM zalo_inbound_task WHERE state = 'FAILED'")).isZero();
        assertThat(blocker(Kind.INVITE, invitation)).isNotEqualTo(Optional.of(ZaloMessageService.Block.INBOUND_PENDING));
    }
}
