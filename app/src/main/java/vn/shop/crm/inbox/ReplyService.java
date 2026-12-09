package vn.shop.crm.inbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.zalo.ZaloInboundGate;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.zalo.ZaloAccountContext;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.inbox.RefusalClassifier.Label;
import vn.shop.crm.inbox.RefusalClassifier.Verdict;
import vn.shop.crm.invite.InviteService;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Trợ lý AI tự soạn câu trả lời cho khách TỰ nhắn tới (D20, chủ dự án chốt 23/11/2026, docs/THIET-KE-AI-TRA-LOI.md).
 *
 * <p>Phạm vi hẹp: chỉ "mời vào nhóm" và "ưu đãi khi vào nhóm". Mọi thứ khác (giá, còn hàng, bảo hành, đổi trả, phàn nàn, muốn mua, muốn gặp người thật,
 * tin mơ hồ) chuyển người thật. Đường đi mỗi tin: AI phân loại phạm vi (nghi ngờ = ngoài phạm vi, cần chắc từ {@value #SCOPE_MIN}) → AI soạn câu chỉ từ
 * bảng thông tin cửa hàng → {@link ReplyValidator} kiểm cứng → mới thành nháp hoặc hàng chờ gửi. Không qua bước nào thì thành việc cho người thật.
 *
 * <p>Ba nấc ({@link Mode}), mặc định TẮT. NHÁP: chỉ lưu câu AI soạn cho người thật xem, KHÔNG gửi. TỰ ĐỘNG: gửi qua {@code ZaloReplySender}, mỗi tin
 * đến trả lời một lần; chỉ mở sau khi đã chạy nấc NHÁP và có tick xác nhận. Câu trả lời luôn kèm chữ ký "Trợ lý AI của cửa hàng" và cách gặp người thật.
 *
 * <p>Việc cho "người thật" là HÀNG ĐỢI CHUNG (cột phân công để dành cho giai đoạn 2, đội bán hàng nhiều người), không gắn cứng một người. Văn bản khách và
 * câu AI soạn là văn bản ĐÃ CHE, tự xóa sau {@value #KEEP_DAYS} ngày; không có số điện thoại, tên hay mã Zalo trong log.
 */
@Service
public class ReplyService {

    private static final Logger log = LoggerFactory.getLogger(ReplyService.class);

    public static final String MODE_KEY = "reply.mode";
    public static final String DRAFT_TRIED_KEY = "reply.draft_tried_at";
    /** AI phải chắc chừng này là tin NẰM TRONG phạm vi mới được soạn trả lời. */
    public static final double SCOPE_MIN = 0.8;
    /**
     * Công tắc "không chen vào": trước khi gửi, cầu nối đọc lịch sử tin riêng xem người thật có vừa nhắn khách từ điện thoại không. Mặc định TẮT
     * (chưa thử với Zalo thật; bật rồi mà không đọc được lịch sử thì mọi câu thành việc cho người thật).
     */
    public static final String HUMAN_CHECK_KEY = "reply.human_check";
    /** Công tắc thả tim tin khách mà AI xác định không cần đáp (cảm ơn, biểu tượng cảm xúc). Mặc định BẬT; chỉ có tác dụng ở nấc TỰ ĐỘNG. */
    public static final String REACT_KEY = "reply.react.enabled";
    /** AI phải chắc chừng này là tin không cần đáp mới thả tim; dưới mức đó vẫn trả lời ngắn như trước. */
    public static final double REACT_MIN = 0.85;
    /**
     * Nhãn "muốn mua" chỉ chuyển người thật ngay (không qua bước phạm vi) khi AI chắc từ mức này. Dưới mức đó nhãn dễ nhầm với câu hỏi chung về ưu đãi
     * ("Ưu đãi như nào"), nên để bước phân loại phạm vi quyết: câu thật sự ngoài phạm vi vẫn chuyển người thật, còn câu hỏi ưu đãi chung thì được trả lời.
     */
    public static final double BUY_HANDOFF_MIN = 0.9;
    static final int KEEP_DAYS = 30;
    static final int TEXT_MAX = 500;
    /** Cầu nối chỉ cho trả lời người vừa nhắn trong 24 giờ; nhỏ hơn một chút để không chạm biên. */
    public static final int REPLY_WINDOW_HOURS = 23;
    private static final int SENDING_TIMEOUT_MINUTES = 5;
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    public enum Mode {
        OFF("Tắt", "Trợ lý AI không trả lời khách. Khách nhắn gì hệ thống không làm gì thêm."),
        DRAFT("Chỉ soạn nháp", "AI soạn câu trả lời nhưng KHÔNG gửi. Người thật xem nháp rồi tự trả lời khách trên Zalo nếu thấy đúng."),
        AUTO("Tự động", "AI tự trả lời khách trong phạm vi hẹp (mời vào nhóm, ưu đãi khi vào nhóm), câu nào ngoài phạm vi hoặc không qua kiểm tra thì chuyển người thật.");

        private final String label;
        private final String hint;

        Mode(String label, String hint) {
            this.label = label;
            this.hint = hint;
        }

        public String label() {
            return label;
        }

        public String hint() {
            return hint;
        }

        static Mode parse(String v) {
            try {
                return v == null ? OFF : valueOf(v.strip());
            } catch (IllegalArgumentException e) {
                return OFF;
            }
        }
    }

    public enum Reason {
        NGOAI_PHAM_VI("Khách hỏi ngoài việc mời vào nhóm và ưu đãi"),
        KHACH_MUON_MUA("Khách muốn mua hàng"),
        KHACH_KHIEU_NAI("Khách phàn nàn hoặc hỏi đổi trả"),
        KHACH_TU_CHOI("Khách có vẻ không muốn nhận tin nữa"),
        KHONG_DU_THONG_TIN("Bảng thông tin cửa hàng chưa đủ để trả lời câu này"),
        CAU_BI_CHAN("Câu AI soạn không qua kiểm tra nên không gửi"),
        NGUOI_THAT_DA_NHAN("Người thật vừa nhắn khách này nên trợ lý không gửi"),
        CHUA_KIEM_NGUOI_THAT("Chưa kiểm được người thật đã trả lời chưa nên trợ lý không gửi"),
        AI_LOI("Chưa nhờ được AI đọc tin này"),
        AI_SAI_KHUON("AI trả lời không đúng khuôn"),
        KHONG_CO_CAU_DA_DUYET("Không có câu đã duyệt nào hợp với tin này"),
        QUA_HAN("Quá 23 giờ chưa gửi được nên không trả lời tự động được nữa"),
        GUI_LOI("Gửi tin trả lời không được"),
        /** Tin có thể đã tới khách (sập hoặc hết giờ giữa chừng): không gửi lại, người thật xem Zalo trước khi trả lời. */
        GUI_CHUA_RO("Chưa rõ tin trả lời đã tới khách chưa"),
        KHACH_GUI_TEP("Khách gửi ảnh, nhãn dán hoặc thứ không phải chữ"),
        /** Jev (người đọc thứ hai) thấy tin nhắc nguy cơ mất an toàn: người thật xem trước, trợ lý không trả lời. */
        NGUY_CO_AN_TOAN("Khách có thể đang nhắc nguy cơ mất an toàn (pin nóng, phồng, khét...)");

        private final String label;

        Reason(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * Người nhắn: khách, lời mời (nếu có) và mã Zalo. {@code messageId} là mã dòng tin đã lưu đang được xử lý (null khi không xử lý từ tin đã lưu);
     * việc tạo ra ghi lại mã này để chạy lại không tạo thêm việc cho cùng một tin.
     */
    public record Subject(long customerId, Long invitationId, String uid, Long messageId) {
        public Subject(long customerId, Long invitationId, String uid) {
            this(customerId, invitationId, uid, null);
        }

        public Subject forMessage(long id) {
            return new Subject(customerId, invitationId, uid, id);
        }
    }

    public enum Result {
        /** Mode TẮT hoặc đang gửi dở: không làm gì. */
        NONE,
        /** Đã lưu nháp (nấc chỉ soạn nháp). */
        DRAFTED,
        /** Đã xếp vào hàng chờ gửi (nấc tự động). */
        QUEUED,
        /** Tin không cần đáp: bên gọi thả tim vào đúng tin đó (không lưu việc, không gửi chữ). */
        REACT,
        /** Chuyển người thật. */
        HANDOFF
    }

    public record Row(long id, long customerId, String customerName, String state, Reason reason, String detail, String inbound, String reply,
                      LocalDateTime createdAt, LocalDateTime sentAt, List<String> contextLabels, long accountId, String accountLabel) {
    }

    public record Ready(long id, String uid, String text) {
    }

    private final JdbcClient jdbc;
    private final AppSettings settings;
    private final ReplyAssistant assistant;
    private final ReplyInfo info;
    private final InviteService invites;
    private final ContactService contacts;
    private final ReplyContext context;
    /** Thư viện câu đã duyệt do Jev chọn (D24, ý 2); không có bean (hoặc nấc TẮT) thì chạy y như cũ. */
    private ApprovedReplies approved;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setApproved(ApprovedReplies approved) {
        this.approved = approved;
    }

    public ReplyService(JdbcClient jdbc, AppSettings settings, ReplyAssistant assistant, ReplyInfo info, InviteService invites,
                        ContactService contacts, ReplyContext context) {
        this.contacts = contacts;
        this.context = context;
        this.jdbc = jdbc;
        this.settings = settings;
        this.assistant = assistant;
        this.info = info;
        this.invites = invites;
    }

    public ReplyInfo info() {
        return info;
    }

    public ReplyContext context() {
        return context;
    }

    // ---------- nấc ----------

    public Mode mode() {
        return Mode.parse(settings.get(MODE_KEY).orElse(null));
    }

    /** Thả tim có đang bật không (mặc định bật). */
    public boolean reactEnabled() {
        return settings.get(REACT_KEY).map(v -> !"false".equalsIgnoreCase(v.strip())).orElse(true);
    }

    public void setReactEnabled(boolean on, String by) {
        settings.set(REACT_KEY, Boolean.toString(on), by);
    }

    /** Chỉ thả tim ở nấc TỰ ĐỘNG (các nấc khác không nhắn gì tới khách). */
    private boolean reactActive() {
        return reactEnabled() && mode() == Mode.AUTO;
    }

    public boolean humanCheck() {
        return settings.get(HUMAN_CHECK_KEY).map(v -> "true".equalsIgnoreCase(v.strip())).orElse(false);
    }

    public void setHumanCheck(boolean on, String by) {
        settings.set(HUMAN_CHECK_KEY, Boolean.toString(on), by);
    }

    public boolean draftTried() {
        return settings.get(DRAFT_TRIED_KEY).isPresent();
    }

    /** Đổi nấc. TỰ ĐỘNG chỉ được chọn sau khi đã chạy nấc NHÁP và người chọn tick xác nhận đã xem nháp. */
    public void setMode(Mode mode, boolean confirmed, String by) {
        if (mode == Mode.DRAFT) {
            settings.set(DRAFT_TRIED_KEY, Instant.now().toString(), by);
        }
        if (mode == Mode.AUTO) {
            if (!draftTried()) {
                throw new ImportException("Hãy chạy nấc \"Chỉ soạn nháp\" một thời gian và xem các nháp AI soạn trước khi bật tự động.");
            }
            if (!confirmed) {
                throw new ImportException("Hãy tick ô xác nhận đã xem các nháp ở nấc \"Chỉ soạn nháp\" trước khi bật tự động.");
            }
        }
        settings.set(MODE_KEY, mode.name(), by);
    }

    /**
     * Không gắn chữ ký vào câu trả lời (chủ dự án chốt 24/11/2026: bỏ dòng "Trợ lý AI của shop..." ở mọi tin). Giữ hàm này (rỗng) để các chỗ ghép câu
     * không đổi. Giới hạn vẫn còn hiệu lực ở chỗ khác: AI KHÔNG BAO GIỜ nhận mình là người, nhân viên hay chủ shop ({@link ReplyValidator} chặn), và khách
     * hỏi thẳng "bạn là AI hay người" thì được trả lời thật rằng đây là trợ lý AI (prompt phạm vi và prompt soạn câu).
     */
    public String signature() {
        return "";
    }

    // ---------- xử lý một tin đến ----------

    /**
     * Khách ĐÃ vào nhóm (lời mời gần nhất của người có mã Zalo này là JOINED) và KHÔNG có cờ từ chối còn hiệu lực. Khách từng từ chối không bao giờ
     * được trả lời ở đây (họ đi đường khách quay lại).
     */
    public Optional<Subject> joinedSubject(String uid) {
        record Hit(long invitationId, long customerId, String status, String phone) {
        }
        return jdbc.sql("""
                        SELECT i.id, i.customer_id, i.status, c.phone FROM invitation i JOIN customer c ON c.id = i.customer_id
                        WHERE (i.zalo_uid = :u OR i.zalo_target_uid = :u) AND i.account_id = :acct
                        ORDER BY i.id DESC LIMIT 1""")
                .param("u", uid).param("acct", ZaloAccountContext.current()).query((rs, n) -> new Hit(rs.getLong("id"), rs.getLong("customer_id"), rs.getString("status"), rs.getString("phone")))
                .optional()
                .filter(h -> "JOINED".equals(h.status()) && !contacts.hasActiveOptOut(h.phone()))
                .map(h -> new Subject(h.customerId(), h.invitationId(), uid));
    }

    /**
     * @param v    kết quả gắn nhãn của {@link RefusalClassifier} cho đúng tin này
     * @param text văn bản ĐÃ CHE ({@link RefusalClassifier#prepare})
     * @param at   giờ khách nhắn
     */
    public Result handle(Subject s, Verdict v, String text, Instant at) {
        if (mode() == Mode.OFF) {
            return Result.NONE;
        }
        final String latest = text;
        Optional<Open> open = open(s.uid());
        if (open.isPresent()) {
            Open o = open.get();
            if ("SENDING".equals(o.state)) {
                return Result.NONE; // đang gửi dở: không chồng thêm
            }
            if ("HANDOFF".equals(o.state)) {
                // Người thật đã được báo: ghi thêm tin mới vào việc đó, không nhờ AI trả lời chen vào.
                return addToHandoff(o, s, text);
            }
            // Tin chỉ là lời cảm ơn/biểu tượng: không đụng tới nháp hay hàng chờ đang có, chỉ thả tim.
            if (reactActive() && v.outcome() == RefusalClassifier.Outcome.OK && (v.label() == Label.CAU_HOI || v.label() == Label.KHAC)) {
                ReplyAssistant.Scope early = assistant.scope(latest, context.recent(s.customerId()));
                if (early.outcome() == ReplyAssistant.Outcome.OK && early.noReply() && early.confidence() >= REACT_MIN) {
                    return Result.REACT;
                }
            }
            // nháp hoặc hàng chờ chưa gửi: thay bằng việc mới, gộp chữ khách để không mất ý
            supersede(o);
            text = tail(join(o.inbound, text));
        }
        try {
            return decide(s, v, latest, text, at);
        } catch (DataIntegrityViolationException e) {
            log.warn("Trùng việc trả lời cho một khách: bỏ qua");
            return Result.NONE;
        }
    }

    /**
     * Khách gửi thứ hệ thống không đọc được (ảnh, nhãn dán, ghi âm...): chuyển người thật, không gọi AI. Nháp hay câu đang chờ gửi
     * cho tin trước được gộp vào cùng việc để người thật trả lời một lần, không để câu máy chen ngang.
     *
     * @param line dòng cố định mô tả loại tin
     */
    public Result handoffUnread(Subject s, String line, Instant at) {
        return forceHandoff(s, Reason.KHACH_GUI_TEP, null, line, at);
    }

    /**
     * Chuyển người thật mà không nhờ AI soạn câu (Jev làm chặt hơn, D24). Nháp hay câu đang chờ gửi cho tin trước được gộp vào cùng việc.
     * Tôn trọng nấc TẮT như mọi đường khác.
     *
     * @param line văn bản khách ĐÃ CHE (hoặc dòng cố định mô tả loại tin)
     */
    public Result forceHandoff(Subject s, Reason reason, Double confidence, String line, Instant at) {
        if (mode() == Mode.OFF) {
            return Result.NONE;
        }
        String text = line;
        Optional<Open> open = open(s.uid());
        if (open.isPresent()) {
            Open o = open.get();
            if ("SENDING".equals(o.state)) {
                return Result.NONE;
            }
            if ("HANDOFF".equals(o.state)) {
                return addToHandoff(o, s, line);
            }
            supersede(o);
            text = tail(join(o.inbound, line));
        }
        try {
            return handoff(s, reason, null, confidence, text, at);
        } catch (DataIntegrityViolationException e) {
            log.warn("Trùng việc trả lời cho một khách: bỏ qua");
            return Result.NONE;
        }
    }

    private Result addToHandoff(Open o, Subject s, String text) {
        jdbc.sql("UPDATE reply_draft SET inbound_text = :t, last_message_id = coalesce(:m, last_message_id), updated_at = now() WHERE id = :id")
                .param("t", tail(join(o.inbound, text))).param("m", s.messageId(), java.sql.Types.BIGINT).param("id", o.id).update();
        return Result.HANDOFF;
    }

    private void supersede(Open o) {
        jdbc.sql("UPDATE reply_draft SET state = 'SUPERSEDED', reply_text = NULL, updated_at = now() WHERE id = :id").param("id", o.id).update();
    }

    /**
     * @param latest tin MỚI NHẤT của khách: nhãn {@code v} và bước phân loại phạm vi chỉ xét tin này. Tin trước (nếu có nháp chưa xử lý) đã qua bước phạm vi
     *               ở lần trước, nên không đưa lại vào đây để một tin cũ không làm tin mới bị coi là "vừa trong vừa ngoài".
     * @param text   chữ khách đã gộp (tin trước | tin mới): để AI soạn một câu trả lời đủ ý và để lưu cho người thật xem
     */
    private Result decide(Subject s, Verdict v, String latest, String text, Instant at) {
        switch (v.outcome()) {
            case UNAVAILABLE -> {
                return handoff(s, Reason.AI_LOI, null, null, text, at);
            }
            case INVALID -> {
                return handoff(s, Reason.AI_SAI_KHUON, null, null, text, at);
            }
            default -> {
            }
        }
        Label label = v.label();
        if (label == Label.TU_CHOI) {
            return handoff(s, Reason.KHACH_TU_CHOI, null, v.confidence(), text, at);
        }
        if (label == Label.DONG_Y && v.confidence() >= SCOPE_MIN && s.invitationId() != null) {
            // Khách đồng ý ngay sau Tin 1 ("Ok", "Vâng"): trả lời MỘT câu ngắn cố định theo tình trạng, không cần AI soạn thêm (không có gì để bịa).
            Optional<String> ack = agreementReply(s.invitationId());
            if (ack.isEmpty()) {
                return Result.NONE; // đã vào nhóm rồi: tin đồng ý chỉ được ghi nhận, không cần trả lời
            }
            Mode mode = mode();
            insert(s, mode == Mode.AUTO ? "READY" : "DRAFT", null, null, v.confidence(), text, ack.get() + signature(), null, at);
            return mode == Mode.AUTO ? Result.QUEUED : Result.DRAFTED;
        }
        boolean wantsToBuy = label == Label.MUON_MUA;
        if (wantsToBuy && v.confidence() >= BUY_HANDOFF_MIN) {
            return handoff(s, Reason.KHACH_MUON_MUA, null, v.confidence(), text, at);
        }
        if (label == Label.KHIEU_NAI) {
            return handoff(s, Reason.KHACH_KHIEU_NAI, null, v.confidence(), text, at);
        }
        // Hồ sơ chỉ được dựng (và đọc từ CSDL) khi đã qua bước phân loại phạm vi, và chỉ của đúng khách này.
        Plan p = plan(latest, text, () -> context.forCustomer(s.customerId()), () -> context.recent(s.customerId()));
        if (p.react) {
            return Result.REACT;
        }
        if (p.reply == null) {
            // Nhãn "muốn mua" chưa đủ chắc mà tin cũng ngoài phạm vi: giữ lý do khách muốn mua để người thật thấy đúng việc.
            Reason reason = wantsToBuy && p.reason == Reason.NGOAI_PHAM_VI ? Reason.KHACH_MUON_MUA : p.reason;
            insert(s, "HANDOFF", reason, p.detail, p.confidence, text, null, p.fields, p.pick, false, at);
            return Result.HANDOFF;
        }
        Mode mode = mode();
        String state = mode == Mode.AUTO ? "READY" : "DRAFT";
        insert(s, state, null, null, p.confidence, text, p.reply + signature(), p.fields, p.pick, p.fromApproved, at);
        return mode == Mode.AUTO ? Result.QUEUED : Result.DRAFTED;
    }

    public static final String AGREE_NOT_FRIEND = "Dạ vâng ạ, bác bấm Chấp nhận lời mời kết bạn của em, em thêm bác vào nhóm liền ạ.";
    public static final String AGREE_FRIEND = "Dạ vâng ạ, em sẽ thêm bác vào nhóm sớm ạ.";

    /** Câu trả lời cho khách đồng ý: chưa kết bạn thì nhắc bấm Chấp nhận, đã là bạn thì báo sẽ thêm vào nhóm; đã vào nhóm rồi thì không trả lời. */
    private Optional<String> agreementReply(long invitationId) {
        record St(String status, boolean friended) {
        }
        St st = jdbc.sql("SELECT status, friended_at IS NOT NULL AS f FROM invitation WHERE id = :id").param("id", invitationId)
                .query((rs, n) -> new St(rs.getString("status"), rs.getBoolean("f"))).optional().orElse(null);
        if (st == null || "JOINED".equals(st.status())) {
            return Optional.empty();
        }
        return Optional.of(st.friended() ? AGREE_FRIEND : AGREE_NOT_FRIEND);
    }

    /** Kết quả của chuỗi phân loại phạm vi, soạn câu, kiểm cứng. {@code reply} khác null nghĩa là có câu dùng được (chưa kèm chữ ký). */
    private record Plan(String reply, Reason reason, String detail, Double confidence, String fields, boolean react, ApprovedReplies.Pick pick,
                        boolean fromApproved) {
        Plan(String reply, Reason reason, String detail, Double confidence, String fields) {
            this(reply, reason, detail, confidence, fields, false, null, false);
        }

        static Plan no(Reason r, String detail, Double c) {
            return new Plan(null, r, detail, c, null);
        }

        /** Tin không cần đáp: không soạn câu, không chuyển người thật. */
        static Plan react(double c) {
            return new Plan(null, null, null, c, null, true, null, false);
        }

        Plan withFields(String f) {
            return new Plan(reply, reason, detail, confidence, f, react, pick, fromApproved);
        }

        /** Ghi lại lựa chọn của Jev (chạy bóng hoặc nấc BẬT) để lưu cùng việc. */
        Plan withPick(ApprovedReplies.Pick p, boolean approvedSource) {
            return new Plan(reply, reason, detail, confidence, fields, react, p, approvedSource);
        }
    }

    /** Bước phân loại phạm vi không nhận hồ sơ khách; chỉ bước soạn câu mới nhận (và chỉ khi tin nằm trong phạm vi). */
    private Plan plan(String latest, String text, java.util.function.Supplier<ReplyContext.Built> profile,
                      java.util.function.Supplier<String> recent) {
        ReplyAssistant.Scope sc = assistant.scope(latest, recent.get());
        if (sc.outcome() == ReplyAssistant.Outcome.UNAVAILABLE) {
            return Plan.no(Reason.AI_LOI, null, null);
        }
        if (sc.outcome() == ReplyAssistant.Outcome.INVALID) {
            return Plan.no(Reason.AI_SAI_KHUON, null, null);
        }
        if (sc.noReply()) {
            if (reactActive() && sc.confidence() >= REACT_MIN) {
                return Plan.react(sc.confidence());
            }
            // Thả tim đang tắt hoặc AI chưa đủ chắc: giữ cách cũ, trả lời ngắn một câu.
            sc = new ReplyAssistant.Scope(ReplyAssistant.Outcome.OK, true, false, Math.max(sc.confidence(), SCOPE_MIN));
        }
        if (!sc.inScope() || sc.confidence() < SCOPE_MIN) {
            return Plan.no(Reason.NGOAI_PHAM_VI, null, sc.confidence());
        }
        ApprovedReplies.PickMode pickMode = approved == null ? ApprovedReplies.PickMode.OFF : approved.mode();
        ApprovedReplies.Pick pick = null;
        if (pickMode != ApprovedReplies.PickMode.OFF) {
            // Jev chỉ nhận chữ khách đã che và vài tin gần nhất (đã che), không bao giờ hồ sơ khách.
            pick = approved.pick(latest, recent.get());
        }
        if (pickMode == ApprovedReplies.PickMode.ON) {
            return fromApproved(sc.confidence(), pick);
        }
        ReplyContext.Built p = profile.get();
        ReplyAssistant.Composed c = assistant.compose(text, p);
        // Từ đây hồ sơ đã được gửi (hoặc đã định gửi) cho AI: ghi lại các trường để kiểm tra sau, kể cả khi câu bị chặn.
        String fields = p.fields().isBlank() ? null : p.fields();
        if (c.outcome() == ReplyAssistant.Outcome.UNAVAILABLE) {
            return Plan.no(Reason.AI_LOI, null, sc.confidence()).withFields(fields).withPick(pick, false);
        }
        if (c.outcome() == ReplyAssistant.Outcome.INVALID) {
            return Plan.no(Reason.AI_SAI_KHUON, null, sc.confidence()).withFields(fields).withPick(pick, false);
        }
        if (c.reply().isBlank()) {
            return Plan.no(Reason.KHONG_DU_THONG_TIN, null, sc.confidence()).withFields(fields).withPick(pick, false);
        }
        Optional<String> blocked = ReplyValidator.check(c.reply(), info.allowedText() + " " + invites.shopName(), p.numbers());
        if (blocked.isPresent()) {
            return Plan.no(Reason.CAU_BI_CHAN, blocked.get(), sc.confidence()).withFields(fields).withPick(pick, false);
        }
        return new Plan(c.reply(), null, null, sc.confidence(), fields).withPick(pick, false);
    }

    /**
     * Nấc BẬT: câu trả lời là câu ĐÃ DUYỆT do Jev chọn, không để AI viết và không gửi hồ sơ khách cho ai. Jev không chọn được câu nào chắc
     * (không khớp, phân vân, lỗi) thì chuyển người thật. Câu vẫn qua bộ kiểm cứng một lần nữa vì bảng thông tin cửa hàng có thể đã đổi.
     */
    private Plan fromApproved(double scopeConfidence, ApprovedReplies.Pick pick) {
        Plan no;
        switch (pick.outcome()) {
            case PICKED -> {
                if (!approved.stillAllowed(pick.text())) {
                    no = Plan.no(Reason.CAU_BI_CHAN, "câu đã duyệt không còn qua kiểm tra", scopeConfidence);
                } else {
                    return new Plan(pick.text(), null, null, scopeConfidence, null).withPick(pick, true);
                }
            }
            case UNAVAILABLE -> no = Plan.no(Reason.AI_LOI, null, scopeConfidence);
            default -> no = Plan.no(Reason.KHONG_CO_CAU_DA_DUYET, null, scopeConfidence);
        }
        return no.withPick(pick, false);
    }

    /** Kết quả thử một câu (không lưu, không gửi). */
    public record Preview(boolean wouldReply, String reply, String note) {
    }

    /** Thử đúng chuỗi AI soạn câu trả lời với một câu khách giả: KHÔNG lưu gì, KHÔNG gửi gì, bỏ qua bước gắn nhãn từ chối. Tốn lượt AI như thường. */
    public Preview preview(String raw) {
        if (!assistant.aiEnabled()) {
            return new Preview(false, null, "AI đang tắt ở máy chủ (cần APP_AI_ENABLED, khóa và tên mô hình).");
        }
        String text = RefusalClassifier.prepare(raw == null ? "" : raw);
        if (text.isBlank()) {
            return new Preview(false, null, "Hãy gõ một câu khách có thể nhắn.");
        }
        // Thử bằng hồ sơ mẫu GIẢ: không bao giờ đọc hay gửi dữ liệu khách thật ở ô thử.
        Plan p = plan(text, text, context::sample, () -> "");
        if (p.fromApproved) {
            return new Preview(true, p.reply + signature(), "Jev chọn câu đã duyệt này (nấc BẬT của thư viện câu đã duyệt, không để AI viết).");
        }
        if (p.react) {
            return new Preview(false, null, "Tin này không cần đáp: hệ thống sẽ thả tim vào tin (nấc tự động), không trả lời bằng chữ.");
        }
        if (p.reply != null) {
            return new Preview(true, p.reply + signature(), "Hệ thống sẽ trả lời câu này (nấc tự động) hoặc lưu nháp (nấc nháp).");
        }
        return new Preview(false, null, "Sẽ chuyển người thật: " + p.reason.label() + (p.detail == null ? "" : " (" + p.detail + ")") + ".");
    }

    private Result handoff(Subject s, Reason reason, String detail, Double confidence, String text, Instant at) {
        return handoff(s, reason, detail, confidence, text, null, at);
    }

    private Result handoff(Subject s, Reason reason, String detail, Double confidence, String text, String fields, Instant at) {
        insert(s, "HANDOFF", reason, detail, confidence, text, null, fields, at);
        return Result.HANDOFF;
    }

    private void insert(Subject s, String state, Reason reason, String detail, Double confidence, String inbound, String reply, String fields,
                        Instant at) {
        insert(s, state, reason, detail, confidence, inbound, reply, fields, null, false, at);
    }

    private void insert(Subject s, String state, Reason reason, String detail, Double confidence, String inbound, String reply, String fields,
                        ApprovedReplies.Pick pick, boolean fromApproved, Instant at) {
        jdbc.sql("""
                        INSERT INTO reply_draft (account_id, customer_id, invitation_id, zalo_uid, state, reason, detail, scope_confidence, inbound_text, reply_text,
                                                 context_fields, inbound_at, last_message_id, reply_source, pick_outcome, pick_reply_id, pick_probability)
                        VALUES (:acct, :c, :i, :u, :s, :r, :d, :cf, :in, :re, :cx, :at, :msg, :src, :po, :pid, :pp)""")
                .param("src", fromApproved ? "APPROVED" : "COMPOSE")
                .param("po", pick == null ? null : pick.outcome().name(), java.sql.Types.VARCHAR)
                .param("pid", pick == null ? null : pick.replyId(), java.sql.Types.BIGINT)
                .param("pp", pick == null ? null : java.math.BigDecimal.valueOf(pick.probability()).setScale(3, java.math.RoundingMode.HALF_UP),
                        java.sql.Types.NUMERIC)
                .param("msg", s.messageId(), java.sql.Types.BIGINT)
                .param("acct", ZaloAccountContext.current())
                .param("cx", fields, java.sql.Types.VARCHAR)
                .param("c", s.customerId()).param("i", s.invitationId(), java.sql.Types.BIGINT).param("u", s.uid()).param("s", state)
                .param("r", reason == null ? null : reason.name(), java.sql.Types.VARCHAR).param("d", detail, java.sql.Types.VARCHAR)
                .param("cf", confidence == null ? null : java.math.BigDecimal.valueOf(confidence).setScale(3, java.math.RoundingMode.HALF_UP),
                        java.sql.Types.NUMERIC)
                .param("in", inbound, java.sql.Types.VARCHAR).param("re", reply, java.sql.Types.VARCHAR)
                .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC)).update();
    }

    private record Open(long id, String state, String inbound) {
    }

    private Optional<Open> open(String uid) {
        return jdbc.sql("""
                        SELECT id, state, inbound_text FROM reply_draft
                        WHERE account_id = :acct AND zalo_uid = :u AND state IN ('DRAFT', 'READY', 'SENDING', 'HANDOFF')""")
                .param("acct", ZaloAccountContext.current()).param("u", uid)
                .query((rs, n) -> new Open(rs.getLong("id"), rs.getString("state"), rs.getString("inbound_text"))).optional();
    }

    private static String join(String old, String now) {
        return old == null || old.isBlank() ? now : old + " | " + now;
    }

    /** Giữ phần cuối (tin mới nhất quan trọng hơn) khi quá dài. */
    private static String tail(String s) {
        return s.length() <= TEXT_MAX ? s : s.substring(s.length() - TEXT_MAX);
    }

    // ---------- gửi ----------

    private static final String BLOCKED_REPLY = """
            (
                EXISTS (SELECT 1 FROM customer c JOIN suppression s
                            ON s.phone_hash = encode(sha256(convert_to(c.phone, 'UTF8')), 'hex')
                        WHERE c.id = d.customer_id AND s.lifted_at IS NULL)
                OR EXISTS (SELECT 1 FROM contact_basis b WHERE b.customer_id = d.customer_id AND b.status = 'BLOCKED')
                OR EXISTS (SELECT 1 FROM refusal_review r WHERE r.customer_id = d.customer_id AND r.state = 'HELD')
                OR EXISTS (SELECT 1 FROM warranty_case w
                           WHERE w.account_id = d.account_id AND w.zalo_uid = d.zalo_uid AND w.state = 'OPEN')
            )
            """;

    /** Hủy câu cũ khi khách đã từ chối hoặc việc đã chuyển sang người xử lý. */
    public void discardBlockedReplies() {
        jdbc.sql("""
                        UPDATE reply_draft d SET state = 'SUPERSEDED', reply_text = NULL, updated_at = now()
                        WHERE d.account_id = :acct AND d.state IN ('DRAFT', 'READY') AND
                        """ + BLOCKED_REPLY)
                .param("acct", ZaloAccountContext.current()).update();
    }

    /** Việc sẵn sàng gửi lâu nhất còn trong khung {@value #REPLY_WINDOW_HOURS} giờ. */
    public Optional<Ready> nextReady() {
        return jdbc.sql("""
                        SELECT d.id, d.zalo_uid, d.reply_text FROM reply_draft d
                        WHERE d.state = 'READY' AND d.reply_text IS NOT NULL AND d.inbound_at > now() - make_interval(hours => :h)
                          AND d.account_id = :acct
                        """ + " AND NOT " + BLOCKED_REPLY + contacts.onlyTestCustomerSql("d.customer_id") + ZaloInboundGate.clearSql("d.customer_id")
                        + " ORDER BY d.id LIMIT 1")
                .param("h", REPLY_WINDOW_HOURS).param("acct", ZaloAccountContext.current())
                .query((rs, n) -> new Ready(rs.getLong("id"), rs.getString("zalo_uid"), rs.getString("reply_text"))).optional();
    }

    /** Khóa việc trước khi gọi bộ nối để không bao giờ gửi trùng. */
    public boolean claim(long id) {
        return jdbc.sql("""
                        UPDATE reply_draft d SET state = 'SENDING', updated_at = now()
                        WHERE d.id = :id AND d.account_id = :acct AND d.state = 'READY'
                          AND d.inbound_at > now() - make_interval(hours => :h) AND NOT
                        """ + BLOCKED_REPLY + contacts.onlyTestCustomerSql("d.customer_id") + ZaloInboundGate.clearSql("d.customer_id"))
                .param("id", id).param("acct", ZaloAccountContext.current()).param("h", REPLY_WINDOW_HOURS).update() == 1;
    }

    /** Kiểm lại ngay trước khi chạm cầu nối, sau khi đã hỏi tình trạng phiên. */
    public boolean confirmedForSend(long id) {
        return mode() == Mode.AUTO && !settings.paused() && jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM reply_draft d
                        WHERE d.id = :id AND d.account_id = :acct AND d.state = 'SENDING'
                          AND d.inbound_at > now() - make_interval(hours => :h) AND NOT
                        """ + BLOCKED_REPLY + contacts.onlyTestCustomerSql("d.customer_id") + ZaloInboundGate.clearSql("d.customer_id") + ")")
                .param("id", id).param("acct", ZaloAccountContext.current()).param("h", REPLY_WINDOW_HOURS)
                .query(Boolean.class).single();
    }

    /** Chưa chạm Zalo: trả về hàng chờ để thử lại nhịp sau. */
    public void restore(long id) {
        jdbc.sql("UPDATE reply_draft SET state = 'READY', updated_at = now() WHERE id = :id AND state = 'SENDING' AND account_id = :acct")
                .param("id", id).param("acct", ZaloAccountContext.current()).update();
    }

    public void sent(long id) {
        jdbc.sql("""
                        UPDATE reply_draft SET state = 'SENT', sent_at = now(), updated_at = now()
                        WHERE id = :id AND state = 'SENDING' AND account_id = :acct""")
                .param("id", id).param("acct", ZaloAccountContext.current()).update();
    }

    /** Chắc chắn chưa gửi được tin: KHÔNG tự gửi lại, chuyển người thật kèm mã lỗi. */
    public void failed(long id, String code) {
        failed(id, code, false);
    }

    /**
     * Không gửi được. {@code maybeSent = true} khi không biết tin đã tới khách chưa (sập, hết giờ, lỗi lạ): việc ghi
     * rõ "chưa rõ" để người thật xem Zalo trước khi trả lời, tránh trả lời trùng. Hệ thống không bao giờ tự gửi lại.
     */
    public void failed(long id, String code, boolean maybeSent) {
        Reason reason = maybeSent ? Reason.GUI_CHUA_RO : switch (String.valueOf(code)) {
            case "HUMAN_REPLIED" -> Reason.NGUOI_THAT_DA_NHAN;
            case "HUMAN_CHECK_FAILED" -> Reason.CHUA_KIEM_NGUOI_THAT;
            default -> Reason.GUI_LOI;
        };
        jdbc.sql("""
                        UPDATE reply_draft SET state = 'HANDOFF', reason = :r, detail = :d, updated_at = now()
                        WHERE id = :id AND state = 'SENDING' AND account_id = :acct""")
                .param("r", reason.name()).param("d", code, java.sql.Types.VARCHAR)
                .param("id", id).param("acct", ZaloAccountContext.current()).update();
    }

    /** Chuyển hàng chờ quá hạn và lần gửi bị gián đoạn cho người thật xử lý. */
    public int expireStale() {
        int expired = jdbc.sql("""
                        UPDATE reply_draft SET state = 'HANDOFF', reason = :r, reply_text = NULL, updated_at = now()
                        WHERE account_id = :acct AND state = 'READY' AND inbound_at <= now() - make_interval(hours => :h)""")
                .param("r", Reason.QUA_HAN.name()).param("h", REPLY_WINDOW_HOURS).param("acct", ZaloAccountContext.current()).update();
        return expired + jdbc.sql("""
                        UPDATE reply_draft SET state = 'HANDOFF', reason = :r, detail = 'INTERRUPTED',
                            updated_at = now()
                        WHERE account_id = :acct AND state = 'SENDING'
                          AND updated_at <= now() - make_interval(mins => :m)""")
                .param("r", Reason.GUI_CHUA_RO.name()).param("m", SENDING_TIMEOUT_MINUTES)
                .param("acct", ZaloAccountContext.current()).update();
    }

    // ---------- cho trang quản trị ----------

    private static final String SELECT = """
            SELECT d.id, d.customer_id, c.name, d.state, d.reason, d.detail, d.inbound_text, d.reply_text, d.created_at, d.sent_at, d.context_fields,
                   d.account_id, a.label AS account_label
            FROM reply_draft d JOIN customer c ON c.id = d.customer_id JOIN zalo_account a ON a.id = d.account_id
            """;

    private Row row(java.sql.ResultSet rs) throws java.sql.SQLException {
        String r = rs.getString("reason");
        java.sql.Timestamp sent = rs.getTimestamp("sent_at");
        return new Row(rs.getLong("id"), rs.getLong("customer_id"), rs.getString("name"), rs.getString("state"),
                r == null ? null : Reason.valueOf(r), rs.getString("detail"), rs.getString("inbound_text"), rs.getString("reply_text"),
                rs.getTimestamp("created_at").toInstant().atZone(VN).toLocalDateTime(),
                sent == null ? null : sent.toInstant().atZone(VN).toLocalDateTime(), ReplyContext.labelsOf(rs.getString("context_fields")),
                rs.getLong("account_id"), rs.getString("account_label"));
    }

    /** Việc chờ người thật (hàng đợi chung của MỌI tài khoản; mỗi dòng ghi rõ tài khoản để biết phải mở Zalo nào). */
    public List<Row> handoffs() {
        return jdbc.sql(SELECT + "WHERE d.state = 'HANDOFF' ORDER BY d.created_at DESC LIMIT 100").query((rs, n) -> row(rs)).list();
    }

    /**
     * Gợi ý của Jev cho một việc chờ người thật (D24, ý 8): mức gấp và loại tin. Chỉ để xếp thứ tự và nhắc người thật; KHÔNG làm gì khác
     * (không gửi, không chặn, không đổi trạng thái việc). {@code level}: 2 = gấp, 1 = khá gấp, 0 = bình thường.
     */
    public record Hint(int level, String levelLabel, String intentLabel) {
        static final Map<String, String> INTENTS = Map.of("TU_CHOI", "Có vẻ không muốn nhận tin", "KHIEU_NAI", "Phàn nàn hoặc báo lỗi",
                "MUON_MUA", "Muốn mua", "CAU_HOI", "Đang hỏi", "DONG_Y", "Đồng ý", "KHAC", "Tin khác", "KHONG_RO", "Tin chưa rõ ý");

        static Hint of(double urgency, String intent) {
            int level = urgency >= 1.5 ? 2 : urgency >= 0.75 ? 1 : 0;
            return new Hint(level, level == 2 ? "Gấp" : level == 1 ? "Khá gấp" : "Bình thường", INTENTS.getOrDefault(intent, "Tin khác"));
        }
    }

    /** Gợi ý của Jev cho các việc đã cho (chỉ việc có dòng đọc lần hai của đúng tin gần nhất; việc khác không có trong kết quả). */
    public Map<Long, Hint> hints(Collection<Long> draftIds) {
        Map<Long, Hint> out = new HashMap<>();
        if (draftIds.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                        SELECT d.id, r.urgency, r.jev_intent
                        FROM reply_draft d JOIN inbox_second_reading r ON r.message_id = d.last_message_id
                        WHERE d.id IN (:ids)""")
                .param("ids", draftIds)
                .query((rs, n) -> {
                    out.put(rs.getLong("id"), Hint.of(rs.getBigDecimal("urgency").doubleValue(), rs.getString("jev_intent")));
                    return 0;
                }).list();
        return out;
    }

    /** Nháp AI soạn (nấc chỉ soạn nháp) chờ người thật xem, chỉ của tài khoản đang xem. */
    public List<Row> drafts() {
        return jdbc.sql(SELECT + "WHERE d.state = 'DRAFT' AND d.account_id = :acct ORDER BY d.created_at DESC LIMIT 100")
                .param("acct", ZaloAccountContext.current()).query((rs, n) -> row(rs)).list();
    }

    /** Những câu trợ lý đã tự gửi trong {@code days} ngày gần đây, chỉ của tài khoản đang xem. */
    public List<Row> recentSent(int days) {
        return jdbc.sql(SELECT + "WHERE d.state = 'SENT' AND d.account_id = :acct AND d.sent_at > now() - make_interval(days => :d) ORDER BY d.sent_at DESC LIMIT 100")
                .param("acct", ZaloAccountContext.current()).param("d", days).query((rs, n) -> row(rs)).list();
    }

    /** Số việc chờ người thật của MỌI tài khoản (menu, Tổng quan). */
    public long openCount() {
        return jdbc.sql("SELECT count(*) FROM reply_draft WHERE state = 'HANDOFF'").query(Long.class).single();
    }

    /** Số việc chờ người thật của tài khoản đang xem. */
    public long openCountOfCurrentAccount() {
        return jdbc.sql("SELECT count(*) FROM reply_draft WHERE state = 'HANDOFF' AND account_id = :acct")
                .param("acct", ZaloAccountContext.current()).query(Long.class).single();
    }

    /** Người thật đã xử lý hoặc bỏ qua việc/nháp này: xóa chữ khách và câu AI. */
    public boolean done(long id, String by) {
        return jdbc.sql("""
                        UPDATE reply_draft SET state = 'DONE', inbound_text = NULL, reply_text = NULL, resolved_by = :b, updated_at = now()
                        WHERE id = :id AND state IN ('HANDOFF', 'DRAFT')""")
                .param("b", by).param("id", id).update() == 1;
    }

    /** Xóa chữ khách và câu AI quá {@value #KEEP_DAYS} ngày. */
    public int purgeOld() {
        return jdbc.sql("""
                        UPDATE reply_draft SET inbound_text = NULL, reply_text = NULL
                        WHERE (inbound_text IS NOT NULL OR reply_text IS NOT NULL) AND created_at < now() - make_interval(days => :d)""")
                .param("d", KEEP_DAYS).update();
    }
}
