package vn.shop.crm.zalo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.contact.ContactService;
import vn.shop.crm.safety.TestMode;
import vn.shop.crm.send.SendService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Đối chiếu Tin 1 "không rõ đã gửi chưa" với LỊCH SỬ tin đã gửi trên Zalo (29/11/2026, chủ shop duyệt). CHỈ ĐỌC từ Zalo: hỏi cầu nối xem trong khoảng giờ gửi
 * có tin do chính tài khoản phụ gửi không (cầu nối không trả nội dung hay mã người). Có tin thì khách được coi là ĐÃ nhận Tin 1 (trạng thái SENT, các bước sau chạy
 * như thường); đọc đủ lịch sử mà không thấy thì ghi NONE, lúc đó mới được xếp gửi lại MỘT lần ({@link ManualAttention#retryInvite}); chưa đọc tới khoảng giờ đó thì UNREADABLE
 * và không gửi lại. Tự chạy định kỳ (mỗi 20 phút mỗi tài khoản, cầu nối còn trần mỗi giờ). Tự xếp gửi lại sau khi thấy NONE chỉ khi công tắc {@link #AUTO_RETRY} bật (TẮT mặc định).
 * Không gửi gì ở đây, không đổi số điện thoại, không xóa gì.
 */
@Service
public class Tin1HistoryCheck implements ZaloTickHook {

    private static final Logger log = LoggerFactory.getLogger(Tin1HistoryCheck.class);

    /** Công tắc dùng chung: tự xếp gửi lại Tin 1 cho khách đã đối chiếu mà chưa có tin nào. Tắt mặc định. */
    public static final String AUTO_RETRY = "zalo.tin1.auto_retry";
    /** Mốc lần đối chiếu tự động kế tiếp (riêng từng tài khoản nhờ tiền tố zalo.auto.). */
    private static final String NEXT_AT = "zalo.auto.tin1_history_next_at";
    private static final Duration TICK_GAP = Duration.ofMinutes(20);
    private static final Duration FAIL_GAP = Duration.ofMinutes(40);
    private static final Duration UNREADABLE_GAP = Duration.ofHours(1);
    /** Tin 1 đi sau khi giành chỗ, bộ nối chờ tối đa 90 giây. Cửa sổ dài hơn khoảng nghỉ 120 giây giữa hai khách nên {@link #contested} loại trường hợp nhầm tin của khách kế bên. */
    private static final Duration BEFORE = Duration.ofSeconds(10);
    /** Chờ tối đa 90 giây ở cầu nối cộng khoảng nghỉ giữa các phần tin và dư: tin có thể tới muộn sau lúc ghi sent_at. */
    private static final Duration AFTER = Duration.ofSeconds(150);
    private static final int LIMIT = 50;

    public record Outcome(boolean ok, String code, int sent, int none, int unreadable) {
        static Outcome failed(String code) {
            return new Outcome(false, code, 0, 0, 0);
        }
    }

    private record Row(long id, long campaignId, long customerId, String phone, String template, OffsetDateTime sentAt) {
    }

    private final JdbcClient jdbc;
    private final ZaloLink link;
    private final AppSettings settings;
    private final ZaloAutoSettings auto;
    private final TestMode testMode;
    private final SendService sends;
    private final ContactService contacts;
    private final ZaloMessageService messages;
    private final Clock clock;

    public Tin1HistoryCheck(JdbcClient jdbc, ZaloLink link, AppSettings settings, ZaloAutoSettings auto, TestMode testMode,
                            SendService sends, ContactService contacts, ZaloMessageService messages, Clock clock) {
        this.jdbc = jdbc;
        this.link = link;
        this.settings = settings;
        this.auto = auto;
        this.testMode = testMode;
        this.sends = sends;
        this.contacts = contacts;
        this.messages = messages;
        this.clock = clock;
    }

    public boolean autoRetry() {
        return settings.flag(AUTO_RETRY);
    }

    public void setAutoRetry(boolean on, String by) {
        settings.set(AUTO_RETRY, Boolean.toString(on), by);
        messages.audit(on ? "TU_GUI_LAI_TIN_1_BAT" : "TU_GUI_LAI_TIN_1_TAT", 0, by);
    }

    @Override
    public void tick() {
        if (!auto.props().enabled() || auto.tripped() || settings.paused() || !testMode.live()) {
            return;
        }
        String key = ZaloAccountContext.settingKey(NEXT_AT);
        Instant now = clock.instant();
        if (settings.get(key).map(Instant::parse).map(next -> now.isBefore(next)).orElse(false)) {
            return;
        }
        if (pending(null) == 0) {
            settings.set(key, now.plus(TICK_GAP).toString(), "system");
            if (autoRetry()) {
                requestRetries("tự động");
            }
            return;
        }
        Outcome r;
        try {
            r = check(null);
        } catch (RuntimeException e) {
            log.warn("Đối chiếu Tin 1 không rõ gặp lỗi: {}", e.getClass().getSimpleName());
            r = Outcome.failed("LOI");
        }
        settings.set(key, now.plus(r.ok() ? TICK_GAP : FAIL_GAP).toString(), "system");
        if (autoRetry()) {
            requestRetries("tự động");
        }
    }

    /** Công tắc bật thì xếp gửi lại cho khách đã đối chiếu NONE (mỗi khách một lần); việc gửi vẫn do cổng gửi chung lo, từng khách một. */
    private void requestRetries(String by) {
        List<Long> ids = jdbc.sql("""
                        UPDATE invitation i SET tin1_retry_requested_at = :now, tin1_retry_by = :by
                        WHERE\s""" + ZaloAccountContext.sql("i.account_id")
                        + " AND EXISTS (SELECT 1 FROM invitation_campaign k WHERE k.id = i.campaign_id AND k.auto_send_approved_at IS NOT NULL) AND " + ManualAttention.RETRY_INVITE_ELIGIBLE + " RETURNING i.id")
                .param("now", OffsetDateTime.now(clock)).param("by", by).query(Long.class).list();
        ids.forEach(id -> messages.audit("GUI_LAI_TIN_1_KHONG_RO", id, by));
    }

    private static final String PENDING_WHERE = """
            i.status = 'FAILED' AND i.sent_channel = 'ZALO_AUTO' AND i.sent_at IS NOT NULL AND i.last_error LIKE 'Không rõ tin đã gửi chưa%'
            AND i.last_error NOT LIKE '%Z122%' AND i.last_error NOT LIKE '%Z212%' AND i.last_error NOT LIKE '%NOT_FOUND%'
            AND i.tin1_retry_requested_at IS NULL AND i.tin1_blocked_at IS NULL
            AND i.friended_at IS NULL AND i.joined_at IS NULL AND i.inbound_at IS NULL AND i.zalo_uid IS NULL
            AND EXISTS (SELECT 1 FROM invitation_touch t WHERE t.invitation_id = i.id AND t.step_no = 1 AND t.outcome = 'UNKNOWN')
            AND NOT EXISTS (SELECT 1 FROM invitation_touch t2 WHERE t2.invitation_id = i.id AND t2.step_no > 1)
            AND (i.tin1_history_state IS NULL OR (i.tin1_history_state = 'UNREADABLE' AND i.tin1_history_checked_at < :stale))
            """;

    /** Số khách của tài khoản hiện tại (và chiến dịch, nếu có) còn cần đối chiếu. */
    public long pending(Long campaignId) {
        return jdbc.sql("SELECT count(*) FROM invitation i JOIN customer c ON c.id = i.customer_id WHERE " + PENDING_WHERE
                        + (campaignId == null ? "" : " AND i.campaign_id = " + campaignId.longValue()) + testMode.onlyTestSql("c.phone")
                        + " AND " + ZaloAccountContext.sql("i.account_id"))
                .param("stale", OffsetDateTime.now(clock).minus(UNREADABLE_GAP)).query(Long.class).single();
    }

    /** Số khách của chiến dịch (mọi tài khoản) còn cần đối chiếu, để hiện nút. */
    public long pendingInCampaign(long campaignId) {
        return jdbc.sql("SELECT count(*) FROM invitation i JOIN customer c ON c.id = i.customer_id WHERE " + PENDING_WHERE
                        + " AND i.campaign_id = :c" + testMode.onlyTestSql("c.phone"))
                .param("stale", OffsetDateTime.now(clock).minus(UNREADABLE_GAP)).param("c", campaignId).query(Long.class).single();
    }

    /** Bấm tay ở tab "Cần xử lý tay": đối chiếu cho từng tài khoản có khách "không rõ" của chiến dịch. Chỉ đọc. */
    public Outcome checkCampaign(long campaignId, String by) {
        List<Long> accounts = jdbc.sql("SELECT DISTINCT i.account_id FROM invitation i WHERE i.campaign_id = :c AND i.status = 'FAILED' ORDER BY 1")
                .param("c", campaignId).query(Long.class).list();
        int sent = 0;
        int none = 0;
        int unreadable = 0;
        String failure = null;
        for (long account : accounts) {
            Outcome r = ZaloAccountContext.call(account, () -> check(campaignId));
            if (!r.ok()) {
                failure = failure == null ? r.code() : failure;
                continue;
            }
            sent += r.sent();
            none += r.none();
            unreadable += r.unreadable();
        }
        messages.audit("DOI_CHIEU_TIN_1_KHONG_RO", campaignId, by);
        return failure != null && sent + none + unreadable == 0 ? Outcome.failed(failure) : new Outcome(true, failure, sent, none, unreadable);
    }

    /** Đối chiếu tối đa 50 khách của tài khoản hiện tại. Không gửi gì. */
    Outcome check(Long campaignId) {
        List<Row> rows = jdbc.sql("SELECT i.id, i.campaign_id, i.customer_id, c.phone, k.message_template, i.sent_at FROM invitation i "
                        + "JOIN customer c ON c.id = i.customer_id JOIN invitation_campaign k ON k.id = i.campaign_id WHERE " + PENDING_WHERE
                        + (campaignId == null ? "" : " AND i.campaign_id = " + campaignId.longValue()) + testMode.onlyTestSql("c.phone")
                        + " AND " + ZaloAccountContext.sql("i.account_id") + " ORDER BY i.id LIMIT " + LIMIT)
                .param("stale", OffsetDateTime.now(clock).minus(UNREADABLE_GAP))
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getLong("campaign_id"), rs.getLong("customer_id"), rs.getString("phone"),
                        rs.getString("message_template"), rs.getObject("sent_at", OffsetDateTime.class))).list();
        if (rows.isEmpty()) {
            return new Outcome(true, null, 0, 0, 0);
        }
        List<ZaloGateway.SentWindow> windows = new ArrayList<>();
        for (Row r : rows) {
            windows.add(new ZaloGateway.SentWindow(r.id(), r.sentAt().toInstant().minus(BEFORE), r.sentAt().toInstant().plus(AFTER)));
        }
        ZaloGateway.SentHistory h = link.sentHistory(windows);
        if (!h.ok()) {
            return Outcome.failed(h.code() == null ? "FAILED" : h.code());
        }
        Set<Long> found = new HashSet<>(h.found());
        int sent = 0;
        int none = 0;
        int unreadable = 0;
        for (Row r : rows) {
            if (found.contains(r.id())) {
                if (contested(r)) {
                    // Lịch sử chỉ biết "có tin tự gửi trong khoảng giờ", không biết tin của khách nào: có tin khác gần giờ đó thì không dám kết luận.
                    unreadable += mark(r, "UNREADABLE");
                } else if (markDelivered(r)) {
                    sent++;
                }
            } else if (h.covers(r.id())) {
                none += mark(r, "NONE");
            } else {
                unreadable += mark(r, "UNREADABLE");
            }
        }
        messages.audit("DOI_CHIEU_TIN_1_XONG", rows.size(), "system");
        return new Outcome(true, unreadable == 0 ? null : "INCOMPLETE", sent, none, unreadable);
    }

    /**
     * Có lần gửi KHÁC của cùng tài khoản (sổ gửi, hoặc lần gửi Tin 1 của khách khác) rơi vào cửa sổ giờ của khách này không. Bộ nối chỉ trả "có tin tự gửi
     * trong cửa sổ" chứ không biết tin tới khách nào, nên chỉ khi cửa sổ không dính lần gửi nào khác thì mới coi tin đó là của khách này.
     */
    private boolean contested(Row r) {
        OffsetDateTime from = r.sentAt().minus(BEFORE);
        OffsetDateTime to = r.sentAt().plus(AFTER);
        Long others = jdbc.sql("SELECT (SELECT count(*) FROM zalo_msg_log l WHERE " + ZaloAccountContext.sql("l.account_id")
                        + " AND l.at BETWEEN :from AND :to AND NOT (l.kind = 'INVITE' AND l.ref_id = :id))"
                        + " + (SELECT count(*) FROM invitation o WHERE " + ZaloAccountContext.sql("o.account_id")
                        + " AND o.id <> :id AND o.sent_at BETWEEN :from AND :to)")
                .param("from", from).param("to", to).param("id", r.id()).query(Long.class).single();
        return others != null && others > 0;
    }

    private int mark(Row r, String state) {
        return jdbc.sql("""
                        UPDATE invitation SET tin1_history_state = :s, tin1_history_checked_at = :at
                        WHERE id = :id AND status = 'FAILED' AND tin1_retry_requested_at IS NULL""")
                .param("s", state).param("at", OffsetDateTime.now(clock)).param("id", r.id()).update();
    }

    /** Lịch sử Zalo có tin của tài khoản phụ trong khoảng giờ gửi: coi như Tin 1 đã tới khách, để kết bạn, nhóm và tin nhắc chạy như bình thường. */
    private boolean markDelivered(Row r) {
        int n = jdbc.sql("""
                        UPDATE invitation SET status = 'SENT', last_error = NULL, tin1_history_state = 'SENT', tin1_history_checked_at = :at
                        WHERE id = :id AND status = 'FAILED' AND tin1_retry_requested_at IS NULL""")
                .param("at", OffsetDateTime.now(clock)).param("id", r.id()).update();
        if (n == 0) {
            return false;
        }
        jdbc.sql("""
                        INSERT INTO invitation_touch (invitation_id, step_no, sent_at, outcome) VALUES (:id, 1, :at, 'SENT')
                        ON CONFLICT (invitation_id, step_no) DO UPDATE SET outcome = 'SENT'""")
                .param("id", r.id()).param("at", r.sentAt()).update();
        sends.recordExternal(r.id(), r.campaignId(), r.customerId(), r.phone(), ZaloInviteSender.CHANNEL, "SENT",
                "Tin 1 đã tới khách (đối chiếu lịch sử Zalo, lần gửi trước không rõ kết quả)", r.template());
        contacts.event(r.customerId(), r.phone(), "INVITATION_SENT", "Tin 1 đã tới (đối chiếu lịch sử Zalo)");
        return true;
    }
}
