package vn.shop.crm.zalo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.invite.GroupService;
import vn.shop.crm.invite.GroupStatus;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;
import vn.shop.crm.zalo.ZaloMessenger.Kind;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ba làn, bước 5 (ADR-0003 mục 3 và 5.2): đọc và lưu tin không cần AI; đọc không còn mới thì mọi việc hướng tới khách hoãn, trừ Tin 1; đọc
 * lại được thì tự chạy tiếp. Ở đây việc đọc BẬT và AI TẮT.
 */
@Import(ZaloTestConfig.class)
@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.auto.tick-millis=3600000",
        "app.zalo.group.deputy-id=99887766",
        "app.zalo.inbox.enabled=true"})
class ZaloInboxFreshnessTest extends AbstractPostgresTest {

    private static final String HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n";

    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired GroupService groups;
    @Autowired ZaloInviteSender sender;
    @Autowired ZaloFollowupSender followups;
    @Autowired ZaloMessageService messages;
    @Autowired ZaloAutoService zalo;
    @Autowired ZaloAutoScheduler scheduler;
    @Autowired ZaloInboxLanes lanes;
    @Autowired ZaloGroupCreationService creation;
    @Autowired ZaloGroupSettings groupSettings;
    @Autowired ZaloInboxService inbox;
    @Autowired ZaloInboxFreshness freshness;
    @Autowired ZaloAutoSettings cfg;
    @Autowired AppSettings settings;
    @Autowired FakeZaloGateway fake;
    @Autowired ZaloTestClock clock;

    long campaign;

    @BeforeEach
    void setUp() {
        StringBuilder csv = new StringBuilder(HEADER);
        for (int i = 1; i <= 4; i++) {
            csv.append("T").append(i).append(",DH").append(i).append(",05/01/2026 09:00:00,Khach ").append(i)
                    .append(",090000000").append(i).append(",1 Duong A Xa B Cần Thơ,Giao thành công\n");
        }
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        contacts.approveAllCandidates();
        campaign = invites.createCampaign("Đợt 1", "Chào {ten}, {cua_hang} tư vấn.", 30, 20);
        clock.set(LocalDateTime.of(2026, 11, 22, 10, 0));
        fake.reset();
        zalo.resetFriendSync();
        freshness.forget();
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

    private long inv(int n) {
        return jdbc.sql("SELECT i.id FROM invitation i JOIN customer c ON c.id = i.customer_id WHERE c.phone = :p")
                .param("p", "+8490000000" + n).query(Long.class).single();
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private void seconds(long s) {
        clock.advance(Duration.ofSeconds(s));
    }

    private void chiGiu(int n) {
        jdbc.sql("UPDATE invitation SET status = 'CANCELLED' WHERE status = 'READY' AND id <> :i").param("i", inv(n)).update();
    }

    @Test
    void aiTatVanLuuTinVaGiuTrangThaiChoConTinNhacThiDung() {
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), zalo_target_uid = '60000001' WHERE id = :i")
                .param("i", inv(1)).update();
        fake.pushInbound("60000001", "tin gia");

        assertThat(inbox.poll()).isEqualTo(1);

        assertThat(count("SELECT count(*) FROM zalo_message WHERE direction = 'IN'")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM zalo_inbound_task WHERE state = 'PENDING' AND attempts = 0")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM invitation WHERE inbound_at IS NOT NULL")).isEqualTo(1);
        assertThat(messages.blocker(ZaloMessageService.SCOPE_REAL, Kind.FRIEND, inv(1), null, null))
                .contains(ZaloMessageService.Block.INBOUND_PENDING);
        assertThat(followups.step()).isEqualTo(ZaloFollowupSender.Step.NOT_ACTIVE);
    }

    @Test
    void chuaKeoTinThiMoiViecNgoaiTin1DeuHoanConTin1VanDi() {
        for (Kind kind : new Kind[]{Kind.FRIEND, Kind.ASK_FRIEND, Kind.ACCEPT_FRIEND, Kind.UNDO_FRIEND, Kind.FOLLOWUP2,
                Kind.FOLLOWUP3, Kind.REPLY, Kind.WELCOME}) {
            assertThat(messages.blocker(ZaloMessageService.SCOPE_REAL, kind, null, null))
                    .as(kind.name()).contains(ZaloMessageService.Block.INBOUND_STALE);
        }
        assertThat(messages.sendFriendRequest(ZaloMessageService.SCOPE_REAL, inv(1), "70000001", "x").block())
                .isEqualTo(ZaloMessageService.Block.INBOUND_STALE);
        assertThat(count("SELECT count(*) FROM zalo_msg_log")).isZero();
        assertThat(cfg.tripped()).isFalse();

        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.INVITE_SENT);
        assertThat(fake.messages).hasSize(1);
        assertThat(fake.friendRequests).isEmpty();
    }

    @Test
    void docLoiQua60GiayThiHoanDocLaiDuocThiTuChayTiep() {
        chiGiu(1);
        inbox.pull();
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.INVITE_SENT);
        fake.inboxFails = true;
        seconds(125);
        inbox.pull();

        assertThat(sender.step()).isNotEqualTo(ZaloInviteSender.Step.FRIEND_SENT);
        assertThat(fake.friendRequests).isEmpty();
        assertThat(cfg.tripped()).isFalse();

        fake.inboxFails = false;
        inbox.pull();
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.FRIEND_SENT);
    }

    @Test
    void lanKeoCu60GiayVanDungDuocQuaMotGiayThiKhong() {
        inbox.pull();
        seconds(60);
        assertThat(freshness.stale()).isFalse();
        seconds(1);
        assertThat(freshness.stale()).isTrue();
    }

    @Test
    void lanDocChayXongThiNhipGuiKeTiepGuiDuoc() {
        chiGiu(1);
        inbox.pull();
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.INVITE_SENT);
        seconds(125);
        freshness.forget(); // như vừa khởi động lại

        scheduler.tick(); // nhịp gửi không tự kéo tin
        assertThat(fake.friendRequests).isEmpty();

        lanes.readAll().forEach(java.util.concurrent.CompletableFuture::join);
        scheduler.tick();

        assertThat(fake.friendRequests).hasSize(1);
    }

    @Test
    void lenhGuiDangTreoThiTinKhachVanDuocDocVaLuu() throws Exception {
        chiGiu(1);
        inbox.pull();
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.INVITE_SENT);
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), zalo_target_uid = '60000002' WHERE id = :i")
                .param("i", inv(2)).update();
        seconds(125);
        inbox.pull();
        var dangGui = new java.util.concurrent.CountDownLatch(1);
        var thaRa = new java.util.concurrent.CountDownLatch(1);
        fake.afterFriendRequest = () -> {
            dangGui.countDown();
            try {
                thaRa.await(60, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        var gui = java.util.concurrent.CompletableFuture.supplyAsync(() -> sender.step());
        try {
            assertThat(dangGui.await(15, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            fake.pushInbound("60000002", "tin gia trong luc dang gui");

            java.util.concurrent.CompletableFuture.allOf(lanes.readAll().toArray(java.util.concurrent.CompletableFuture[]::new))
                    .get(15, java.util.concurrent.TimeUnit.SECONDS);

            assertThat(count("SELECT count(*) FROM zalo_message WHERE direction = 'IN'")).isEqualTo(1);
            assertThat(gui).isNotDone();
        } finally {
            thaRa.countDown();
            gui.get(15, java.util.concurrent.TimeUnit.SECONDS);
            fake.afterFriendRequest = () -> {};
        }
    }

    @Test
    void chuaDocDuocTinMoiThiKhongThemAiVaoNhom() {
        long group = groups.create("Nhóm miền Tây", "https://zalo.me/g/tay", 50, "R:NAM");
        groups.setStatus(group, GroupStatus.OPEN);
        groups.setZaloGroupId(group, "1001");
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), sent_channel = 'MANUAL_EXPORT' WHERE id = :i")
                .param("i", inv(1)).update();
        fake.pushAdd("70000001", "84900000001", 1);
        zalo.poll();

        assertThat(zalo.addNext()).isEqualTo(ZaloAutoService.Step.UNREACHABLE);
        assertThat(fake.adds).isEmpty();

        inbox.pull();
        assertThat(zalo.addNext()).isEqualTo(ZaloAutoService.Step.ADDED);
    }

    @Test
    void chuaDocDuocTinMoiThiChuaTaoNhom() {
        groupSettings.setMode(ZaloGroupMode.CONFIRM, false, "mẹ");
        for (int n = 1; n <= 3; n++) {
            jdbc.sql("""
                            UPDATE invitation SET status = 'FRIENDED', sent_at = now() - interval '2 days',
                                   friended_at = now() - interval '1 day', zalo_uid = :u, zalo_add_state = 'WAITING_APPROVAL'
                            WHERE id = :id""").param("u", "7000000" + n).param("id", inv(n)).update();
        }
        assertThat(creation.step()).isEqualTo(ZaloGroupCreationService.Step.PROPOSED);
        creation.approve(creation.recent(1).getFirst().id(), "mẹ");

        assertThat(creation.step()).isEqualTo(ZaloGroupCreationService.Step.WAIT);
        assertThat(fake.creates).isEmpty();

        inbox.pull();
        assertThat(creation.step()).isEqualTo(ZaloGroupCreationService.Step.CREATED);
    }
}
