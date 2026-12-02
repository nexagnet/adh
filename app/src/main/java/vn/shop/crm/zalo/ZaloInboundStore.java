package vn.shop.crm.zalo;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.shop.crm.safety.TestMode;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * Tin khách nhắn tới đang chờ xử lý (ADR-0003 mục 3 và 4). Chữ nằm ở {@code zalo_message}; bảng {@code zalo_inbound_task} chỉ giữ trạng thái.
 * Tin và trạng thái ghi trong MỘT giao dịch, lỗi thì ném ra để bên đọc không tăng con trỏ. Lớp này không gọi AI và không gọi Zalo.
 */
@Service
public class ZaloInboundStore {

    /** Đường xử lý lúc lưu, khớp ràng buộc CHECK của bảng. */
    enum RouteKind { ACTIVE, COMEBACK, JOINED, KEEP_ONLY }

    /** Số lần xử lý tối đa cho một tin trước khi bỏ và báo người. */
    static final int MAX_ATTEMPTS = 5;

    /** Một tin đến hạn xử lý. {@code uid} là null khi lời mời không còn mã Zalo đó. */
    record Task(long messageId, long invitationId, RouteKind route, int attempts, long seq, String uid, String text, Instant at) {
    }

    /**
     * Khách có tin hệ thống không xử lý được, đang bị chốt không gửi gì (ADR-0003 mục 5.1), chờ người xem.
     * {@code since} là giờ Việt Nam của tin cũ nhất trong số đó.
     */
    public record Stuck(long customerId, long accountId, String customerName, int messages, java.time.LocalDateTime since) {
    }

    /** Tin kẹt: đã bỏ sau khi thử hết số lần, hoặc còn chờ quá 30 phút (đường xử lý đang tắt). */
    private static final String STUCK = "(gt.state = 'FAILED' OR (gt.state = 'PENDING' AND gt.created_at < now() - interval '30 minutes'))";

    private static final String HELD_ELSEWHERE =
            "EXISTS (SELECT 1 FROM refusal_review r WHERE r.customer_id = gm.customer_id AND r.state = 'HELD')";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ZaloMessageJournal journal;
    private final TestMode testMode;

    public ZaloInboundStore(JdbcClient jdbc, TransactionTemplate tx, ZaloMessageJournal journal, TestMode testMode) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.journal = journal;
        this.testMode = testMode;
    }

    /** Khách đang bị chốt vì tin kẹt. Khách đã nằm ở mục "Nghi từ chối" thì xử lý ở đó, không liệt kê lần nữa. */
    public java.util.List<Stuck> stuck() {
        return jdbc.sql("SELECT gm.customer_id, max(gm.account_id) AS account_id, max(c.name) AS name, count(*) AS n, min(gm.at) AS since "
                        + "FROM zalo_inbound_task gt JOIN zalo_message gm ON gm.id = gt.message_id JOIN customer c ON c.id = gm.customer_id "
                        + "WHERE " + STUCK + " AND NOT " + HELD_ELSEWHERE + " GROUP BY gm.customer_id ORDER BY min(gm.at)")
                .query((rs, n) -> new Stuck(rs.getLong("customer_id"), rs.getLong("account_id"), rs.getString("name"), rs.getInt("n"),
                        rs.getObject("since", OffsetDateTime.class).atZoneSameInstant(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDateTime()))
                .list();
    }

    public long stuckCount() {
        return jdbc.sql("SELECT count(DISTINCT gm.customer_id) FROM zalo_inbound_task gt JOIN zalo_message gm ON gm.id = gt.message_id WHERE "
                + STUCK + " AND NOT " + HELD_ELSEWHERE).query(Long.class).single();
    }

    /** Người thật đã xem tin của khách này: đóng các tin kẹt nên chốt mở. Tin mới vừa tới vẫn được xử lý như thường. */
    public int seen(long customerId) {
        return jdbc.sql("UPDATE zalo_inbound_task gt SET state = 'DONE', updated_at = now() FROM zalo_message gm "
                        + "WHERE gm.id = gt.message_id AND gm.customer_id = :c AND " + STUCK)
                .param("c", customerId).update();
    }

    /**
     * Lưu một tin và trạng thái của nó. {@code alsoWrite} chạy trong cùng giao dịch (ví dụ ghi giờ khách lên tiếng).
     *
     * @return true khi đây là lần đầu tin này được ghi
     */
    boolean keep(long customerId, long invitationId, RouteKind route, ZaloInboxReader.Inbound m, Runnable alsoWrite) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            ZaloMessageJournal.Kept kept = journal.keepIn(customerId, m.text(), m.at(), m.seq());
            jdbc.sql("""
                            INSERT INTO zalo_inbound_task (message_id, account_id, invitation_id, route, uid_column, state)
                            SELECT :m, :acct, i.id, :r, CASE WHEN i.zalo_target_uid = :u THEN 'TARGET' ELSE 'UID' END, :s
                            FROM invitation i WHERE i.id = :i
                            ON CONFLICT (message_id) DO NOTHING""")
                    .param("m", kept.id()).param("acct", ZaloAccountContext.current()).param("r", route.name()).param("u", m.uid())
                    .param("s", route == RouteKind.KEEP_ONLY ? "DONE" : "PENDING").param("i", invitationId).update();
            alsoWrite.run();
            return kept.added();
        }));
    }

    /**
     * Tin đến hạn sớm nhất của tài khoản đang làm việc. Mỗi khách xử lý đúng thứ tự đến: còn tin cũ hơn đang chờ (kể cả đang đợi thử lại) thì
     * tin sau chưa được lấy. Chế độ thử: chỉ khách thuộc số thử.
     *
     * <p>Làn gửi chạy song song: câu trả lời cho khách đó đang gửi dở thì tin mới CHỜ, nếu không phần trả lời thấy "đang gửi" sẽ bỏ qua tin.
     * Giới hạn 5 phút để một lần gửi sập giữa chừng không giữ khách mãi.
     */
    Optional<Task> due() {
        String sql = """
                SELECT t.message_id, t.invitation_id, t.route, t.attempts, m.bridge_seq, m.body, m.at,
                       CASE WHEN t.uid_column = 'TARGET' THEN i.zalo_target_uid ELSE i.zalo_uid END AS uid
                FROM zalo_inbound_task t
                JOIN zalo_message m ON m.id = t.message_id
                JOIN invitation i ON i.id = t.invitation_id
                WHERE t.state = 'PENDING' AND t.next_attempt_at <= now()
                  AND NOT EXISTS (SELECT 1 FROM zalo_inbound_task e JOIN zalo_message em ON em.id = e.message_id
                                  WHERE e.state = 'PENDING' AND e.account_id = t.account_id AND em.customer_id = m.customer_id
                                    AND e.message_id < t.message_id)
                  AND NOT EXISTS (SELECT 1 FROM reply_draft d
                                  WHERE d.account_id = t.account_id AND d.customer_id = m.customer_id AND d.state = 'SENDING'
                                    AND d.updated_at > now() - interval '5 minutes')
                """
                + " AND " + ZaloAccountContext.sql("t.account_id") + testMode.onlyTestCustomerSql("m.customer_id")
                + " ORDER BY t.message_id LIMIT 1";
        return jdbc.sql(sql)
                .query((rs, n) -> new Task(rs.getLong("message_id"), rs.getLong("invitation_id"), RouteKind.valueOf(rs.getString("route")),
                        rs.getInt("attempts"), rs.getLong("bridge_seq"), rs.getString("uid"), rs.getString("body"),
                        rs.getObject("at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    /** Một yêu cầu thả tim lấy ra cho làn gửi. {@code uid} là null khi lời mời không còn mã Zalo đó. */
    record Heart(long invitationId, long seq, String uid, String invitationStatus) {
    }

    /** Làn hiểu để lại yêu cầu thả tim vào đúng tin này (ADR-0003 mục 6). */
    void requestHeart(long messageId) {
        jdbc.sql("UPDATE zalo_inbound_task SET heart = 'WAITING', updated_at = now() WHERE message_id = :m AND heart IS NULL")
                .param("m", messageId).update();
    }

    /** Lấy MỘT yêu cầu thả tim cũ nhất của tài khoản đang làm việc, đánh dấu đã làm TRƯỚC khi gọi Zalo: không bao giờ làm lại. */
    Optional<Heart> takeHeart() {
        String sql = """
                UPDATE zalo_inbound_task t SET heart = 'TRIED', updated_at = now()
                FROM zalo_message m, invitation i
                WHERE m.id = t.message_id AND i.id = t.invitation_id AND t.heart = 'WAITING'
                  AND t.message_id = (SELECT min(message_id) FROM zalo_inbound_task WHERE heart = 'WAITING' AND """
                + " " + ZaloAccountContext.sql() + """
                )
                RETURNING t.invitation_id, m.bridge_seq,
                          CASE WHEN t.uid_column = 'TARGET' THEN i.zalo_target_uid ELSE i.zalo_uid END AS uid, i.status
                """;
        return jdbc.sql(sql)
                .query((rs, n) -> new Heart(rs.getLong("invitation_id"), rs.getLong("bridge_seq"), rs.getString("uid"), rs.getString("status")))
                .optional();
    }

    /** Ghi nhận bắt đầu một lần xử lý TRƯỚC khi làm: sập giữa chừng vẫn được đếm. Lần sau cách 1, 2, 4, 8 phút. */
    void claim(Task t) {
        jdbc.sql("""
                        UPDATE zalo_inbound_task SET attempts = attempts + 1, next_attempt_at = now() + make_interval(mins => :d), updated_at = now()
                        WHERE message_id = :m AND state = 'PENDING'""")
                .param("d", 1 << Math.min(t.attempts(), MAX_ATTEMPTS)).param("m", t.messageId()).update();
    }

    void done(long messageId) {
        finish(messageId, "DONE");
    }

    void fail(long messageId) {
        finish(messageId, "FAILED");
    }

    private void finish(long messageId, String state) {
        jdbc.sql("UPDATE zalo_inbound_task SET state = :s, updated_at = now() WHERE message_id = :m")
                .param("s", state).param("m", messageId).update();
    }

    /** Tin này (hoặc tin mới hơn của cùng khách) đã được ghi vào một việc trả lời hay bảo hành: chạy lại không được tạo thêm. */
    boolean alreadyApplied(long customerId, long messageId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM reply_draft WHERE account_id = :acct AND customer_id = :c AND last_message_id >= :m)
                            OR EXISTS (SELECT 1 FROM warranty_case WHERE account_id = :acct AND customer_id = :c AND last_message_id >= :m)""")
                .param("acct", ZaloAccountContext.current()).param("c", customerId).param("m", messageId)
                .query(Boolean.class).single();
    }
}
