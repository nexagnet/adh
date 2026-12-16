package vn.shop.crm.zalo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import vn.shop.crm.AbstractPostgresTest;
import vn.shop.crm.ai.AiClient;
import vn.shop.crm.ai.AiGate;
import vn.shop.crm.ai.AiProperties;
import vn.shop.crm.ai.AiUsage;
import vn.shop.crm.ai.decision.DecisionClient;
import vn.shop.crm.ai.decision.DecisionGate;
import vn.shop.crm.ai.decision.JevProperties;
import vn.shop.crm.inbox.ApprovedReplies;
import java.util.LinkedHashMap;
import java.util.Map;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.imports.ImportService;
import vn.shop.crm.inbox.ComebackService;
import vn.shop.crm.inbox.RefusalClassifier;
import vn.shop.crm.inbox.RefusalReviewService;
import vn.shop.crm.inbox.ReplyAssistant;
import vn.shop.crm.inbox.ReplyContext;
import vn.shop.crm.inbox.ReplyInfo;
import vn.shop.crm.inbox.ReplyService;
import vn.shop.crm.inbox.ReplyService.Mode;
import vn.shop.crm.invite.InviteService;
import vn.shop.crm.shipping.Carrier;
import vn.shop.crm.zalo.ZaloMessenger.Kind;
import vn.shop.crm.zalo.ZaloMessenger.Result;
import vn.shop.crm.zalo.ZaloMessenger.Sent;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Trợ lý AI tự soạn câu trả lời cho khách tự nhắn tới (D20, chủ dự án chốt 23/11/2026): phạm vi hẹp (mời vào nhóm, ưu đãi), mọi thứ khác chuyển người
 * thật; câu soạn chỉ từ bảng thông tin và phải qua bộ kiểm cứng; ba nấc, mặc định tắt; chỉ gửi qua đường chung; khách từng từ chối không bao giờ được trả lời.
 */
@Import(ZaloTestConfig.class)
@TestPropertySource(properties = {
        "app.zalo.auto.enabled=true",
        "app.zalo.auto.bridge-key=test",
        "app.zalo.auto.initial-delay-millis=3600000",
        "app.zalo.auto.tick-millis=3600000"})
class ApprovedRepliesTest extends AbstractPostgresTest {

    private static final String HEADER =
            "Mã vận đơn,Mã đơn hàng,Ngày tạo,Tên người nhận,SĐT người nhận,Địa chỉ người nhận,Trạng thái\n";
    private static final String GOOD = "Dạ anh/chị vào nhóm mua trực tiếp sẽ được giảm 10% so với giá trên TikTok và miễn phí ship ạ.";

    @Autowired ImportService imports;
    @Autowired ContactService contacts;
    @Autowired InviteService invites;
    @Autowired RefusalReviewService reviews;
    @Autowired ComebackService comebacks;
    @Autowired ZaloInboundStore inbound;
    @Autowired ZaloMessageService messages;
    @Autowired ZaloAutoSettings auto;
    @Autowired AppSettings settings;
    @Autowired AiUsage usage;
    @Autowired ReplyInfo info;
    @Autowired ReplyContext profile;
    @Autowired vn.shop.crm.invite.GroupService groups;
    @Autowired FakeZaloGateway fake;
    @Autowired ZaloTestClock clock;
    @Autowired vn.shop.crm.invite.InviteService invitesSvc;

    final AtomicReference<String> label = new AtomicReference<>();
    final AtomicReference<String> scope = new AtomicReference<>();
    final AtomicReference<String> compose = new AtomicReference<>();
    final List<String> prompts = new ArrayList<>();
    final List<String> systems = new ArrayList<>();
    ReplyService replies;
    ZaloReplySender sender;
    ZaloInboxService svc;
    ZaloHeartQueue hearts;
    AiGate gate;
    boolean aiDown;
    ApprovedReplies approved;
    final AtomicReference<String> jevChoice = new AtomicReference<>();
    final AtomicReference<Double> jevP = new AtomicReference<>(0.97);
    final List<String> jevStates = new ArrayList<>();
    boolean jevDown;
    long idA;
    long idB;
    long idC;

    @BeforeEach
    void setUp() {
        // Từ 16/12/2026 bảng thông tin mặc định không còn con số "10%". Test ghi con số vào bảng như chủ shop tự điền,
        // để vẫn kiểm luật "AI chỉ được nói con số có trong bảng".
        settings.set("reply.info.offer", "Khách mua trực tiếp qua nhóm Zalo được giảm 10% so với giá bán trên TikTok và được miễn phí ship.", "test");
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
        prompts.clear();
        systems.clear();
        aiDown = false;
        clock.set(LocalDateTime.of(2026, 11, 22, 10, 0));
        settings.set("zalo.msg.enabled", "false", "test");
        settings.set("zalo.msg.daily", "10", "test");
        settings.set("zalo.msg.gap_seconds", "120", "test");
        settings.set("campaigns.paused", "false", "test");
        settings.set(ReplyService.MODE_KEY, "OFF", "test");
        auto.reopen("test");
        auto.setMode(ZaloMode.CONFIRM, false, "mẹ");
        AiProperties p = new AiProperties(true, "khoa", "m", "https://api.deepseek.com", 1000, 10, 300);
        AiClient client = (system, user, json) -> {
            systems.add(system);
            prompts.add(user);
            if (aiDown) {
                throw new AiClient.AiUnavailableException("down");
            }
            if (system.startsWith("Bạn chỉ làm một việc: xem MỘT tin")) {
                return scope.get();
            }
            if (system.startsWith("Bạn là TRỢ LÝ AI")) {
                return compose.get();
            }
            return label.get();
        };
        gate = new AiGate(client, p, usage, Clock.systemUTC());
        replies = new ReplyService(jdbc, settings, new ReplyAssistant(gate, info), info, invites, contacts, profile);
        DecisionClient jev = (state, questions) -> {
            jevStates.add(state);
            if (jevDown) {
                throw new DecisionClient.DecisionUnavailableException("hỏng");
            }
            DecisionClient.Choice c = (DecisionClient.Choice) questions.get("chon_cau");
            String pick = jevChoice.get().equals("KHONG_KHOP") ? "KHONG_KHOP" : jevChoice.get();
            Map<String, Double> probs = new LinkedHashMap<>();
            double pr = jevP.get();
            for (String k : c.options().keySet()) {
                probs.put(k, k.equals(pick) ? pr : (1 - pr) / Math.max(1, c.options().size() - 1));
            }
            return new DecisionClient.Answers(Map.of("chon_cau", new DecisionClient.ChoiceAnswer(pick, pr, probs)), "jev-1.14.0");
        };
        JevProperties jp = new JevProperties(true, "khoa", "jev-1.14.0", "https://api.typesafe.ai", 1000, 5, "OFF", 0.9, 0.9);
        approved = new ApprovedReplies(jdbc, settings, info, invites, new DecisionGate(jev, jp, jdbc, Clock.systemUTC()));
        replies.setApproved(approved);
        jevStates.clear();
        jevDown = false;
        jevP.set(0.97);
        settings.set(ApprovedReplies.MODE_KEY, "OFF", "test");
        idA = approved.save(null, "Nhóm là gì", "Khách hỏi nhóm Zalo khách hàng là gì và để làm gì.", "Dạ đây là nhóm Zalo khách hàng của shop ạ.", "t");
        idB = approved.save(null, "Ưu đãi", "Khách hỏi chung về ưu đãi, giảm giá, miễn ship khi vào nhóm.", GOOD, "t");
        idC = approved.save(null, "Cách vào nhóm", "Khách hỏi làm sao để vào nhóm, cần làm gì.", "Dạ bác bấm Chấp nhận lời mời kết bạn, em thêm bác vào nhóm liền ạ.", "t");
        sender = new ZaloReplySender(replies, messages, settings);
        svc = new ZaloInboxService(new ZaloInboxProperties(true, 0.8, 0.85), fake, fake, auto, settings, new RefusalClassifier(gate), reviews,
                comebacks, replies, inbound);
        hearts = new ZaloHeartQueue(inbound, new ZaloReactionSender(replies, messages, auto, settings, fake, jdbc, clock));
        label.set(aiLabel("CAU_HOI", 0.95));
        scope.set(aiScope("TRONG", 0.95));
        compose.set(aiReply(GOOD));
        // khách 1 đã nhận Tin 1 và đang trong luồng mời (SENT)
        jdbc.sql("UPDATE invitation SET status = 'SENT', sent_at = now(), zalo_target_uid = '60000001' WHERE customer_id = :c")
                .param("c", cust(1)).update();
    }

    private long cust(int n) {
        return jdbc.sql("SELECT id FROM customer WHERE phone = :p").param("p", "+8490000000" + n).query(Long.class).single();
    }

    private static String aiLabel(String intent, double conf) {
        return "{\"intent\":\"" + intent + "\",\"confidence\":" + conf + "}";
    }

    private static String aiScope(String s, double conf) {
        return "{\"scope\":\"" + s + "\",\"confidence\":" + conf + "}";
    }

    private static String aiReply(String r) {
        return "{\"reply\":\"" + r + "\"}";
    }

    private String one(String col) {
        return jdbc.sql("SELECT " + col + " FROM reply_draft ORDER BY id DESC LIMIT 1").query(String.class).optional().orElse(null);
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    private void says(String text) {
        fake.pushInbound("60000001", text);
        svc.poll();
    }

    private void activateAll() {
        approved.setActive(idA, true, "t");
        approved.setActive(idB, true, "t");
        approved.setActive(idC, true, "t");
    }

    private void on() {
        activateAll();
        replies.setMode(Mode.DRAFT, false, "mẹ");
        approved.setMode(ApprovedReplies.PickMode.SHADOW, false, "t");
        approved.setMode(ApprovedReplies.PickMode.ON, true, "t");
    }

    @Test
    void cauMoiLuonTatVaSuaChuThiTat() {
        assertThat(approved.activeItems()).isEmpty();
        activateAll();
        assertThat(approved.activeItems()).hasSize(3);
        approved.save(idA, "Nhóm là gì", "Khách hỏi nhóm Zalo khách hàng là gì và để làm gì.", "Dạ đây là nhóm Zalo của shop ạ, vào nhóm không mất phí ạ.", "t");
        assertThat(approved.activeItems()).hasSize(2); // đổi chữ: phải đọc lại rồi bật
        approved.save(idB, "Ưu đãi", "Khách hỏi chung về ưu đãi, giảm giá, miễn ship khi vào nhóm.", GOOD, "t");
        assertThat(approved.activeItems()).hasSize(2); // không đổi chữ thì giữ nguyên
    }

    @Test
    void cauSaiKhongLuuDuoc() {
        assertThatThrownBy(() -> approved.save(null, "A", "Khách hỏi gì đó rất dài dài", "Chào {ten} ạ", "t")).isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> approved.save(null, "A", "Khách hỏi gì đó rất dài dài", "Gọi 0912345678 nhé ạ", "t")).isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> approved.save(null, "A", "Khách hỏi gì đó rất dài dài", "Vào link https://abc.vn nhé ạ", "t")).isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> approved.save(null, "A", "Khách hỏi gì đó rất dài dài", "Dạ giảm 35% ạ", "t")).isInstanceOf(ImportException.class);
        assertThatThrownBy(() -> approved.save(null, "A", "ngắn", "Dạ vâng ạ", "t")).isInstanceOf(ImportException.class);
    }

    @Test
    void cauMauDeuQuaKiemTraVaTatSan() {
        jdbc.sql("DELETE FROM approved_reply").update();
        assertThat(approved.addStarters("t")).isEqualTo(10);
        assertThat(approved.addStarters("t")).isZero();
        assertThat(approved.items().stream().filter(ApprovedReplies.Item::active)).isEmpty();
        // mọi câu mẫu phải qua bộ kiểm tra với bảng thông tin mặc định (bật được từng câu)
        for (ApprovedReplies.Item it : approved.items()) {
            approved.setActive(it.id(), true, "t");
        }
        assertThat(approved.activeItems()).hasSize(10);
    }

    @Test
    void khongBatOnKhiChuaChayBongHoacThieuCauHoacChuaTick() {
        assertThatThrownBy(() -> approved.setMode(ApprovedReplies.PickMode.ON, true, "t")).isInstanceOf(ImportException.class); // chưa chạy bóng
        approved.setMode(ApprovedReplies.PickMode.SHADOW, false, "t");
        assertThatThrownBy(() -> approved.setMode(ApprovedReplies.PickMode.ON, true, "t")).isInstanceOf(ImportException.class); // chưa đủ câu bật
        activateAll();
        assertThatThrownBy(() -> approved.setMode(ApprovedReplies.PickMode.ON, false, "t")).isInstanceOf(ImportException.class); // chưa tick
        approved.setMode(ApprovedReplies.PickMode.ON, true, "t");
        assertThat(approved.mode()).isEqualTo(ApprovedReplies.PickMode.ON);
    }

    @Test
    void tatThiKhongGoiJevVaAiVanVietNhuCu() {
        replies.setMode(Mode.DRAFT, false, "mẹ");
        activateAll();
        jevChoice.set("C" + idB);
        says("Vào nhóm có ưu đãi gì không?");
        assertThat(jevStates).isEmpty();
        assertThat(one("reply_source")).isEqualTo("COMPOSE");
        assertThat(one("pick_outcome")).isNull();
    }

    @Test
    void chayBongGhiLuaChonCuaJevNhungKhachNhanCauAiViet() {
        replies.setMode(Mode.DRAFT, false, "mẹ");
        activateAll();
        approved.setMode(ApprovedReplies.PickMode.SHADOW, false, "t");
        jevChoice.set("C" + idB);
        says("Vào nhóm có ưu đãi gì không?");
        assertThat(one("state")).isEqualTo("DRAFT");
        assertThat(one("reply_source")).isEqualTo("COMPOSE");
        assertThat(one("reply_text")).contains("giảm 10%");
        assertThat(one("pick_outcome")).isEqualTo("PICKED");
        assertThat(one("pick_reply_id")).isEqualTo(String.valueOf(idB));
        assertThat(one("pick_probability")).isEqualTo("0.970");
        assertThat(approved.pickCounts().get("PICKED")).isEqualTo(1);
        assertThat(approved.comparison(5)).singleElement().satisfies(c -> assertThat(c.pickedLabel()).isEqualTo("Ưu đãi"));
    }

    @Test
    void chayBongKhiJevHongKhongLamHongViecTraLoi() {
        replies.setMode(Mode.DRAFT, false, "mẹ");
        activateAll();
        approved.setMode(ApprovedReplies.PickMode.SHADOW, false, "t");
        jevDown = true;
        says("Vào nhóm có ưu đãi gì không?");
        assertThat(one("state")).isEqualTo("DRAFT");
        assertThat(one("pick_outcome")).isEqualTo("UNAVAILABLE");
    }

    @Test
    void nacBatChiGuiCauDaDuyetVaKhongNhoAiVietHayGuiHoSo() {
        on();
        activateAll();
        jevChoice.set("C" + idB);
        int composeCalls = (int) systems.stream().filter(s -> s.startsWith("Bạn là TRỢ LÝ AI")).count();
        says("Vào nhóm có ưu đãi gì không?");
        assertThat(one("state")).isEqualTo("DRAFT");
        assertThat(one("reply_source")).isEqualTo("APPROVED");
        assertThat(one("reply_text")).startsWith(GOOD);
        assertThat(one("context_fields")).isNull();
        assertThat(systems.stream().filter(s -> s.startsWith("Bạn là TRỢ LÝ AI")).count()).isEqualTo(composeCalls); // không gọi bước viết
        assertThat(jevStates).hasSize(1);
        assertThat(jevStates.get(0)).contains("Vào nhóm có ưu đãi gì không?").doesNotContain("Khach 1").doesNotContain("0900000001").doesNotContain("60000001");
    }

    @Test
    void khongCauNaoKhopHoacJevPhanVanThiChuyenNguoiThat() {
        on();
        activateAll();
        jevChoice.set("KHONG_KHOP");
        says("Pin này giá bao nhiêu vậy shop?");
        assertThat(one("state")).isEqualTo("HANDOFF");
        assertThat(one("reason")).isEqualTo("KHONG_CO_CAU_DA_DUYET");
        assertThat(one("pick_outcome")).isEqualTo("NO_MATCH");
        jdbc.sql("DELETE FROM reply_draft").update();
        jevChoice.set("C" + idB);
        jevP.set(0.6);
        says("Ưu đãi sao ạ?");
        assertThat(one("state")).isEqualTo("HANDOFF");
        assertThat(one("pick_outcome")).isEqualTo("UNSURE");
    }

    @Test
    void jevHongOnacBatThiChuyenNguoiThatKhongTuVietBu() {
        on();
        activateAll();
        jevDown = true;
        says("Vào nhóm có ưu đãi gì không?");
        assertThat(one("state")).isEqualTo("HANDOFF");
        assertThat(one("reason")).isEqualTo("AI_LOI");
        assertThat(one("reply_text")).isNull();
    }

    @Test
    void ngoaiPhamViVanChuyenNguoiThatKhongHoiJev() {
        on();
        activateAll();
        scope.set(aiScope("NGOAI", 0.95));
        says("Pin bị chai rồi bảo hành sao?");
        assertThat(one("state")).isEqualTo("HANDOFF");
        assertThat(jevStates).isEmpty();
    }

    @Test
    void cauDaDuyetKhongConQuaKiemTraKhiBangThongTinDoiThiBiChan() {
        on();
        activateAll();
        // đổi bảng thông tin để "10%" không còn hợp lệ rồi Jev chọn câu có số đó
        Map<String, String> changed = new LinkedHashMap<>();
        for (var r : info.rows()) {
            changed.put(r.field().key(), r.value().replace("10%", "một phần"));
        }
        info.save(changed, "t");
        jevChoice.set("C" + idB);
        says("Vào nhóm có ưu đãi gì không?");
        assertThat(one("state")).isEqualTo("HANDOFF");
    }
}
