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
                """
                + " AND " + ZaloAccountContext.sql("t.account_id") + testMode.onlyTestCustomerSql("m.customer_id")
                + " ORDER BY t.message_id LIMIT 1";
        return jdbc.sql(sql)
                .query((rs, n) -> new Task(rs.getLong("message_id"), rs.getLong("invitation_id"), RouteKind.valueOf(rs.getString("route")),
                        rs.getInt("attempts"), rs.getLong("bridge_seq"), rs.getString("uid"), rs.getString("body"),
                        rs.getObject("at", OffsetDateTime.class).toInstant()))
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
