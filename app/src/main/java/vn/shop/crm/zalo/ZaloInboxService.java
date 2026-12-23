package vn.shop.crm.zalo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.Order;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.inbox.ComebackService;
import vn.shop.crm.inbox.InboundSecondReader;
import vn.shop.crm.inbox.RefusalClassifier;
import vn.shop.crm.inbox.RefusalClassifier.Label;
import vn.shop.crm.inbox.RefusalClassifier.Verdict;
import vn.shop.crm.inbox.RefusalReviewService;
import vn.shop.crm.inbox.ReplyService;
import vn.shop.crm.inbox.WarrantyService;
import vn.shop.crm.inbox.RefusalReviewService.Reason;
import vn.shop.crm.inbox.RefusalReviewService.Target;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Nhận diện khách từ chối bằng AI (D19, docs/THIET-KE-AI-DOC-TIN-DEN.md mục 3). Mỗi nhịp: hỏi cầu nối tin riêng mới của người đã nhận Tin 1
 * hoặc Tin 2 và LƯU NGAY (ADR-0003 mục 3), rồi xử lý từng tin đã lưu: che dữ liệu, nhờ AI gắn nhãn, và:
 * <ul>
 *   <li>TỪ CHỐI và độ chắc từ ngưỡng: ghi sổ từ chối, hủy Tin 2 và việc thêm nhóm, còn nút Hoàn tác (không giữ nội dung tin);</li>
 *   <li>TỪ CHỐI nhưng chưa đủ chắc, AI lỗi, hết hạn mức hay trả sai khuôn: TẠM DỪNG mọi tin cho khách đó và báo mẹ, không bao giờ tự ghi từ chối;</li>
 *   <li>nhãn khác (muốn mua, khiếu nại, hỏi...): giao cho phần trả lời của trợ lý ({@link ReplyService}, D20; tắt mặc định, mode TẮT thì không làm gì).</li>
 * </ul>
 * Phần này KHÔNG gửi gì cho khách (chỉ ghi nhận việc; tin trả lời do {@code ZaloReplySender} gửi riêng, D20). Chỉ chạy khi bật đủ ba cờ (Adh, cầu nối, AI), mức không phải OFF, cầu dao đóng và cầu nối đang nghe đúng tài
 * khoản. Nội dung tin, mã Zalo và số điện thoại không vào log.
 */
@Service
@Order(0) // Đọc tin xin dừng trước khi các tác vụ gửi lấy việc đang chờ.
public class ZaloInboxService implements ZaloTickHook {

    private static final Logger log = LoggerFactory.getLogger(ZaloInboxService.class);
    public static final String A_INBOX = "TIN_RIENG";
    static final String CURSOR = "zalo.inbox.cursor";
    /** Số tin tối đa xử lý mỗi nhịp, để một đợt tin dồn lại không chiếm cả nhịp hay làm cạn hạn mức AI trong một lần. */
    static final int PER_TICK = 20;

    private final ZaloInboxProperties props;
    private final ZaloInboxReader reader;
    private final ZaloGateway gateway;
    private final ZaloAutoSettings cfg;
    private final AppSettings settings;
    private final RefusalClassifier classifier;
    private final RefusalReviewService reviews;
    private final ComebackService comebacks;
    private final ReplyService replies;
    /** Tin đến đã lưu và trạng thái xử lý của chúng. */
    private final ZaloInboundStore store;
    /** Phần phân loại bảo hành và khiếu nại; null nghĩa là không có (các bài test dựng tay). */
    private final WarrantyService warranty;
    /** Sổ lịch sử tin nhắn để người thật xem lại; null nghĩa là không có (các bài test dựng tay). */
    private ZaloMessageJournal journal;

    @Autowired(required = false)
    void setJournal(ZaloMessageJournal journal) {
        this.journal = journal;
    }

    /** Sổ tên Zalo của khách (chỉ ghi nhận); null nghĩa là không có (các bài test dựng tay). */
    private ZaloNameBook names;

    @Autowired(required = false)
    void setNames(ZaloNameBook names) {
        this.names = names;
    }

    /** Mốc "đã đọc được tin mới" cho chốt ở làn gửi; null nghĩa là không có (các bài test dựng tay). */
    private ZaloInboxFreshness freshness;

    @Autowired(required = false)
    void setFreshness(ZaloInboxFreshness freshness) {
        this.freshness = freshness;
    }

    /** Người đọc thứ hai (Jev, D24); null nghĩa là không có (các bài test dựng tay). Mặc định tắt, chế độ chọn bằng APP_JEV_INBOX_MODE. */
    private InboundSecondReader second;

    @Autowired(required = false)
    void setSecond(InboundSecondReader second) {
        this.second = second;
    }

    /** Giờ dùng để đo độ trễ; bài test thay bằng đồng hồ cố định. */
    private Clock clock = Clock.systemUTC();

    @Autowired(required = false)
    void setClock(Clock clock) {
        this.clock = clock;
    }

    public ZaloInboxService(ZaloInboxProperties props, ZaloInboxReader reader, ZaloGateway gateway, ZaloAutoSettings cfg,
                            AppSettings settings, RefusalClassifier classifier, RefusalReviewService reviews,
                            ComebackService comebacks, ReplyService replies, ZaloInboundStore store) {
        this(props, reader, gateway, cfg, settings, classifier, reviews, comebacks, replies, store, null);
    }

    @Autowired
    public ZaloInboxService(ZaloInboxProperties props, ZaloInboxReader reader, ZaloGateway gateway, ZaloAutoSettings cfg,
                            AppSettings settings, RefusalClassifier classifier, RefusalReviewService reviews,
                            ComebackService comebacks, ReplyService replies, ZaloInboundStore store, WarrantyService warranty) {
        this.store = store;
        this.props = props;
        this.reader = reader;
        this.gateway = gateway;
        this.cfg = cfg;
        this.settings = settings;
        this.classifier = classifier;
        this.reviews = reviews;
        this.comebacks = comebacks;
        this.replies = replies;
        this.warranty = warranty;
    }

    /** Đọc và HIỂU tin riêng: cần cả phần đọc lẫn AI. Tin nhắc đòi mức này (không phân loại được lời xin ngừng thì không nhắc). */
    public boolean running() {
        return reading() && classifier.aiEnabled();
    }

    /** Chỉ ĐỌC và lưu tin riêng: không cần AI (ADR-0003 mục 3). */
    public boolean reading() {
        return props.enabled();
    }

    public double threshold() {
        return props.threshold();
    }

    public double comebackThreshold() {
        return props.comebackThreshold();
    }

    @Override
    public void tick() {
        try {
            reviews.purgeOld();
            comebacks.purgeOld();
            if (warranty != null) {
                warranty.purgeOld();
            }
            // việc trả lời khách do ZaloReplySender dọn
        } catch (RuntimeException e) {
            log.warn("Không dọn được trích đoạn cũ: {}", e.getClass().getSimpleName());
        }
        try {
            if (journal != null) {
                journal.purgeOld(); // dọn riêng để một lần dọn khác lỗi không làm sổ lịch sử không được dọn
            }
        } catch (RuntimeException e) {
            log.warn("Không dọn được lịch sử tin nhắn cũ: {}", e.getClass().getSimpleName());
        }
        // Nhịp của làn gửi chỉ dọn dữ liệu cũ: kéo và hiểu tin chạy ở hai làn riêng (ZaloInboxLanes).
    }

    /**
     * Lý do dừng khiến KHÔNG nên nhận tin nữa (phiên, tài khoản, Zalo hạn chế, người bấm Dừng ngay hay Đăng xuất). Mọi lý do khác (hạn mức, khung giờ, lỗi lạ)
     * chỉ chặn GỬI: vẫn đọc và ghi nhận tin khách nhắn tới, để cầu dao nhảy không làm mất tin. Khớp với {@code isSoftTrip} ở cầu nối.
     */
    static boolean hardTrip(String reason) {
        return reason != null && reason.matches("^(STOP|SESSION_LOST|RESTRICTED|DUPLICATE_CONNECTION|KICKED|RECONNECT_FAILED|LEDGER_CORRUPT|CRASH_LOOP|INTERRUPTED|DUNG_TAY|DANG_XUAT)(:.*)?$");
    }

    /** Kéo rồi hiểu ngay trong một lượt. Trả số tin đã nhận từ cầu nối. Khi chạy thật, {@link ZaloInboxLanes} gọi riêng hai phần. */
    public int poll() {
        int taken = pull();
        understand();
        return taken;
    }

    /** Điều kiện chung của việc nhận và hiểu tin. Cầu dao chỉ chặn việc GỬI, trừ khi người bấm Dừng ngay hay mất phiên. */
    private boolean allowed() {
        return cfg.props().enabled() && cfg.chosenMode().listens() && !(cfg.tripped() && hardTrip(cfg.trippedReason()));
    }

    /**
     * Làn đọc (ADR-0003 mục 3): lưu hết tin mới của tài khoản đang xét, không cần AI. Chỉ khi cầu nối trả lời được và MỌI tin đã lưu xong
     * mới ghi mốc "đã đọc mới" (chốt ở làn gửi, mục 5.2). Trả số tin đã nhận.
     */
    public int pull() {
        if (!reading() || !allowed()) {
            return 0;
        }
        ZaloGateway.Status st = gateway.status();
        boolean listening = st.state() == ZaloGateway.State.LISTENING && Boolean.TRUE.equals(st.accountOk());
        boolean receiveOnly = st.state() == ZaloGateway.State.TRIPPED && !hardTrip(st.tripReason()) && !Boolean.FALSE.equals(st.accountOk());
        if (!listening && !receiveOnly) {
            return 0;
        }
        long cursor = cursor();
        Instant started = clock.instant();
        ZaloInboxReader.Pull pull = reader.inbound(cursor);
        int taken = 0;
        boolean stored = true;
        for (ZaloInboxReader.Inbound m : pull.messages()) {
            if (m.seq() <= cursor) {
                continue;
            }
            try {
                take(m);
            } catch (RuntimeException e) {
                // Chưa lưu được: giữ nguyên con trỏ để nhịp sau kéo lại (cầu nối giữ tin tối đa 24 giờ).
                log.warn("Không lưu được một tin riêng: {}", e.getClass().getSimpleName());
                stored = false;
                break;
            }
            cursor = m.seq();
            settings.set(CURSOR, Long.toString(cursor), "system");
            taken++;
        }
        if (pull.ok() && stored && freshness != null) {
            freshness.pulled(started);
        }
        return taken;
    }

    /** Làn hiểu: xử lý tin đã lưu. AI tắt thì tin giữ trạng thái chờ và khách đó bị chốt (ADR-0003 mục 4 và 5.1). */
    public void understand() {
        if (running() && allowed()) {
            processWaiting();
        }
    }

    private long cursor() {
        return settings.get(CURSOR).map(v -> {
            try {
                return Long.parseLong(v.strip());
            } catch (NumberFormatException e) {
                return 0L;
            }
        }).orElse(0L);
    }

    /** Đường xử lý của một tin. {@code customerId} là null khi người nhắn không phải khách cần ghi sổ. */
    private sealed interface Route {
        Long customerId();

        default long invitationId() {
            throw new IllegalStateException("Người nhắn không có lời mời");
        }

        default ZaloInboundStore.RouteKind kind() {
            throw new IllegalStateException("Người nhắn không có đường xử lý");
        }

        /** Đang có lời mời chạy: nhận diện từ chối. */
        record Active(Target target) implements Route {
            @Override
            public Long customerId() {
                return target.customerId();
            }

            @Override
            public long invitationId() {
                return target.invitationId();
            }

            @Override
            public ZaloInboundStore.RouteKind kind() {
                return ZaloInboundStore.RouteKind.ACTIVE;
            }
        }

        /** Khách từng từ chối tự nhắn lại. */
        record Comeback(ComebackService.Candidate candidate) implements Route {
            @Override
            public Long customerId() {
                return candidate.customerId();
            }

            @Override
            public long invitationId() {
                return candidate.invitationId();
            }

            @Override
            public ZaloInboundStore.RouteKind kind() {
                return ZaloInboundStore.RouteKind.COMEBACK;
            }
        }

        /** Khách đã vào nhóm, trợ lý trả lời hoặc phần bảo hành đang bật. */
        record Joined(ReplyService.Subject subject) implements Route {
            @Override
            public Long customerId() {
                return subject.customerId();
            }

            @Override
            public long invitationId() {
                return subject.invitationId();
            }

            @Override
            public ZaloInboundStore.RouteKind kind() {
                return ZaloInboundStore.RouteKind.JOINED;
            }
        }

        /** Khách đã vào nhóm nhưng cả hai phần đều tắt: chỉ ghi sổ lịch sử, không gọi AI. */
        record KeepOnly(ReplyService.Subject subject) implements Route {
            @Override
            public Long customerId() {
                return subject.customerId();
            }

            @Override
            public long invitationId() {
                return subject.invitationId();
            }

            @Override
            public ZaloInboundStore.RouteKind kind() {
                return ZaloInboundStore.RouteKind.KEEP_ONLY;
            }
        }

        record Unknown() implements Route {
            @Override
            public Long customerId() {
                return null;
            }
        }
    }

    /** Định đường CHỈ ĐỌC cơ sở dữ liệu: không ghi gì, không gọi AI (ADR-0003: làn đọc không biết AI). */
    private Route routeFor(String uid) {
        Optional<Target> target = reviews.targetFor(uid);
        if (target.isPresent()) {
            return new Route.Active(target.get());
        }
        // Người không còn lời mời đang chạy: có thể là khách TỪNG TỪ CHỐI tự nhắn lại. Chỉ nhận khi phần khách quay lại không tắt, cả ở
        // chiến dịch của khách đó, và cờ từ chối còn hiệu lực.
        if (comebacks.mode() != ComebackService.Mode.OFF) {
            Optional<ComebackService.Candidate> c = comebacks.candidateFor(uid);
            if (c.isPresent() && comebacks.effective(c.get().invitationId()) != ComebackService.Mode.OFF) {
                return new Route.Comeback(c.get());
            }
        }
        // Khách ĐÃ vào nhóm (lời mời JOINED, không có cờ từ chối). Khách từng từ chối không bao giờ vào đường này.
        Optional<ReplyService.Subject> s = replies.joinedSubject(uid);
        if (s.isEmpty()) {
            return new Route.Unknown();
        }
        return replies.mode() != ReplyService.Mode.OFF || warrantyOn()
                ? new Route.Joined(s.get())
                : new Route.KeepOnly(s.get());
    }

    /**
     * Làn đọc (ADR-0003 mục 3): lưu tin và trạng thái chờ, KHÔNG gọi AI, không gọi Zalo. Người không thuộc ba nhóm được lưu thì bỏ như trước.
     * Khách đang có lời mời: ghi giờ khách lên tiếng trong cùng giao dịch, để tin nhắc dừng mà không đợi AI. Lỗi thì ném ra.
     */
    private void take(ZaloInboxReader.Inbound m) {
        Route route = routeFor(m.uid());
        if (route.customerId() == null) {
            notACustomer();
            return;
        }
        Runnable heard = route instanceof Route.Active a ? () -> reviews.noteInbound(a.target().invitationId()) : () -> {
        };
        if (m.text() == null || m.text().isBlank()) {
            heard.run(); // không có chữ để lưu hay xử lý
            return;
        }
        if (store.keep(route.customerId(), route.invitationId(), route.kind(), m, heard)) {
            // Độ trễ từ lúc cầu nối nhận tới lúc lưu (ADR-0003 mục 7). Chỉ có số tài khoản nội bộ và mili giây; số âm là đồng hồ hai máy lệch.
            log.info("DO_TRE_LUU account={} ms={}", ZaloAccountContext.current(), Duration.between(m.at(), clock.instant()).toMillis());
        }
        if (names != null) {
            names.seen(route.customerId(), m.zaloName()); // sau khi tin đã lưu xong: lỗi ghi tên không làm mất tin
        }
        if (route instanceof Route.KeepOnly) {
            notACustomer();
        }
    }

    /** Làn hiểu (ADR-0003 mục 4): xử lý tin đã lưu, mỗi khách đúng thứ tự đến. Một tin lỗi không chặn khách khác. */
    private void processWaiting() {
        for (int n = 0; n < PER_TICK; n++) {
            Optional<ZaloInboundStore.Task> next = store.due();
            if (next.isEmpty()) {
                return;
            }
            work(next.get());
        }
    }

    private void work(ZaloInboundStore.Task t) {
        if (t.attempts() >= ZaloInboundStore.MAX_ATTEMPTS) {
            giveUp(t); // các lần trước sập giữa chừng
            return;
        }
        store.claim(t);
        try {
            handle(t);
        } catch (RuntimeException e) {
            log.warn("Không xử lý được một tin riêng (lần {}): {}", t.attempts() + 1, e.getClass().getSimpleName());
            if (t.attempts() + 1 >= ZaloInboundStore.MAX_ATTEMPTS) {
                giveUp(t);
            }
            return;
        }
        store.done(t.messageId());
    }

    /** Bỏ sau nhiều lần lỗi. Khách đang có lời mời thì tạm dừng và báo người, vì chưa biết họ có xin ngừng không. */
    private void giveUp(ZaloInboundStore.Task t) {
        store.fail(t.messageId());
        cfg.log(A_INBOX, t.invitationId(), null, "XU_LY_LOI", null, "system");
        if (t.uid() == null) {
            return;
        }
        try {
            reviews.targetFor(t.uid()).ifPresent(x -> hold(x, Reason.AI_LOI, null, null, RefusalClassifier.prepare(t.text())));
        } catch (RuntimeException e) {
            log.warn("Không tạm dừng được khách của một tin lỗi: {}", e.getClass().getSimpleName());
        }
    }

    private void handle(ZaloInboundStore.Task t) {
        if (t.uid() == null) {
            throw new IllegalStateException("Lời mời không còn mã Zalo của người nhắn");
        }
        ZaloInboxReader.Inbound m = new ZaloInboxReader.Inbound(t.seq(), t.uid(), t.text(), t.at());
        Route route = routeFor(m.uid()); // định lại theo trạng thái LÚC NÀY: tin trước của cùng khách có thể đã đổi trạng thái
        if (t.attempts() > 0 && t.route() == ZaloInboundStore.RouteKind.COMEBACK && !(route instanceof Route.Comeback)) {
            return; // chạy lại sau khi cờ đã được gỡ: không trả lời thêm cho đúng tin này
        }
        if (ZaloInboxReader.Media.isPlaceholder(m.text())) {
            handleMedia(route, m, t.messageId());
            return;
        }
        switch (route) {
            case Route.Active a -> handleActive(a.target(), m, t.messageId());
            case Route.Comeback c -> handleComeback(c.candidate(), m);
            case Route.Joined j -> handleJoined(j.subject().forMessage(t.messageId()), m);
            case Route.KeepOnly k -> notACustomer();
            case Route.Unknown u -> notACustomer();
        }
    }

    /**
     * Khách gửi thứ không phải chữ: không gọi AI, không coi là từ chối, chuyển người thật. Khách từng từ chối thì chỉ ghi nhật ký:
     * không đoán được ý, giữ nguyên cờ "không nhắn nữa".
     */
    private void handleMedia(Route route, ZaloInboxReader.Inbound m, long messageId) {
        switch (route) {
            case Route.Active a -> {
                reviews.noteInbound(a.target().invitationId());
                passMedia(new ReplyService.Subject(a.target().customerId(), a.target().invitationId(), m.uid(), messageId), m);
            }
            case Route.Joined j -> passMedia(j.subject().forMessage(messageId), m);
            case Route.Comeback c -> cfg.log(A_INBOX, c.candidate().invitationId(), null, "QUAY_LAI_KHONG_PHAI_CHU", null, "system");
            case Route.KeepOnly k -> notACustomer();
            case Route.Unknown u -> notACustomer();
        }
    }

    private void passMedia(ReplyService.Subject s, ZaloInboxReader.Inbound m) {
        if (store.alreadyApplied(s.customerId(), s.messageId())) {
            return;
        }
        // Khách đang có việc bảo hành mở: ảnh thường là ảnh hàng lỗi, ghi vào đúng việc đó.
        if (warranty != null && warranty.append(s, m.text(), m.at())) {
            cfg.log(A_INBOX, s.invitationId(), null, "BAO_HANH_NHAN_VIEC", null, "system");
            return;
        }
        ReplyService.Result r = replies.handoffUnread(s, m.text(), m.at());
        cfg.log(A_INBOX, s.invitationId(), null, "TRA_LOI_" + r.name(), null, "system");
    }

    private void notACustomer() {
        cfg.log(A_INBOX, null, null, "KHONG_PHAI_KHACH", null, "system");
    }

    private void handleActive(Target t, ZaloInboxReader.Inbound m, long messageId) {
        reviews.noteInbound(t.invitationId()); // khách đã lên tiếng: các tin nhắc của chiến dịch nhiều lần gửi dừng, dù AI gắn nhãn gì
        String text = RefusalClassifier.prepare(m.text());
        if (text.isBlank()) {
            return;
        }
        Verdict v = classifier.classify(text);
        Optional<InboundSecondReader.Reading> jev = secondLook(messageId, "ACTIVE", text, v);
        switch (v.outcome()) {
            case UNAVAILABLE -> hold(t, Reason.AI_LOI, null, null, text);
            case INVALID -> hold(t, Reason.AI_SAI_KHUON, null, null, text);
            case OK -> {
                if (v.label() != Label.TU_CHOI) {
                    ReplyService.Subject subject = new ReplyService.Subject(t.customerId(), t.invitationId(), m.uid(), messageId);
                    if (tightenStop(jev, messageId)) {
                        // Jev nghe ra khách muốn ngừng nhận tin mà DeepSeek không thấy: tạm dừng và báo người (không tự ghi từ chối).
                        hold(t, Reason.AI_KHONG_CHAC, "JEV_MUON_NGUNG", jev.get().stop(), text);
                        second.markActed(messageId, InboundSecondReader.Acted.HOLD_STOP);
                        return;
                    }
                    if (tightenSafety(subject, jev, text, m)) {
                        return;
                    }
                    cfg.log(A_INBOX, t.invitationId(), null, "AI_BO_QUA", null, "system");
                    answer(subject, v, text, m);
                } else if (v.confidence() >= props.threshold()) {
                    reviews.autoRecord(t, v.label().name(), v.confidence());
                    cfg.log(A_INBOX, t.invitationId(), null, "AI_GHI_TU_CHOI", null, "system");
                } else {
                    hold(t, Reason.AI_KHONG_CHAC, v.label().name(), v.confidence(), text);
                }
            }
        }
    }

    /** Khách từng từ chối nhắn lại. Hệ thống không trả lời ở đây; tin mẫu (nếu có) do {@code ZaloWelcomeSender} gửi sau. */
    private void handleComeback(ComebackService.Candidate candidate, ZaloInboxReader.Inbound m) {
        String text = RefusalClassifier.prepare(m.text());
        if (text.isBlank()) {
            return;
        }
        Verdict v = classifier.classify(text);
        ComebackService.Result r = comebacks.handle(candidate, v, text, cfg.effectiveMode().adds(), props.comebackThreshold());
        cfg.log(A_INBOX, candidate.invitationId(), null, "QUAY_LAI_" + r.name(), null, "system");
    }

    /** Khách đã vào nhóm: AI gắn nhãn, rồi phần trả lời quyết (trả lời trong phạm vi hẹp hoặc chuyển người thật). */
    private void handleJoined(ReplyService.Subject subject, ZaloInboxReader.Inbound m) {
        String text = RefusalClassifier.prepare(m.text());
        if (!text.isBlank()) {
            Verdict v = classifier.classify(text);
            Optional<InboundSecondReader.Reading> jev = secondLook(subject.messageId(), "JOINED", text, v);
            if (v.outcome() == RefusalClassifier.Outcome.OK && v.label() != Label.TU_CHOI && tightenStop(jev, subject.messageId())
                    && !store.alreadyApplied(subject.customerId(), subject.messageId())) {
                // Khách đã vào nhóm mà Jev nghe ra "ngừng nhắn": người thật xem, trợ lý không trả lời.
                ReplyService.Result r = replies.forceHandoff(subject, ReplyService.Reason.KHACH_TU_CHOI, jev.get().stop(), text, m.at());
                cfg.log(A_INBOX, subject.invitationId(), null, "TRA_LOI_" + r.name(), null, "system");
                second.markActed(subject.messageId(), InboundSecondReader.Acted.HANDOFF_STOP);
                return;
            }
            if (v.outcome() == RefusalClassifier.Outcome.OK && v.label() != Label.TU_CHOI && tightenSafety(subject, jev, text, m)) {
                return;
            }
            answer(subject, v, text, m);
        }
    }

    /**
     * Cho Jev đọc tin (ghi lại để so với DeepSeek). Không bao giờ ném lỗi và không bao giờ đổi hành vi ở chế độ bóng.
     */
    private Optional<InboundSecondReader.Reading> secondLook(Long messageId, String route, String text, Verdict v) {
        if (second == null || messageId == null) {
            return Optional.empty();
        }
        try {
            return second.observe(messageId, route, text, v);
        } catch (RuntimeException e) {
            log.warn("Người đọc thứ hai lỗi: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /** Chỉ ở chế độ TIGHTEN, và chỉ để LÀM CHẶT HƠN: Jev không bao giờ được gỡ hay làm nhẹ một quyết định chặn của DeepSeek. */
    private boolean tightenStop(Optional<InboundSecondReader.Reading> jev, Long messageId) {
        return second != null && messageId != null && second.tightening() && jev.isPresent() && jev.get().stop() >= second.stopThreshold();
    }

    private boolean tightenSafety(ReplyService.Subject subject, Optional<InboundSecondReader.Reading> jev, String text, ZaloInboxReader.Inbound m) {
        if (second == null || subject.messageId() == null || !second.tightening() || jev.isEmpty()
                || jev.get().safety() < second.safetyThreshold() || store.alreadyApplied(subject.customerId(), subject.messageId())) {
            return false;
        }
        ReplyService.Result r = replies.forceHandoff(subject, ReplyService.Reason.NGUY_CO_AN_TOAN, jev.get().safety(), text, m.at());
        cfg.log(A_INBOX, subject.invitationId(), null, "TRA_LOI_" + r.name(), null, "system");
        second.markActed(subject.messageId(), InboundSecondReader.Acted.HANDOFF_SAFETY);
        return true;
    }

    private boolean warrantyOn() {
        return warranty != null && warranty.enabled();
    }

    /** Lỗi ở đây được ném lên để tin được thử lại; kiểm {@code alreadyApplied} để một tin không thành hai câu trả lời hay hai việc. */
    private void answer(ReplyService.Subject s, Verdict v, String text, ZaloInboxReader.Inbound m) {
        if (store.alreadyApplied(s.customerId(), s.messageId())) {
            return;
        }
        // Báo lỗi, phàn nàn: phần bảo hành lập việc cho người thật (kèm đơn đã mua), không để AI trả lời chen vào.
        if (warranty != null && warranty.take(s, v, text, m.at())) {
            cfg.log(A_INBOX, s.invitationId(), null, "BAO_HANH_NHAN_VIEC", null, "system");
            return;
        }
        ReplyService.Result r = replies.handle(s, v, text, m.at());
        cfg.log(A_INBOX, s.invitationId(), null, "TRA_LOI_" + r.name(), null, "system");
        if (r == ReplyService.Result.REACT) {
            store.requestHeart(s.messageId()); // tin không cần đáp: làn gửi sẽ thả tim vào đúng tin này, không gửi chữ
        }
    }

    private void hold(Target t, Reason reason, String label, Double confidence, String text) {
        reviews.hold(t, reason, label, confidence, text);
        cfg.log(A_INBOX, t.invitationId(), null, "AI_TAM_DUNG", reason.name(), "system");
    }

    /** Dùng cho trang quản trị. */
    public List<Reason> reasons() {
        return List.of(Reason.values());
    }
}
