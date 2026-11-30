package vn.shop.crm.zalo;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.shop.crm.common.ImportException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Màn "Lệch trạng thái" (29/11/2026): gom khách mà Zalo cho thấy khác với sổ của ADH, để người xem và quyết định. CHỈ ĐỌC từ Zalo.
 * <ul>
 *   <li><b>INVITE_GONE</b>: ADH đã gửi lời mời kết bạn, nhưng đọc ra Zalo không còn lời mời đang chờ và khách chưa thành bạn (lời mời bị thu hồi,
 *       từ chối hoặc hết hạn trên Zalo). Cần ít nhất 30 phút sau lúc gửi mới tính, tránh đọc quá sớm. Chủ dự án duyệt 29/11/2026 nút "Gửi lại lời mời"
 *       bấm tay, đúng MỘT lần cho mỗi khách (cột {@code friend_request_retry_at}), việc gửi vẫn do {@link ZaloFriendRequestSender} lo qua đủ giờ, hạn mức,
 *       khoảng nghỉ, cầu dao và tạm dừng Z223. Không bao giờ tự gửi lại.</li>
 *   <li><b>UNFRIENDED</b>: khách đã kết bạn, chưa vào nhóm, nhưng từ hai lần đọc danh sách bạn cách nhau từ một giờ trở lên đều không thấy. Chỉ báo, KHÔNG có
 *       nút gửi lại (khách chủ động hủy bạn thì không mời lại).</li>
 * </ul>
 * Rời hoặc bị xóa khỏi nhóm chưa phát hiện được vì cầu nối chưa đọc danh sách thành viên theo từng khách. "Đã xem" ẩn một lần lệch, không xóa gì.
 */
@Service
public class ZaloDrift {

    public static final String INVITE_GONE = "INVITE_GONE";
    public static final String UNFRIENDED = "UNFRIENDED";
    private static final int LIMIT = 200;

    public record Row(long id, String kind, String kindLabel, String who, String campaign, LocalDateTime since,
                      LocalDateTime lastRead, String advice, boolean canResend) {
    }

    private static final String GONE_WHERE = """
            i.status IN ('SENT', 'CLICKED') AND i.sent_channel = 'ZALO_AUTO' AND i.friend_request_outcome = 'SENT'
            AND i.friend_request_at IS NOT NULL AND i.friended_at IS NULL AND i.joined_at IS NULL AND i.expires_at > now()
            AND o.attempt_at = i.friend_request_at AND o.last_confirmed_state = 'NONE'
            AND o.last_confirmed_at >= i.friend_request_at + interval '30 minutes'
            AND NOT EXISTS (SELECT 1 FROM zalo_friend_observation_event e
                            WHERE e.account_id = i.account_id AND e.invitation_id = i.id
                              AND e.attempt_at = i.friend_request_at AND e.state = 'FRIENDS')
            AND NOT EXISTS (SELECT 1 FROM zalo_drift_ack k
                            WHERE k.invitation_id = i.id AND k.kind = 'INVITE_GONE' AND k.since = i.friend_request_at)
            """;

    /**
     * Cầu nối đã ghi nhớ lời mời này. Lần gửi thành công được ghi vào sổ chống trùng của cầu nối (mỗi người một lời mời, thu hồi KHÔNG xóa dòng
     * đó), nên nó sẽ từ chối gửi lại bằng DUPLICATE, nhiều lần như vậy làm hỏng chuỗi lỗi. ADH ghi nhớ cùng việc ở {@code zalo_msg_log} (outcome OK).
     */
    static final String BRIDGE_REMEMBERS = """
            EXISTS (SELECT 1 FROM zalo_msg_log m WHERE m.kind = 'FRIEND' AND m.ref_id = i.id
                    AND m.account_id = i.account_id AND m.outcome = 'OK')""";

    private static final String UNFRIENDED_WHERE = """
            i.friended_at IS NOT NULL AND i.joined_at IS NULL AND p.missing_checks >= 2 AND p.missing_since <= now() - interval '1 hour'
            AND NOT EXISTS (SELECT 1 FROM zalo_drift_ack k
                            WHERE k.invitation_id = i.id AND k.kind = 'UNFRIENDED' AND k.since = p.missing_since)
            """;

    private final JdbcClient jdbc;
    private final ZaloMessageService messages;
    private final Clock clock;

    public ZaloDrift(JdbcClient jdbc, ZaloMessageService messages, Clock clock) {
        this.jdbc = jdbc;
        this.messages = messages;
        this.clock = clock;
    }

    /** Số lần lệch chưa xem của tài khoản đang chọn. */
    public long count() {
        long account = ZaloAccountContext.current();
        return jdbc.sql("""
                SELECT (SELECT count(*) FROM invitation i JOIN zalo_friend_observation o
                            ON o.account_id = i.account_id AND o.invitation_id = i.id
                        WHERE i.account_id = :a AND %s)
                     + (SELECT count(*) FROM invitation i JOIN zalo_friend_presence p
                            ON p.account_id = i.account_id AND p.invitation_id = i.id
                        WHERE i.account_id = :a AND %s)
                """.formatted(GONE_WHERE, UNFRIENDED_WHERE)).param("a", account).query(Long.class).single();
    }

    public List<Row> rows() {
        long account = ZaloAccountContext.current();
        List<Row> gone = jdbc.sql("""
                SELECT i.id, c.name, c.phone, camp.name AS campaign, i.friend_request_at, o.last_confirmed_at,
                       (i.friend_request_retry_at IS NULL AND i.inbound_at IS NULL AND i.status = 'SENT'
                        AND NOT (%s) AND NOT %s) AS can_resend, i.friend_request_retry_at IS NOT NULL AS retried,
                       %s AS remembered
                FROM invitation i JOIN customer c ON c.id = i.customer_id
                JOIN invitation_campaign camp ON camp.id = i.campaign_id
                JOIN zalo_friend_observation o ON o.account_id = i.account_id AND o.invitation_id = i.id
                WHERE i.account_id = :a AND %s ORDER BY i.friend_request_at, i.id LIMIT :n
                """.formatted(ManualAttention.INCOMPLETE_DISPATCH, BRIDGE_REMEMBERS, BRIDGE_REMEMBERS, GONE_WHERE))
                .param("a", account).param("n", LIMIT)
                .query((rs, n) -> {
                    boolean retried = rs.getBoolean("retried");
                    boolean remembered = rs.getBoolean("remembered");
                    return new Row(rs.getLong("id"), INVITE_GONE, "Zalo không còn lời mời kết bạn",
                            ManualAttention.who(rs.getString("name"), rs.getString("phone")), rs.getString("campaign"),
                            ManualAttention.localTime(rs.getObject("friend_request_at", OffsetDateTime.class)),
                            ManualAttention.localTime(rs.getObject("last_confirmed_at", OffsetDateTime.class)),
                            retried ? "Đã gửi lại một lần rồi, ADH không gửi thêm. Nếu cần, hãy kết bạn tay trên Zalo."
                                    : remembered ? "Khách chưa thành bạn và lời mời không còn chờ. Cầu nối đã ghi nhớ lời mời này nên sẽ từ chối gửi lại "
                                            + "(báo DUPLICATE), vì vậy ADH không xếp gửi lại. Nếu cần, hãy kết bạn tay trên Zalo rồi bấm Đã xem."
                                    : "Khách chưa thành bạn và lời mời không còn chờ. Có thể bấm gửi lại đúng một lần.",
                            rs.getBoolean("can_resend"));
                }).list();
        List<Row> unfriended = jdbc.sql("""
                SELECT i.id, c.name, c.phone, camp.name AS campaign, p.missing_since, p.checked_at
                FROM invitation i JOIN customer c ON c.id = i.customer_id
                JOIN invitation_campaign camp ON camp.id = i.campaign_id
                JOIN zalo_friend_presence p ON p.account_id = i.account_id AND p.invitation_id = i.id
                WHERE i.account_id = :a AND %s ORDER BY p.missing_since, i.id LIMIT :n
                """.formatted(UNFRIENDED_WHERE)).param("a", account).param("n", LIMIT)
                .query((rs, n) -> new Row(rs.getLong("id"), UNFRIENDED, "Khách không còn trong danh sách bạn",
                        ManualAttention.who(rs.getString("name"), rs.getString("phone")), rs.getString("campaign"),
                        ManualAttention.localTime(rs.getObject("missing_since", OffsetDateTime.class)),
                        ManualAttention.localTime(rs.getObject("checked_at", OffsetDateTime.class)),
                        "Khách đã kết bạn nhưng giờ không thấy trong danh sách bạn (có thể đã hủy bạn). ADH không mời lại; "
                                + "chỉ xem rồi bấm Đã xem.", false)).list();
        List<Row> all = new java.util.ArrayList<>(gone);
        all.addAll(unfriended);
        return all;
    }

    /** Xếp lại lời mời kết bạn về hàng chờ, đúng MỘT lần cho mỗi khách. Không gọi Zalo ở đây. */
    @Transactional
    public void resend(long invitationId, String by) {
        long account = accountOf(invitationId);
        jdbc.sql("SELECT id FROM invitation WHERE id = :id FOR UPDATE").param("id", invitationId).query(Long.class).optional();
        int n = jdbc.sql("""
                UPDATE invitation i SET friend_request_at = NULL, friend_request_outcome = NULL, friend_request_retry_at = :now
                WHERE i.id = :id AND i.account_id = :a AND i.status = 'SENT' AND i.friend_request_retry_at IS NULL
                  AND i.inbound_at IS NULL AND NOT (%s) AND NOT %s
                  AND EXISTS (SELECT 1 FROM zalo_friend_observation o WHERE o.account_id = i.account_id
                              AND o.invitation_id = i.id AND %s)
                """.formatted(ManualAttention.INCOMPLETE_DISPATCH, BRIDGE_REMEMBERS, GONE_WHERE))
                .param("id", invitationId).param("a", account).param("now", OffsetDateTime.now(clock)).update();
        if (n == 0) {
            throw new ImportException("Không thể xếp gửi lại. Có thể lời mời đã được gửi lại một lần, khách đã thành bạn, kết quả đối chiếu đã đổi, "
                    + "hoặc cầu nối đã ghi nhớ lời mời này nên sẽ từ chối gửi lại. Hãy kết bạn tay trên Zalo.");
        }
        ZaloAccountContext.run(account, () -> messages.audit("GUI_LAI_KET_BAN_LECH", invitationId, by));
    }

    /** Ẩn một lần lệch đã xem. Lần lệch mới (lời mời mới hoặc đợt thiếu mặt mới) sẽ hiện lại. */
    @Transactional
    public void acknowledge(long invitationId, String kind, String by) {
        long account = accountOf(invitationId);
        int n;
        if (INVITE_GONE.equals(kind)) {
            n = jdbc.sql("""
                    INSERT INTO zalo_drift_ack (invitation_id, kind, since, acked_by)
                    SELECT i.id, 'INVITE_GONE', i.friend_request_at, :by FROM invitation i
                    WHERE i.id = :id AND i.account_id = :a AND i.friend_request_at IS NOT NULL
                    ON CONFLICT DO NOTHING
                    """).param("id", invitationId).param("a", account).param("by", by).update();
        } else if (UNFRIENDED.equals(kind)) {
            n = jdbc.sql("""
                    INSERT INTO zalo_drift_ack (invitation_id, kind, since, acked_by)
                    SELECT p.invitation_id, 'UNFRIENDED', p.missing_since, :by FROM zalo_friend_presence p
                    WHERE p.invitation_id = :id AND p.account_id = :a AND p.missing_since IS NOT NULL
                    ON CONFLICT DO NOTHING
                    """).param("id", invitationId).param("a", account).param("by", by).update();
        } else {
            throw new ImportException("Loại lệch trạng thái không hợp lệ.");
        }
        if (n == 1) {
            ZaloAccountContext.run(account, () -> messages.audit("DA_XEM_LECH", invitationId, by));
        }
    }

    private long accountOf(long invitationId) {
        return jdbc.sql("SELECT account_id FROM invitation WHERE id = :id").param("id", invitationId)
                .query(Long.class).optional().orElseThrow(() -> new ImportException("Không tìm thấy khách cần xử lý này."));
    }
}
