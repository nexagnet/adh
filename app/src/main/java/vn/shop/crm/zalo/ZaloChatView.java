package vn.shop.crm.zalo;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Đọc lịch sử tin nhắn 1:1 ({@code zalo_message}, V75) để trang "Lịch sử tin nhắn" hiện giống khung chat Zalo. CHỈ ĐỌC: lớp này không gửi gì, không ghi gì,
 * không gọi Zalo. Mọi truy vấn khóa theo MỘT tài khoản Zalo và (khi xem một cuộc trò chuyện) MỘT khách.
 */
@Service
public class ZaloChatView {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter DAY_YEAR = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String NO_NAME = "Khách #";
    static final int THREADS_MAX = 200;
    static final int LINES_MAX = 300;

    /** Nhãn tiếng Việt của nguồn tin (cột {@code source}). */
    static final Map<String, String> SOURCE_LABELS = Map.of(
            "KHACH", "Khách",
            "TIN_1", "Tin mời (Tin 1)",
            "TIN_NHAC", "Tin nhắc",
            "TIN_LINK", "Link nhóm",
            "TRO_LY_AI", "Trợ lý AI",
            "TIN_MAU", "Tin mẫu tự động",
            "LOI_MOI_KET_BAN", "Lời mời kết bạn",
            "NHO_KET_BAN", "Nhờ kết bạn lại",
            "DIEN_THOAI", "Gửi từ điện thoại");

    /** Nguồn "lời nhắn kèm lời mời kết bạn": không phải tin nhắn, khách thấy ở mục Lời mời kết bạn của Zalo. */
    static final String FRIEND_NOTE = "LOI_MOI_KET_BAN";

    /**
     * Một cuộc trò chuyện ở danh sách bên trái: tin cuối cùng và tổng số tin. {@code lastFriendNote}: mục cuối là lời mời kết bạn (không phải tin nhắn),
     * để danh sách không hiện lời nhắn kèm như thể shop đã nhắn khách (chủ dự án nhìn nhầm, 16/12/2026).
     */
    public record Thread(long customerId, String name, boolean lastIncoming, String lastBody, LocalDateTime lastAt, long total, boolean lastFriendNote) {
    }

    /**
     * Một tin trong khung chat. {@code incoming} = khách nhắn tới; ngược lại là tài khoản phụ gửi đi. {@code friendNote}: đây là lời mời kết bạn kèm lời nhắn,
     * hiện thành một dòng sự kiện riêng chứ không phải bong bóng tin nhắn. {@code groupEnd}: tin cuối của một nhóm cùng nguồn gửi trong cùng một phút;
     * chỉ tin này hiện nguồn và giờ, như Hộp thư.
     */
    public record Line(long id, boolean incoming, String sourceLabel, String body, LocalDateTime at, boolean friendNote, boolean groupEnd) {

        private boolean sameGroup(Line next) {
            return incoming == next.incoming && friendNote == next.friendNote && sourceLabel.equals(next.sourceLabel)
                    && at.truncatedTo(ChronoUnit.MINUTES).equals(next.at.truncatedTo(ChronoUnit.MINUTES));
        }

        private Line insideGroup() {
            return new Line(id, incoming, sourceLabel, body, at, friendNote, false);
        }
    }

    /** Các tin trong cùng một ngày (để chèn vạch ngày như Zalo). */
    public record Day(LocalDate date, List<Line> lines) {
    }

    private final JdbcClient jdbc;

    public ZaloChatView(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Các cuộc trò chuyện của một tài khoản, tin mới nhất lên đầu. {@code customerWrote}: chỉ những khách đã nhắn tới ít nhất một tin. */
    public List<Thread> threads(long account, boolean customerWrote) {
        return jdbc.sql("""
                        SELECT * FROM (
                            SELECT DISTINCT ON (m.customer_id) m.customer_id, c.name, m.direction, m.source, m.body, m.at,
                                   (SELECT count(*) FROM zalo_message x WHERE x.account_id = m.account_id AND x.customer_id = m.customer_id) AS total
                            FROM zalo_message m JOIN customer c ON c.id = m.customer_id
                            WHERE m.account_id = :a
                              AND (NOT :wrote OR EXISTS (SELECT 1 FROM zalo_message w
                                    WHERE w.account_id = m.account_id AND w.customer_id = m.customer_id AND w.direction = 'IN'))
                            ORDER BY m.customer_id, m.at DESC, m.id DESC) t
                        ORDER BY at DESC LIMIT :n""")
                .param("a", account).param("wrote", customerWrote).param("n", THREADS_MAX)
                .query((rs, i) -> new Thread(rs.getLong("customer_id"), nameOf(rs.getLong("customer_id"), rs.getString("name")),
                        "IN".equals(rs.getString("direction")), rs.getString("body"), local(rs.getTimestamp("at")), rs.getLong("total"),
                        FRIEND_NOTE.equals(rs.getString("source"))))
                .list();
    }

    /** Tên hiện của khách có lịch sử ở tài khoản này; rỗng nếu khách chưa có tin nào ở tài khoản đó. */
    public Optional<String> customerName(long account, long customerId) {
        return jdbc.sql("""
                        SELECT c.name FROM customer c WHERE c.id = :c
                          AND EXISTS (SELECT 1 FROM zalo_message m WHERE m.account_id = :a AND m.customer_id = :c)""")
                .param("a", account).param("c", customerId).query((rs, i) -> nameOf(customerId, rs.getString(1))).optional();
    }

    /** {@value #LINES_MAX} tin gần nhất của một cuộc trò chuyện, cũ trước mới sau, chia theo ngày. */
    public List<Day> days(long account, long customerId) {
        List<Line> lines = new ArrayList<>(jdbc.sql("""
                        SELECT id, direction, source, body, at FROM zalo_message
                        WHERE account_id = :a AND customer_id = :c ORDER BY at DESC, id DESC LIMIT :n""")
                .param("a", account).param("c", customerId).param("n", LINES_MAX)
                .query((rs, i) -> new Line(rs.getLong("id"), "IN".equals(rs.getString("direction")),
                        SOURCE_LABELS.getOrDefault(rs.getString("source"), rs.getString("source")), rs.getString("body"), local(rs.getTimestamp("at")),
                        FRIEND_NOTE.equals(rs.getString("source")), true))
                .list());
        java.util.Collections.reverse(lines);
        for (int i = 0; i + 1 < lines.size(); i++) {
            if (lines.get(i).sameGroup(lines.get(i + 1))) {
                lines.set(i, lines.get(i).insideGroup());
            }
        }
        List<Day> days = new ArrayList<>();
        for (Line l : lines) {
            LocalDate d = l.at().toLocalDate();
            if (days.isEmpty() || !days.get(days.size() - 1).date().equals(d)) {
                days.add(new Day(d, new ArrayList<>()));
            }
            days.get(days.size() - 1).lines().add(l);
        }
        return days;
    }

    /** Tài khoản Zalo phụ có tin gần nhất với từng khách (để mở đúng cuộc trò chuyện từ danh sách việc). Khách chưa có tin nào thì không có trong kết quả. */
    public Map<Long, Long> latestAccounts(java.util.Collection<Long> customerIds) {
        if (customerIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                        SELECT DISTINCT ON (customer_id) customer_id, account_id FROM zalo_message
                        WHERE customer_id IN (:ids) ORDER BY customer_id, at DESC, id DESC""")
                .param("ids", customerIds)
                .query((rs, i) -> Map.entry(rs.getLong("customer_id"), rs.getLong("account_id"))).list().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Tên khách (kể cả khi chưa có tin nào ở tài khoản này), để trang vẫn hiện được việc của khách. */
    public Optional<String> anyCustomerName(long customerId) {
        return jdbc.sql("SELECT name FROM customer WHERE id = :c").param("c", customerId)
                .query((rs, i) -> nameOf(customerId, rs.getString(1))).optional();
    }

    /** Chữ cái trong ô tròn cạnh tên: chữ đầu của tên gọi (từ cuối). Null khi khách chưa có tên, để trang hiện hình người. */
    public String initial(String name) {
        if (name == null || name.isBlank() || name.startsWith(NO_NAME) || name.equals("Khách chưa có tên")) {
            return null;
        }
        String[] words = name.strip().split("\\s+");
        int first = words[words.length - 1].codePointAt(0);
        return Character.isLetter(first) ? Character.toString(Character.toUpperCase(first)) : null;
    }

    /** Giờ gọn cho danh sách: hôm nay thì giờ, hôm qua, trước đó thì ngày. */
    public String shortTime(LocalDateTime at) {
        return at == null ? "" : shortTime(at, LocalDate.now(VN));
    }

    static String shortTime(LocalDateTime at, LocalDate today) {
        LocalDate d = at.toLocalDate();
        if (d.equals(today)) {
            return HOUR.format(at);
        }
        if (d.equals(today.minusDays(1))) {
            return "Hôm qua";
        }
        return (d.getYear() == today.getYear() ? DAY : DAY_YEAR).format(d);
    }

    /** Chữ trên vạch ngày trong cuộc trò chuyện. */
    public String dayName(LocalDate d) {
        LocalDate today = LocalDate.now(VN);
        return d.equals(today) ? "Hôm nay" : d.equals(today.minusDays(1)) ? "Hôm qua" : DAY_YEAR.format(d);
    }

    private static String nameOf(long id, String name) {
        return name == null || name.isBlank() ? NO_NAME + id : name;
    }

    private static LocalDateTime local(java.sql.Timestamp t) {
        return t.toInstant().atZone(VN).toLocalDateTime();
    }
}
