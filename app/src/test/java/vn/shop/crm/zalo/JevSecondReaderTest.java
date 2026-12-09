package vn.shop.crm.zalo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.ai.AiGate;
import vn.shop.crm.ai.AiProperties;
import vn.shop.crm.ai.AiUsage;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionClient.Answers;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.ai.decision.JevProperties;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.inbox.InboundSecondReader;
import vn.shop.crm.inbox.RefusalClassifier;
import vn.shop.crm.inbox.RefusalReviewService;
import vn.shop.crm.inbox.ReplyService;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Jev làm người đọc thứ hai cho tin riêng (D24): chế độ bóng chỉ ghi, chế độ chặt hơn chỉ được làm chặt hơn và không bao giờ gỡ
 * một quyết định chặn của DeepSeek.
 */
@Import(ZaloTestConfig.class)
@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.auto.tick-millis=3600000"})
class JevSecondReaderTest extends AbstractPostgresTest {

    private static final String HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n";

    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired RefusalReviewService reviews;
    @Autowired vn.shop.crm.inbox.ComebackService comebacks;
    @Autowired ReplyService replies;
    @Autowired ZaloInboundStore inbound;
    @Autowired ZaloAutoSettings auto;
    @Autowired AppSettings settings;
    @Autowired AiUsage usage;
    @Autowired FakeZaloGateway fake;

    private final AtomicReference<String> deepseekLabel = new AtomicReference<>("KHAC");
    private final List<String> jevStates = new ArrayList<>();
    private final AtomicReference<double[]> jevOut = new AtomicReference<>(new double[]{0.02, 0.1, 0.01, 0.1}); // stop, human, safety, urgency
    private volatile boolean jevDown;
    private ZaloInboxService svc;

    @BeforeEach
    void setUp() {
        StringBuilder csv = new StringBuilder(HEADER);
        for (int i = 1; i <= 2; i++) {
            csv.append("T").append(i).append(",DH").append(i).append(",05/01/2026 09:00:00,Khach ").append(i)
                    .append(",090000000").append(i).append(",1 Duong A Xa B Cần Thơ,Giao thành công\n");
        }
        long id = imports.createBatch(Carrier.VIETTEL_POST, "t.csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        var view = imports.open(id, null);
        imports.commit(id, new ImportService.Mapping(view.headerRow(), view.suggested()));
        contacts.approveAllCandidates();
        invites.createCampaign("Đợt 1", "Chào {ten}, {cua_hang} tư vấn.", 14, 20);
        fake.reset();
        jevStates.clear();
        jevDown = false;
        deepseekLabel.set("KHAC");
        jevOut.set(new double[]{0.02, 0.1, 0.01, 0.1});
        auto.setMode(ZaloMode.CONFIRM, false, "mẹ");
        for (int n = 1; n <= 2; n++) {
            jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), zalo_target_uid = :u WHERE id = :id")
                    .param("u", uid(n)).param("id", inv(n)).update();
        }
    }

    private ZaloInboxService service(JevProperties.InboxMode mode) {
        AiProperties p = new AiProperties(true, "khoa", "m", "https://api.deepseek.com", 200, 10, 300);
        AiGate gate = new AiGate((system, user, json) -> "{\"intent\":\"" + deepseekLabel.get() + "\",\"confidence\":0.95}", p, usage, Clock.systemUTC());
        JevProperties jp = new JevProperties(true, "khoa", "jev-1.14.0", "https://api.typesafe.ai", 1000, 5, mode.name(), 0.9, 0.9);
        DecisionClient jev = (state, questions) -> {
            if (jevDown) {
                throw new DecisionClient.DecisionUnavailableException("hỏng");
            }
            jevStates.add(state);
            double[] o = jevOut.get();
            Map<String, DecisionClient.Answer> a = new LinkedHashMap<>();
            DecisionClient.Choice c = (DecisionClient.Choice) questions.get(InboundSecondReader.INTENT);
            Map<String, Double> probs = new LinkedHashMap<>();
            c.options().keySet().forEach(k -> probs.put(k, 0.0));
            probs.put("KHAC", 1.0);
            a.put(InboundSecondReader.INTENT, new DecisionClient.ChoiceAnswer("KHAC", 1.0, probs));
            a.put(InboundSecondReader.STOP, new DecisionClient.NoulAnswer(o[0]));
            a.put(InboundSecondReader.HUMAN, new DecisionClient.NoulAnswer(o[1]));
            a.put(InboundSecondReader.SAFETY, new DecisionClient.NoulAnswer(o[2]));
            a.put(InboundSecondReader.URGENCY, new DecisionClient.ScoreAnswer(o[3], 0.5));
            return new Answers(a, "jev-1.14.0");
        };
        InboundSecondReader reader = new InboundSecondReader(new DecisionGate(jev, jp, jdbc, Clock.systemUTC()), jp, jdbc);
        ZaloInboxService s = new ZaloInboxService(new ZaloInboxProperties(true, 0.8, 0.85), fake, fake, auto, settings, new RefusalClassifier(gate), reviews,
                comebacks, replies, inbound);
        s.setSecond(reader);
        return s;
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

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private List<String> replyWork() {
        return jdbc.sql("SELECT state || '|' || coalesce(reason, '') FROM reply_draft ORDER BY id").query(String.class).list();
    }

    private String acted() {
        return jdbc.sql("SELECT acted FROM inbox_second_reading ORDER BY id DESC LIMIT 1").query(String.class).single();
    }

    @Test
    void cheDoBongChiGhiKhongDoiHanhViNgayCaKhiJevThayMuonNgung() {
        jevOut.set(new double[]{0.99, 0.9, 0.99, 2.0});
        svc = service(JevProperties.InboxMode.SHADOW);
        replies.setMode(ReplyService.Mode.DRAFT, false, "mẹ");
        fake.pushInbound(uid(1), "thôi khỏi nhé");
        assertThat(svc.poll()).isEqualTo(1);
        assertThat(status(1)).isEqualTo("SENT"); // DeepSeek không thấy từ chối: giữ nguyên
        assertThat(count("SELECT count(*) FROM refusal_review")).isZero();
        assertThat(replyWork()).doesNotContain("HANDOFF|NGUY_CO_AN_TOAN");
        assertThat(count("SELECT count(*) FROM inbox_second_reading")).isEqualTo(1);
        assertThat(jdbc.sql("SELECT mode || '|' || deepseek_label || '|' || jev_intent || '|' || p_stop || '|' || p_safety || '|' || urgency || '|' || acted || '|' || model || '|' || prompt_version FROM inbox_second_reading")
                .query(String.class).single()).isEqualTo("SHADOW|KHAC|KHAC|0.990|0.990|2.000|NONE|jev-1.14.0|v1");
        assertThat(jevStates).singleElement().asString().contains("thôi khỏi nhé").doesNotContain("Khach 1").doesNotContain("0900000001");
    }

    @Test
    void tatThiKhongGoiJev() {
        svc = service(JevProperties.InboxMode.OFF);
        fake.pushInbound(uid(1), "thôi khỏi nhé");
        svc.poll();
        assertThat(jevStates).isEmpty();
        assertThat(count("SELECT count(*) FROM inbox_second_reading")).isZero();
    }

    @Test
    void chatHonTamDungKhachKhiJevNgheRaMuonNgungMaDeepSeekKhong() {
        jevOut.set(new double[]{0.95, 0.5, 0.0, 1.0});
        svc = service(JevProperties.InboxMode.TIGHTEN);
        fake.pushInbound(uid(1), "thôi khỏi nhé");
        svc.poll();
        assertThat(status(1)).isEqualTo("CANCELLED");
        assertThat(reviews.held()).singleElement().satisfies(r -> {
            assertThat(r.reason()).isEqualTo(RefusalReviewService.Reason.AI_KHONG_CHAC);
            assertThat(r.label()).isEqualTo("JEV_MUON_NGUNG");
        });
        assertThat(contacts.isSuppressed("+84900000001")).isFalse(); // không bao giờ tự ghi từ chối khi chỉ một bên nghe ra
        assertThat(acted()).isEqualTo("HOLD_STOP");
    }

    @Test
    void duoiNguongThiKhongLamGiThem() {
        jevOut.set(new double[]{0.6, 0.5, 0.5, 1.0});
        svc = service(JevProperties.InboxMode.TIGHTEN);
        fake.pushInbound(uid(1), "ưu đãi như nào");
        svc.poll();
        assertThat(status(1)).isEqualTo("SENT");
        assertThat(acted()).isEqualTo("NONE");
    }

    @Test
    void jevKhongBaoGioGoQuyetDinhChanCuaDeepSeek() {
        deepseekLabel.set("TU_CHOI");
        jevOut.set(new double[]{0.0, 0.0, 0.0, 0.0}); // Jev nói "không từ chối, không gấp"
        svc = service(JevProperties.InboxMode.TIGHTEN);
        fake.pushInbound(uid(1), "đừng nhắn nữa");
        svc.poll();
        assertThat(contacts.isSuppressed("+84900000001")).isTrue(); // vẫn ghi từ chối như khi không có Jev
        assertThat(status(1)).isNotEqualTo("SENT");
    }

    @Test
    void nguyCoAnToanChuyenNguoiThatKhongDeTroLyTraLoi() {
        jevOut.set(new double[]{0.0, 0.8, 0.97, 2.0});
        svc = service(JevProperties.InboxMode.TIGHTEN);
        replies.setMode(ReplyService.Mode.DRAFT, false, "mẹ");
        fake.pushInbound(uid(1), "pin nóng và phồng lên rồi");
        svc.poll();
        assertThat(replyWork()).containsExactly("HANDOFF|NGUY_CO_AN_TOAN");
        assertThat(status(1)).isEqualTo("SENT"); // lời mời không bị hủy: chỉ báo người thật
        assertThat(acted()).isEqualTo("HANDOFF_SAFETY");
    }

    @Test
    void khachDaVaoNhomMuonNgungThiChuyenNguoiThat() {
        jdbc.sql("UPDATE invitation SET status = 'JOINED' WHERE id = :id").param("id", inv(1)).update();
        replies.setMode(ReplyService.Mode.DRAFT, false, "mẹ");
        jevOut.set(new double[]{0.96, 0.9, 0.0, 1.0});
        svc = service(JevProperties.InboxMode.TIGHTEN);
        fake.pushInbound(uid(1), "đừng nhắn tôi nữa");
        svc.poll();
        assertThat(replyWork()).containsExactly("HANDOFF|KHACH_TU_CHOI");
        assertThat(acted()).isEqualTo("HANDOFF_STOP");
    }

    @Test
    void jevHongHoacHetTranThiHeThongChayYNhuKhongCoJev() {
        jevDown = true;
        svc = service(JevProperties.InboxMode.TIGHTEN);
        fake.pushInbound(uid(1), "thôi khỏi nhé");
        assertThat(svc.poll()).isEqualTo(1);
        assertThat(status(1)).isEqualTo("SENT");
        assertThat(count("SELECT count(*) FROM inbox_second_reading")).isZero();
        assertThat(count("SELECT count(*) FROM zalo_inbound_task WHERE state = 'DONE'")).isEqualTo(1);
    }

    @Test
    void xuLyLaiCungMotTinKhongGoiJevThemLan() {
        svc = service(JevProperties.InboxMode.SHADOW);
        fake.pushInbound(uid(1), "ưu đãi như nào");
        svc.poll();
        long messageId = jdbc.sql("SELECT message_id FROM inbox_second_reading").query(Long.class).single();
        InboundSecondReader again = new InboundSecondReader(new DecisionGate((s, q) -> {
            throw new AssertionError("không được gọi lại");
        }, new JevProperties(true, "k", "jev-1.14.0", "", 10, 5, "SHADOW", 0.9, 0.9), jdbc, Clock.systemUTC()),
                new JevProperties(true, "k", "jev-1.14.0", "", 10, 5, "SHADOW", 0.9, 0.9), jdbc);
        assertThat(again.observe(messageId, "ACTIVE", "ưu đãi như nào", new RefusalClassifier.Verdict(RefusalClassifier.Outcome.OK, RefusalClassifier.Label.KHAC, 0.9)))
                .isPresent();
        assertThat(jevStates).hasSize(1);
        assertThat(count("SELECT count(*) FROM inbox_second_reading")).isEqualTo(1);
    }
}
