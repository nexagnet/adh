package vn.shop.crm.inbox;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.contact.ContactService;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Đoán ý định mua lại (D24, ý 2): nhãn "sắp mua", "hỏi", "đồng ý", "phàn nàn", "từ chối" của MỖI khách, lấy từ lần Jev đọc tin riêng gần nhất
 * của khách (bảng {@code inbox_second_reading}, chữ đã che từ trước, không thêm dữ liệu gì cho AI). Để người thật chọn khách nào nên mời lại hay
 * nhắn trước.
 *
 * <p>CHỈ ĐỌC và CHỈ LÀ GỢI Ý: không đổi trạng thái khách, không duyệt, không gửi, không tạo lời mời, không chạm cơ sở liên hệ hay sổ từ chối.
 * Nhãn chỉ có khi khách đã nhắn tin riêng và Jev đang chạy (chế độ chạy bóng hoặc chặt hơn); khách chưa nhắn thì không có nhãn, không đoán.
 * Nhãn dưới {@link #MIN_CONFIDENCE} độ chắc coi như chưa rõ. Khách đang nằm trong sổ từ chối không bao giờ vào hàng đợi ưu tiên.
 */
@Service
public class BuyIntent {

    /** Nhãn đọc quá lâu (tin cũ) không còn nói gì về ý định hiện tại. */
    public static final int DAYS = 60;
    public static final double MIN_CONFIDENCE = 0.6;

    /** Thứ tự ưu tiên khi chọn người nên mời hoặc nhắn trước: càng nhỏ càng trước. Nhãn không có trong bảng không vào hàng đợi. */
    private static final Map<String, Integer> RANK = Map.of("MUON_MUA", 0, "DONG_Y", 1, "CAU_HOI", 2);
    private static final Map<String, String> LABELS = Map.of(
            "MUON_MUA", "Sắp mua", "DONG_Y", "Đồng ý vào nhóm", "CAU_HOI", "Đang hỏi", "KHIEU_NAI", "Phàn nàn, báo lỗi",
            "TU_CHOI", "Có vẻ không muốn nhận tin", "KHAC", "Chào, cảm ơn", "KHONG_RO", "Chưa rõ ý");
    private static final Map<String, String> NOTES = Map.of(
            "MUON_MUA", "Khách tỏ ý muốn mua hoặc hỏi một sản phẩm cụ thể: nên trả lời hoặc mời vào nhóm trước.",
            "DONG_Y", "Khách đã đồng ý ngắn gọn: xem đã được thêm vào nhóm chưa.",
            "CAU_HOI", "Khách đang hỏi về nhóm hoặc ưu đãi: trả lời rồi mời.",
            "KHIEU_NAI", "Khách đang phàn nàn: xử lý trước, đừng mời lúc này.",
            "TU_CHOI", "Đừng mời lại. Đọc tin gốc rồi ghi từ chối nếu đúng.");

    /** Nhãn của một khách. */
    public record Label(String code, String text, String note, double confidence, OffsetDateTime at) {
        public boolean good() {
            return RANK.containsKey(code);
        }

        public boolean bad() {
            return "KHIEU_NAI".equals(code) || "TU_CHOI".equals(code);
        }
    }

    /** Một khách trong hàng đợi ưu tiên. */
    public record Lead(long customerId, String name, Label label) {
    }

    private final JdbcClient jdbc;
    private final ContactService contacts;

    public BuyIntent(JdbcClient jdbc, ContactService contacts) {
        this.jdbc = jdbc;
        this.contacts = contacts;
    }

    static Label label(String code, double confidence, OffsetDateTime at) {
        String c = confidence >= MIN_CONFIDENCE ? code : "KHONG_RO";
        return new Label(c, LABELS.getOrDefault(c, "Chưa rõ ý"), NOTES.get(c), confidence, at);
    }

    /** Nhãn gần nhất của các khách đã cho. Khách chưa có lần đọc nào (hoặc quá {@link #DAYS} ngày) không có trong kết quả. */
    public Map<Long, Label> latest(Collection<Long> customerIds) {
        Map<Long, Label> out = new HashMap<>();
        if (customerIds.isEmpty()) {
            return out;
        }
        jdbc.sql("""
                        SELECT DISTINCT ON (m.customer_id) m.customer_id, r.jev_intent, r.jev_intent_conf, m.at
                        FROM inbox_second_reading r JOIN zalo_message m ON m.id = r.message_id
                        WHERE m.customer_id IN (:ids) AND m.at > now() - make_interval(days => :d)
                        ORDER BY m.customer_id, m.at DESC, r.id DESC""")
                .param("ids", customerIds).param("d", DAYS)
                .query((rs, n) -> {
                    out.put(rs.getLong("customer_id"), label(rs.getString("jev_intent"), rs.getDouble("jev_intent_conf"), rs.getObject("at", OffsetDateTime.class)));
                    return 0;
                }).list();
        return out;
    }

    /**
     * Hàng đợi ưu tiên: khách có nhãn "sắp mua", "đồng ý" hoặc "đang hỏi", loại khách trong sổ từ chối; sắp theo thứ tự nhãn, độ chắc giảm dần,
     * rồi tin mới hơn trước. Tối đa {@code limit} khách.
     */
    public List<Lead> queue(int limit) {
        record Row(long id, String name, String phone, Label label) {
        }
        List<Row> rows = jdbc.sql("""
                        SELECT x.customer_id, c.name, c.phone, x.jev_intent, x.jev_intent_conf, x.at FROM (
                            SELECT DISTINCT ON (m.customer_id) m.customer_id, r.jev_intent, r.jev_intent_conf, m.at
                            FROM inbox_second_reading r JOIN zalo_message m ON m.id = r.message_id
                            WHERE m.at > now() - make_interval(days => :d)
                            ORDER BY m.customer_id, m.at DESC, r.id DESC) x
                        JOIN customer c ON c.id = x.customer_id
                        WHERE x.jev_intent IN ('MUON_MUA', 'DONG_Y', 'CAU_HOI') AND x.jev_intent_conf >= :min""")
                .param("d", DAYS).param("min", MIN_CONFIDENCE)
                .query((rs, n) -> new Row(rs.getLong("customer_id"), rs.getString("name"), rs.getString("phone"),
                        label(rs.getString("jev_intent"), rs.getDouble("jev_intent_conf"), rs.getObject("at", OffsetDateTime.class))))
                .list();
        return rows.stream()
                .filter(r -> r.phone() == null || !contacts.isSuppressed(r.phone()))
                .sorted(Comparator.<Row>comparingInt(r -> RANK.get(r.label().code()))
                        .thenComparing(Comparator.<Row>comparingDouble(r -> r.label().confidence()).reversed())
                        .thenComparing(Comparator.<Row, OffsetDateTime>comparing(r -> r.label().at()).reversed()))
                .limit(limit)
                .map(r -> new Lead(r.id(), r.name(), r.label()))
                .toList();
    }
}
