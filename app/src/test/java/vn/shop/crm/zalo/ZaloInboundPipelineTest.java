package vn.shop.crm.zalo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.ai.AiGate;
import vn.shop.crm.ai.AiProperties;
import vn.shop.crm.ai.AiUsage;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.inbox.RefusalClassifier;
import vn.shop.crm.inbox.RefusalReviewService;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ba làn, bước 3 (ADR-0003 mục 3 và 4): tin khách nhắn tới được lưu trước, xử lý sau. Lỗi được giả lập bằng trigger trong cơ sở dữ liệu
 * (gỡ sau mỗi bài vì TRUNCATE không gỡ trigger).
 */
@Import(ZaloTestConfig.class)
@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.auto.tick-millis=3600000"})
class ZaloInboundPipelineTest extends AbstractPostgresTest {

    private static final String HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n";
    private static final Instant AT = Instant.parse("2026-11-22T03:00:00Z");

    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired RefusalReviewService reviews;
    @Autowired vn.shop.crm.inbox.ComebackService comebacks;
    @Autowired vn.shop.crm.inbox.ReplyService replies;
    @Autowired ZaloInboundStore inbound;
    @Autowired ZaloMessageJournal journal;
    @Autowired ZaloAutoSettings auto;
    @Autowired AppSettings settings;
    @Autowired AiUsage usage;
    @Autowired FakeZaloGateway fake;

    private final List<String> aiPrompts = new ArrayList<>();
    private ZaloInboxService svc;

    @BeforeEach
    void setUp() {
        StringBuilder csv = new StringBuilder(HEADER);
        for (int i = 1; i <= 3; i++) {
            csv.append("T").append(i).append(",DH").append(i).append(",05/01/2026 09:00:00,Khach ").append(i)
                    .append(",090000000").append(i).append(",1 Duong A Xa B Cần Thơ,Giao thành công\n");
        }
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        contacts.approveAllCandidates();
        invites.createCampaign("Đợt 1", "Chào {ten}, {cua_hang} tư vấn.", 14, 20);
        fake.reset();
        aiPrompts.clear();
        AiProperties p = new AiProperties(true, "khoa", "m", "https://api.deepseek.com", 200, 10, 300);
        AiGate gate = new AiGate((system, user, json) -> {
            aiPrompts.add(user);
            return "{\"intent\":\"TU_CHOI\",\"confidence\":0.95}";
        }, p, usage, Clock.systemUTC());
        svc = new ZaloInboxService(new ZaloInboxProperties(true, 0.8, 0.85), fake, fake, auto, settings, new RefusalClassifier(gate), reviews,
                comebacks, replies, inbound);
        auto.setMode(ZaloMode.CONFIRM, false, "mẹ");
        for (int n = 1; n <= 3; n++) {
            jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), zalo_target_uid = :u WHERE id = :id")
                    .param("u", uid(n)).param("id", inv(n)).update();
        }
    }

    @AfterEach
    void goLoiGia() {
        jdbc.sql("DROP TRIGGER IF EXISTS test_loi_gia ON refusal_review").update();
        jdbc.sql("DROP TRIGGER IF EXISTS test_loi_gia ON zalo_inbound_task").update();
    }

    private void loiGia(String table, String when) {
        jdbc.sql("CREATE OR REPLACE FUNCTION test_loi_gia() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''loi gia''; END'").update();
        jdbc.sql("CREATE TRIGGER test_loi_gia BEFORE INSERT ON " + table + " FOR EACH ROW WHEN (" + when + ") EXECUTE FUNCTION test_loi_gia()").update();
    }

    private static String uid(int n) {
        return "6000000" + n;
    }

    private long cust(int n) {
        return jdbc.sql("SELECT id FROM customer WHERE phone = :p").param("p", "+8490000000" + n).query(Long.class).single();
    }

    private long inv(int n) {
        return jdbc.sql("SELECT id FROM invitation WHERE customer_id = :c").param("c", cust(n)).query(Long.class).single();
    }

    private String status(int n) {
        return jdbc.sql("SELECT status FROM invitation WHERE id = :id").param("id", inv(n)).query(String.class).single();
    }

    private boolean suppressed(int n) {
        return contacts.isSuppressed("+8490000000" + n);
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private List<String> tasks() {
        return jdbc.sql("SELECT state || ':' || attempts FROM zalo_inbound_task ORDER BY message_id").query(String.class).list();
    }

    private void denHan() {
        jdbc.sql("UPDATE zalo_inbound_task SET next_attempt_at = now() WHERE state = 'PENDING'").update();
    }

    @Test
    void tinDuocLuuKemTrangThaiRoiMoiXuLy() {
        fake.pushInbound(uid(1), "đừng nhắn nữa");
        assertThat(svc.poll()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM zalo_message WHERE direction = 'IN'")).isEqualTo(1);
        assertThat(tasks()).containsExactly("DONE:1");
        assertThat(suppressed(1)).isTrue();
    }

    @Test
    void tinXuLyLoiKhongChanKhachKhacVaDuocHenThuLai() {
        loiGia("refusal_review", "NEW.state = 'AUTO_RECORDED' AND NEW.invitation_id = " + inv(1));
        fake.pushInbound(uid(1), "đừng nhắn nữa");
        fake.pushInbound(uid(2), "đừng nhắn nữa");
        assertThat(svc.poll()).isEqualTo(2);
        assertThat(suppressed(2)).isTrue();
        assertThat(suppressed(1)).isFalse(); // giao dịch hỏng được hoàn lại trọn vẹn
        assertThat(tasks()).containsExactly("PENDING:1", "DONE:1");
        assertThat(count("SELECT count(*) FROM zalo_inbound_task WHERE state = 'PENDING' AND next_attempt_at > now() + interval '30 seconds'"))
                .isEqualTo(1);
        svc.poll(); // chưa tới hạn: không thử lại ngay
        assertThat(aiPrompts).hasSize(2);
    }

    @Test
    void tinSauCuaCungKhachChoTinTruocXuLyXong() {
        loiGia("refusal_review", "NEW.state = 'AUTO_RECORDED'");
        fake.pushInbound(uid(1), "đừng nhắn nữa");
        svc.poll();
        fake.pushInbound(uid(1), "nghe chưa");
        assertThat(svc.poll()).isEqualTo(1); // vẫn được lưu ngay
        assertThat(tasks()).containsExactly("PENDING:1", "PENDING:0");
        assertThat(aiPrompts).hasSize(1);
    }

    @Test
    void loiQuaNamLanThiBoVaTamDungKhachChoNguoiXem() {
        loiGia("refusal_review", "NEW.state = 'AUTO_RECORDED'");
        fake.pushInbound(uid(1), "đừng nhắn nữa");
        svc.poll();
        for (int i = 1; i < ZaloInboundStore.MAX_ATTEMPTS; i++) {
            denHan();
            svc.poll();
        }
        assertThat(tasks()).containsExactly("FAILED:5");
        assertThat(status(1)).isEqualTo("CANCELLED");
        assertThat(reviews.held()).singleElement().satisfies(r -> assertThat(r.reason()).isEqualTo(RefusalReviewService.Reason.AI_LOI));
        assertThat(suppressed(1)).isFalse(); // không bao giờ tự ghi từ chối khi không chắc
        denHan();
        svc.poll();
        assertThat(aiPrompts).hasSize(5);
    }

    @Test
    void tinDaThuDuSoLanMaConDangChoThiBoKhongXuLyNua() {
        loiGia("refusal_review", "NEW.state = 'AUTO_RECORDED'");
        fake.pushInbound(uid(1), "đừng nhắn nữa");
        svc.poll();
        jdbc.sql("UPDATE zalo_inbound_task SET attempts = :a").param("a", ZaloInboundStore.MAX_ATTEMPTS).update();
        denHan();
        svc.poll(); // như khi các lần trước sập giữa chừng
        assertThat(tasks()).containsExactly("FAILED:5");
        assertThat(aiPrompts).hasSize(1);
        assertThat(status(1)).isEqualTo("CANCELLED");
    }

    @Test
    void luuHongThiGiuConTroVaKeoLaiTinDoNhipSau() {
        loiGia("zalo_inbound_task", "NEW.invitation_id = " + inv(2));
        fake.pushInbound(uid(1), "đừng nhắn nữa");
        fake.pushInbound(uid(2), "đừng nhắn nữa");
        fake.pushInbound(uid(3), "đừng nhắn nữa");
        assertThat(svc.poll()).isEqualTo(1); // dừng ở tin lưu hỏng, không nhảy qua
        assertThat(settings.get(ZaloInboxService.CURSOR)).hasValue("1");
        assertThat(count("SELECT count(*) FROM zalo_message")).isEqualTo(1); // không có tin lưu dở
        assertThat(count("SELECT count(*) FROM invitation WHERE inbound_at IS NOT NULL")).isEqualTo(1);
        assertThat(aiPrompts).hasSize(1);

        goLoiGia();
        assertThat(svc.poll()).isEqualTo(2);
        assertThat(settings.get(ZaloInboxService.CURSOR)).hasValue("3");
        assertThat(tasks()).containsExactly("DONE:1", "DONE:1", "DONE:1");
        assertThat(suppressed(2)).isTrue();
        assertThat(suppressed(3)).isTrue();
    }

    @Test
    void tinDaCoTrongLichSuTuTruocVanDuocTaoViecXuLy() {
        journal.in(cust(1), "đừng nhắn nữa", AT, 1);
        fake.pushInbound(uid(1), "đừng nhắn nữa");
        svc.poll();
        assertThat(count("SELECT count(*) FROM zalo_message")).isEqualTo(1);
        assertThat(tasks()).containsExactly("DONE:1");
        assertThat(suppressed(1)).isTrue();
    }

    @Test
    void nguoiLaKhongDuocLuu() {
        fake.pushInbound("99999999", "alo");
        assertThat(svc.poll()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM zalo_message")).isZero();
        assertThat(tasks()).isEmpty();
        assertThat(aiPrompts).isEmpty();
    }

    @Test
    void khachDaVaoNhomKhiHaiPhanDeuTatThiChiLuuLichSu() {
        jdbc.sql("UPDATE invitation SET status = 'JOINED' WHERE id = :id").param("id", inv(1)).update();
        fake.pushInbound(uid(1), "cảm ơn shop");
        assertThat(svc.poll()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM zalo_message")).isEqualTo(1);
        assertThat(tasks()).containsExactly("DONE:0");
        assertThat(aiPrompts).isEmpty();
    }

    @Test
    void taiKhoanNayKhongLayTinCuaTaiKhoanKhac() {
        assertThat(inbound.keep(cust(1), inv(1), ZaloInboundStore.RouteKind.ACTIVE, new ZaloInboxReader.Inbound(1, uid(1), "alo", AT), () -> {
        })).isTrue();
        assertThat(ZaloAccountContext.call(2, inbound::due)).isEmpty();
        assertThat(inbound.due()).hasValueSatisfying(t -> assertThat(t.uid()).isEqualTo(uid(1)));
    }

    // ---------- tin không phải chữ (ảnh, nhãn dán...) ----------

    private static final String STICKER = ZaloInboxReader.Media.NHAN_DAN.text();

    private List<String> replyWork() {
        return jdbc.sql("SELECT state || '|' || coalesce(reason, '') || '|' || inbound_text FROM reply_draft ORDER BY id").query(String.class).list();
    }

    private void choDraft(int n, String state, String text) {
        jdbc.sql("""
                        INSERT INTO reply_draft (account_id, customer_id, invitation_id, zalo_uid, state, inbound_text, reply_text, inbound_at)
                        VALUES (:a, :c, :i, :u, :s, :t, 'câu chờ', now())""")
                .param("a", ZaloAccountContext.current()).param("c", cust(n)).param("i", inv(n)).param("u", uid(n)).param("s", state)
                .param("t", text).update();
    }

    @Test
    void khachDuocMoiGuiNhanDanThiChuyenNguoiThatKhongGoiAiKhongHuyLoiMoi() {
        replies.setMode(vn.shop.crm.inbox.ReplyService.Mode.DRAFT, false, "mẹ");
        fake.pushInbound(uid(1), STICKER);
        assertThat(svc.poll()).isEqualTo(1);
        assertThat(aiPrompts).isEmpty();
        assertThat(replyWork()).containsExactly("HANDOFF|KHACH_GUI_TEP|" + STICKER);
        assertThat(status(1)).isEqualTo("SENT");
        assertThat(suppressed(1)).isFalse();
        assertThat(count("SELECT count(*) FROM invitation WHERE inbound_at IS NOT NULL")).isEqualTo(1); // tin nhắc dừng
        assertThat(tasks()).containsExactly("DONE:1");

        fake.pushInbound(uid(1), ZaloInboxReader.Media.ANH.text());
        svc.poll();
        assertThat(replyWork()).containsExactly("HANDOFF|KHACH_GUI_TEP|" + STICKER + " | [Khách gửi ảnh]");
    }

    @Test
    void anhDenKhiConCauChoGuiThiGopThanhMotViecChoNguoiThat() {
        replies.setMode(vn.shop.crm.inbox.ReplyService.Mode.DRAFT, false, "mẹ");
        choDraft(1, "READY", "ưu đãi gì em");
        fake.pushInbound(uid(1), STICKER);
        svc.poll();
        assertThat(replyWork()).containsExactly("SUPERSEDED||ưu đãi gì em", "HANDOFF|KHACH_GUI_TEP|ưu đãi gì em | " + STICKER);
    }

    @Test
    void troLyTatThiNhanDanChiDuocLuuLichSu() {
        fake.pushInbound(uid(1), STICKER);
        svc.poll();
        assertThat(aiPrompts).isEmpty();
        assertThat(replyWork()).isEmpty();
        assertThat(count("SELECT count(*) FROM zalo_message WHERE direction = 'IN'")).isEqualTo(1);
        assertThat(status(1)).isEqualTo("SENT");
    }

    @Test
    void nguoiLaGuiAnhKhongDuocLuu() {
        fake.pushInbound("69999999", ZaloInboxReader.Media.ANH.text());
        svc.poll();
        assertThat(count("SELECT count(*) FROM zalo_message")).isZero();
        assertThat(count("SELECT count(*) FROM reply_draft")).isZero();
    }

    @Test
    void tinDenGhiTenZaloMoiNhatVaTinKhongKemTenThiGiuTenCu() {
        svc.setNames(new ZaloNameBook(jdbc));
        fake.pushInbound(uid(1), "alo", "Bố Bin");
        fake.pushInbound(uid(1), "alo nữa", null);
        fake.pushInbound("7999", "người lạ", "Người Lạ");
        svc.poll();
        assertThat(tenZalo(1)).isEqualTo("Bố Bin");
        fake.pushInbound(uid(2), "alo", "Lan");
        fake.pushInbound(uid(2), "đổi tên rồi", "Lan Áo Mát");
        svc.poll();
        assertThat(tenZalo(2)).isEqualTo("Lan Áo Mát");
        assertThat(count("SELECT count(*) FROM customer WHERE zalo_name IS NOT NULL")).isEqualTo(2);
        assertThat(aiPrompts).isNotEmpty().noneMatch(p -> p.contains("Bố Bin") || p.contains("Lan Áo Mát"));
    }

    private String tenZalo(int n) {
        return jdbc.sql("SELECT zalo_name FROM customer WHERE id = :id").param("id", cust(n)).query(String.class).single();
    }
}
