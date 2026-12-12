package vn.shop.crm.inbox;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.ai.decision.JevProperties;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Cảnh báo nguy cơ an toàn pin (D24, ý 5): tin khách mà Jev nghe ra có nhắc pin hoặc thiết bị nóng bất thường, phồng, khét, chập, cháy
 * (xác suất từ {@link JevProperties#safetyThreshold()}) hiện thành MỘT cảnh báo đỏ cho tới khi người thật bấm "Đã xem".
 *
 * <p>CHỈ ĐỌC dữ liệu đã có ({@code inbox_second_reading}, do chế độ SHADOW hoặc TIGHTEN ghi): không gọi Jev thêm, không gửi gì cho khách, không đổi
 * trạng thái khách hay chiến dịch, không tự trả lời. Việc duy nhất ghi là giờ người bấm "Đã xem". Chạy cả ở chế độ SHADOW để cảnh báo không phụ
 * thuộc việc đã bật TIGHTEN hay chưa. Không có chữ khách ở đây: người xem đọc tin gốc ở trang lịch sử tin nhắn.
 */
@Service
public class SafetyWatch {

    /** Cảnh báo cũ hơn chừng này ngày không còn nhắc nữa (tin cũ, đã quá lâu để xử lý ngay). */
    public static final int DAYS = 14;

    /** Một cảnh báo. {@code readingId} là mã dòng đọc lần hai, dùng để bấm "Đã xem". */
    public record Alert(long readingId, long customerId, long accountId, String customerName, OffsetDateTime at, double probability) {
    }

    private final JdbcClient jdbc;
    private final JevProperties props;

    public SafetyWatch(JdbcClient jdbc, JevProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    /** Cảnh báo chưa xem, tin mới nhất trước. */
    public List<Alert> open() {
        return jdbc.sql("""
                        SELECT r.id, m.customer_id, m.account_id, c.name, m.at, r.p_safety
                        FROM inbox_second_reading r
                          JOIN zalo_message m ON m.id = r.message_id
                          JOIN customer c ON c.id = m.customer_id
                        WHERE r.p_safety >= :t AND r.safety_acked_at IS NULL AND m.at > now() - make_interval(days => :d)
                        ORDER BY m.at DESC LIMIT 50""")
                .param("t", props.safetyThreshold()).param("d", DAYS)
                .query((rs, n) -> new Alert(rs.getLong("id"), rs.getLong("customer_id"), rs.getLong("account_id"), rs.getString("name"),
                        rs.getObject("at", OffsetDateTime.class), rs.getDouble("p_safety")))
                .list();
    }

    public long openCount() {
        return jdbc.sql("""
                        SELECT count(*) FROM inbox_second_reading r JOIN zalo_message m ON m.id = r.message_id
                        WHERE r.p_safety >= :t AND r.safety_acked_at IS NULL AND m.at > now() - make_interval(days => :d)""")
                .param("t", props.safetyThreshold()).param("d", DAYS).query(Long.class).single();
    }

    /** Mã các cảnh báo đang mở, cho kênh báo ngoài (chỉ mã, không dữ liệu khách). */
    public List<Long> openIds() {
        // Không giới hạn 50 dòng như danh sách hiển thị: cảnh báo an toàn nào cũng phải vào kênh báo ngoài.
        return jdbc.sql("""
                        SELECT r.id FROM inbox_second_reading r JOIN zalo_message m ON m.id = r.message_id
                        WHERE r.p_safety >= :t AND r.safety_acked_at IS NULL AND m.at > now() - make_interval(days => :d)
                        ORDER BY r.id""")
                .param("t", props.safetyThreshold()).param("d", DAYS).query(Long.class).list();
    }

    /** Người thật đã xem cảnh báo này. @return true khi có dòng được đóng. */
    public boolean seen(long readingId) {
        return jdbc.sql("UPDATE inbox_second_reading SET safety_acked_at = now() WHERE id = :id AND safety_acked_at IS NULL")
                .param("id", readingId).update() > 0;
    }
}
