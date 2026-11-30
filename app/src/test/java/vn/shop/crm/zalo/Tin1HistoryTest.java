package vn.shop.crm.zalo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;
import vn.shop.crm.zalo.ZaloMessenger.Result;
import vn.shop.crm.zalo.ZaloMessenger.Sent;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 29/11/2026: Tin 1 "không rõ đã gửi chưa" được đối chiếu với lịch sử tin đã gửi trên Zalo (chỉ đọc). Có tin thì khách là "đã gửi"; đọc đủ mà không thấy thì mới được
 * gửi lại MỘT lần qua cổng gửi chung (do người bấm, hoặc tự khi công tắc bật); chưa đọc tới thì không kết luận. Không bao giờ gửi khi chưa đối chiếu.
 */
@Import(ZaloTestConfig.class)
@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.auto.tick-millis=3600000"})
class Tin1HistoryTest extends AbstractPostgresTest {

    private static final String HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n";

    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired ZaloInviteSender sender;
    @Autowired ZaloMessageService messages;
    @Autowired ZaloAutoSettings cfg;
    @Autowired AppSettings appSettings;
    @Autowired FakeZaloGateway fake;
    @Autowired ZaloTestClock clock;
    @Autowired JdbcClient jdbc;
    @Autowired Tin1HistoryCheck history;
    @Autowired ManualAttention attention;

    long campaign;
    long invitation;

    @BeforeEach
    void setUp() {
        StringBuilder csv = new StringBuilder(HEADER);
        csv.append("T1,DH1,05/01/2026 09:00:00,Khach 1,0900000001,1 Duong A Xa B Hà Nội,Giao thành công\n");
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        contacts.approveAllCandidates();
        campaign = invites.createCampaign("Đợt 1", "Chào {ten}, {cua_hang} tư vấn.", 30, 20);
        clock.set(LocalDateTime.of(2026, 11, 22, 10, 0));
        fake.reset();
        appSettings.set("zalo.msg.enabled", "false", "test");
        appSettings.set("zalo.msg.daily", "10", "test");
        appSettings.set("zalo.msg.gap_seconds", "120", "test");
        appSettings.set("zalo.auto.mode", "OFF", "test");
        appSettings.set("campaigns.paused", "false", "test");
        appSettings.set(Tin1HistoryCheck.AUTO_RETRY, "false", "test");
        cfg.reopen("test");
        cfg.setMode(ZaloMode.AUTO, true, "mẹ");
        messages.setEnabled(true, "mẹ");
        sender.approveCampaign(campaign, "mẹ");
        // Tin 1 không rõ kết quả (Zalo báo lỗi lạ, không biết đã đi hay chưa): khách ở FAILED, cầu dao nhảy
        fake.willReturnMessage(new Sent(Result.SYSTEM_ERROR, "Z216", null, 0, false));
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.TRIPPED);
        invitation = jdbc.sql("SELECT id FROM invitation").query(Long.class).single();
        assertThat(state()).isEqualTo("FAILED");
        cfg.reopen("test");
        fake.historyAsked.clear();
        fake.messages.clear();
        clock.advance(Duration.ofMinutes(5));
    }

    private String state() {
        return jdbc.sql("SELECT status FROM invitation WHERE id = :i").param("i", invitation).query(String.class).single();
    }

    private String historyState() {
        return jdbc.sql("SELECT tin1_history_state FROM invitation WHERE id = :i").param("i", invitation).query(String.class).optional().orElse(null);
    }

    @Test
    void khongRoThiChuaDuocGuiLaiKhiChuaDoiChieu() {
        assertThatThrownBy(() -> attention.retryInvite(campaign, invitation, "mẹ")).isInstanceOf(ImportException.class);
        assertThat(attention.retryInviteCount(campaign)).isZero();
        assertThat(fake.messages).isEmpty();
    }

    @Test
    void doiChieuHoiDungCuaSoGioQuanhLucGiuCho() {
        fake.historyResult = new ZaloGateway.SentHistory(true, null, true, Set.of());
        var r = history.checkCampaign(campaign, "mẹ");
        assertThat(r.ok()).isTrue();
        assertThat(fake.historyAsked).hasSize(1);
        var w = fake.historyAsked.getFirst().getFirst();
        assertThat(w.id()).isEqualTo(invitation);
        assertThat(Duration.between(w.from(), w.to())).isEqualTo(Duration.ofSeconds(160));
        var sentAt = jdbc.sql("SELECT sent_at FROM invitation WHERE id = :i").param("i", invitation).query(java.time.OffsetDateTime.class).single();
        assertThat(sentAt.toInstant().minus(Duration.ofSeconds(10))).isEqualTo(w.from());
    }

    @Test
    void thayTinDaDiThiKhachLaDaGuiVaKhongGuiLai() {
        fake.historyResult = new ZaloGateway.SentHistory(true, null, true, Set.of(invitation));
        var r = history.checkCampaign(campaign, "mẹ");
        assertThat(r.sent()).isEqualTo(1);
        assertThat(state()).isEqualTo("SENT");
        assertThat(historyState()).isEqualTo("SENT");
        assertThat(jdbc.sql("SELECT outcome FROM invitation_touch WHERE invitation_id = :i AND step_no = 1").param("i", invitation)
                .query(String.class).single()).isEqualTo("SENT");
        assertThat(attention.retryInviteCount(campaign)).isZero();
        assertThatThrownBy(() -> attention.retryInvite(campaign, invitation, "mẹ")).isInstanceOf(ImportException.class);
        assertThat(fake.messages).isEmpty();
    }

    @Test
    void coLanGuiKhacGanGioDoThiKhongKetLuanDaGui() {
        // Lịch sử chỉ cho biết "có tin tự gửi trong cửa sổ": tin của khách kế bên (hoặc tin trả lời) không được tính cho khách này.
        jdbc.sql("INSERT INTO zalo_msg_log (at, scope, kind, ref_id, outcome) SELECT sent_at + interval '60 seconds', 'REAL', 'WELCOME', 999, 'OK' FROM invitation WHERE id = :i")
                .param("i", invitation).update();
        fake.historyResult = new ZaloGateway.SentHistory(true, null, true, Set.of(invitation));
        var r = history.checkCampaign(campaign, "mẹ");
        assertThat(r.sent()).isZero();
        assertThat(r.unreadable()).isEqualTo(1);
        assertThat(state()).isEqualTo("FAILED");
        assertThat(historyState()).isEqualTo("UNREADABLE");
        assertThat(attention.retryInviteCount(campaign)).isZero(); // cũng không gửi lại
    }

    @Test
    void docDuMaKhongThayThiChoGuiLaiMotLanQuaCongGui() {
        fake.historyResult = new ZaloGateway.SentHistory(true, null, true, Set.of());
        assertThat(history.checkCampaign(campaign, "mẹ").none()).isEqualTo(1);
        assertThat(historyState()).isEqualTo("NONE");
        assertThat(state()).isEqualTo("FAILED");
        assertThat(attention.retryInviteCount(campaign)).isEqualTo(1);
        attention.retryInvite(campaign, invitation, "mẹ");
        assertThatThrownBy(() -> attention.retryInvite(campaign, invitation, "mẹ")).isInstanceOf(ImportException.class); // một lần
        assertThat(fake.messages).isEmpty(); // bấm chưa gửi ngay
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.INVITE_SENT);
        assertThat(fake.messages).singleElement().satisfies(m -> assertThat(m.kind()).isEqualTo(ZaloMessenger.Kind.INVITE));
        assertThat(state()).isEqualTo("SENT");
        assertThat(jdbc.sql("SELECT tin1_retry_at IS NOT NULL FROM invitation WHERE id = :i").param("i", invitation).query(Boolean.class).single()).isTrue();
        clock.advance(Duration.ofSeconds(125));
        sender.step();
        assertThat(fake.messages).hasSize(1); // đúng một lần
    }

    @Test
    void cuaSoDaDocToiThiKetLuanChuaGuiDuLichSuChuaDocHetCuaSoCuHon() {
        fake.historyResult = new ZaloGateway.SentHistory(true, "INCOMPLETE", false, Set.of(), Set.of(invitation));
        var r = history.checkCampaign(campaign, "mẹ");
        assertThat(r.none()).isEqualTo(1);
        assertThat(historyState()).isEqualTo("NONE");
        assertThat(attention.retryInviteCount(campaign)).isEqualTo(1);
    }

    @Test
    void chuaDocToiKhoangGioDoThiKhongKetLuanVaKhongChoGuiLai() {
        fake.historyResult = new ZaloGateway.SentHistory(true, "INCOMPLETE", false, Set.of());
        assertThat(history.checkCampaign(campaign, "mẹ").unreadable()).isEqualTo(1);
        assertThat(historyState()).isEqualTo("UNREADABLE");
        assertThat(attention.retryInviteCount(campaign)).isZero();
        assertThatThrownBy(() -> attention.retryInvite(campaign, invitation, "mẹ")).isInstanceOf(ImportException.class);
    }

    @Test
    void doiChieuLoiKhongDoiGiVaKhongGuiGi() {
        fake.historyResult = ZaloGateway.SentHistory.failed("WINDOW");
        var r = history.checkCampaign(campaign, "mẹ");
        assertThat(r.ok()).isFalse();
        assertThat(r.code()).isEqualTo("WINDOW");
        assertThat(historyState()).isNull();
        assertThat(state()).isEqualTo("FAILED");
    }

    @Test
    void khachDaNhanTinRiengHoacDaKetBanThiKhongDoiChieuHayGuiLai() {
        jdbc.sql("UPDATE invitation SET inbound_at = now() WHERE id = :i").param("i", invitation).update();
        fake.historyResult = new ZaloGateway.SentHistory(true, null, true, Set.of());
        history.checkCampaign(campaign, "mẹ");
        assertThat(fake.historyAsked).isEmpty();
        assertThat(historyState()).isNull();
    }

    @Test
    void tuGuiLaiChiChayKhiBatCongTacVaChiSauKhiDoiChieuThayChuaCoTin() {
        fake.historyResult = new ZaloGateway.SentHistory(true, null, true, Set.of());
        history.tick(); // đối chiếu tự động, công tắc tự gửi lại đang tắt
        assertThat(historyState()).isEqualTo("NONE");
        assertThat(jdbc.sql("SELECT tin1_retry_requested_at IS NULL FROM invitation WHERE id = :i").param("i", invitation).query(Boolean.class).single()).isTrue();
        assertThat(sender.step()).isNotEqualTo(ZaloInviteSender.Step.INVITE_SENT);
        assertThat(fake.messages).isEmpty();
        history.setAutoRetry(true, "mẹ");
        clock.advance(Duration.ofMinutes(25));
        history.tick();
        assertThat(jdbc.sql("SELECT tin1_retry_by FROM invitation WHERE id = :i").param("i", invitation).query(String.class).single()).isEqualTo("tự động");
        clock.advance(Duration.ofSeconds(125));
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.INVITE_SENT);
        assertThat(fake.messages).hasSize(1);
        assertThat(state()).isEqualTo("SENT");
    }

    @Test
    void camBoNoiDaCoTin1ThiKhachCoiLaDaNhanKhongGuiThem() {
        fake.historyResult = new ZaloGateway.SentHistory(true, null, true, Set.of());
        history.checkCampaign(campaign, "mẹ");
        attention.retryInvite(campaign, invitation, "mẹ");
        fake.willReturnMessage(new Sent(Result.PERSON_ERROR, "DUPLICATE", "9777002", 0, true));
        assertThat(sender.step()).isEqualTo(ZaloInviteSender.Step.FAILED_ONE);
        assertThat(state()).isEqualTo("SENT");
        assertThat(jdbc.sql("SELECT zalo_target_uid FROM invitation WHERE id = :i").param("i", invitation).query(String.class).single()).isEqualTo("9777002");
    }
}
