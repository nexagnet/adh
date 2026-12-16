package vn.shop.crm.health;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.bot.HandoffService;
import vn.shop.crm.inbox.RefusalReviewService;
import vn.shop.crm.inbox.ReplyService;
import vn.shop.crm.inbox.WarrantyService;
import vn.shop.crm.invite.GroupService;
import vn.shop.crm.invite.GroupStatus;
import vn.shop.crm.zalo.ZaloInboundStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Tóm tắt tuần bằng tiếng Việt cho người không rành kỹ thuật (D24, ý 8): 7 ngày qua so với 7 ngày trước đó, nêu "có gì lạ" trước (khách kẹt, nhóm
 * đầy, lỗi tăng, cảnh báo đang mở, hôm qua mời ít bất thường) rồi các số chính và kết quả từng chiến dịch.
 *
 * <p>CHỈ ĐỌC và CHỈ ĐẾM: không có tên, số điện thoại, mã Zalo hay chữ tự do của khách (mã lỗi chỉ nhận dạng {@code [A-Za-z0-9_]{1,24}}). Câu chữ do mã
 * sinh theo luật cố định, KHÔNG gọi AI và không gửi dữ liệu ra ngoài, nên không có rủi ro lộ dữ liệu hay "AI nói sai". Chỉ tính tin thật (scope REAL) và khách
 * không thuộc số thử. Không làm gì ngoài đọc: không gửi, không đổi trạng thái.
 */
@Service
public class WeeklySummary {

    public enum Level { BAD, WARN, INFO, OK }

    /** Một ý trong bản tóm tắt. */
    public record Note(Level level, String text) {
        public String css() {
            return switch (level) {
                case BAD -> "bad";
                case WARN -> "warn";
                case INFO -> "info";
                case OK -> "ok";
            };
        }
    }

    /** Kết quả một chiến dịch trong 7 ngày qua. */
    public record CampaignLine(String name, long sent, long friended, long joined) {
    }

    public record Summary(List<Note> unusual, List<Note> numbers, List<CampaignLine> campaigns) {
    }

    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_]{1,24}");
    private static final String NOT_TEST = vn.shop.crm.common.RealCustomers.NOT_TEST_C;

    private final JdbcClient jdbc;
    private final HealthReportService health;
    private final GroupService groups;
    private final ZaloInboundStore inbound;
    private final RefusalReviewService refusals;
    private final HandoffService handoffs;
    private final ReplyService replies;
    private final WarrantyService warranty;

    public WeeklySummary(JdbcClient jdbc, HealthReportService health, GroupService groups, ZaloInboundStore inbound, RefusalReviewService refusals,
                         HandoffService handoffs, ReplyService replies, WarrantyService warranty) {
        this.jdbc = jdbc;
        this.health = health;
        this.groups = groups;
        this.inbound = inbound;
        this.refusals = refusals;
        this.handoffs = handoffs;
        this.replies = replies;
        this.warranty = warranty;
    }

    /** Số đếm của một khoảng, để so tuần này với tuần trước. */
    record Window(long invites, long friended, long joined, long msgs, long bad, long person) {
        /** Lỗi phía hệ thống: mọi tin không OK trừ lỗi do khách ({@code PERSON_ERROR}: khách chặn người lạ, không tìm thấy tài khoản...). */
        long system() {
            return bad - person;
        }
    }

    public Summary summary() {
        Window week = window(0);
        Window prev = window(7);
        List<Note> unusual = new ArrayList<>();
        List<Note> numbers = new ArrayList<>();

        // ---- có gì lạ ----
        var alerts = health.alerts();
        if (!alerts.isEmpty()) {
            long critical = alerts.stream().filter(a -> "CRITICAL".equals(a.severity())).count();
            unusual.add(new Note(critical > 0 ? Level.BAD : Level.WARN, "Đang có " + alerts.size() + " cảnh báo về tài khoản Zalo phụ chưa đóng"
                    + (critical > 0 ? " (" + critical + " khẩn)" : "") + ". Mở trang Zalo, tab Tình trạng để xem."));
        }
        long stuck = inbound.stuckCount();
        if (stuck > 0) {
            unusual.add(new Note(Level.WARN, stuck + " khách đang kẹt vì có tin nhắn chưa xử lý được: hệ thống đang không gửi gì cho các khách này. "
                    + "Mở \"Việc cần người thật xử lý\" để xem."));
        }
        long held = refusals.heldCount();
        if (held > 0) {
            unusual.add(new Note(Level.WARN, held + " khách bị tạm dừng vì nghi từ chối, đang chờ người thật xác nhận."));
        }
        long open = handoffs.openCount() + replies.openCount() + warranty.openCount();
        if (open > 0) {
            unusual.add(new Note(Level.INFO, open + " việc đang chờ người thật trả lời hoặc xử lý."));
        }
        long unknown = health.unknownMessages();
        if (unknown > 0) {
            unusual.add(new Note(Level.WARN, unknown + " tin chưa rõ đã gửi được hay chưa. Hệ thống không tự gửi lại các tin này để tránh nhắn trùng."));
        }
        var openGroups = groups.list().stream().filter(g -> g.status() == GroupStatus.OPEN && g.hasLink()).toList();
        int freeSpots = openGroups.stream().mapToInt(GroupService.Group::spotsLeft).sum();
        if (openGroups.isEmpty()) {
            unusual.add(new Note(Level.WARN, "Hiện không có nhóm Zalo nào đang nhận khách (có link). Khách đồng ý kết bạn sẽ phải chờ nhóm mới."));
        } else if (freeSpots == 0) {
            unusual.add(new Note(Level.WARN, "Cả " + openGroups.size() + " nhóm đang nhận khách đều đã đầy. Khách mới sẽ phải chờ nhóm mới được tạo."));
        } else {
            long full = openGroups.stream().filter(g -> g.spotsLeft() == 0).count();
            if (full > 0) {
                unusual.add(new Note(Level.INFO, full + " trên " + openGroups.size() + " nhóm đang nhận khách đã đầy; còn " + freeSpots + " chỗ ở các nhóm khác."));
            }
        }
        if (week.msgs() >= 10) {
            double rate = (double) week.system() / week.msgs();
            if (rate >= 0.3) {
                unusual.add(new Note(Level.BAD, "Tuần này " + percent(rate) + " số tin gửi bị lỗi phía hệ thống (" + week.system() + "/" + week.msgs() + "). Cao bất thường, nên xem ở Báo cáo sức khỏe."));
            } else if (rate >= 0.1) {
                unusual.add(new Note(Level.WARN, "Tuần này " + percent(rate) + " số tin gửi bị lỗi phía hệ thống (" + week.system() + "/" + week.msgs() + ")."));
            }
        }
        if (week.system() >= 5 && week.system() >= 2 * prev.system()) {
            unusual.add(new Note(Level.WARN, "Số tin lỗi phía hệ thống tăng mạnh: " + week.system() + " tin tuần này, tuần trước chỉ " + prev.system() + "."));
        }
        errorJumps().forEach(unusual::add);
        if (week.invites() == 0 && prev.invites() > 0) {
            unusual.add(new Note(Level.WARN, "Tuần này chưa gửi Tin 1 nào, trong khi tuần trước gửi " + prev.invites() + ". Kiểm tra công tắc tự gửi, khung giờ và cầu dao."));
        } else if (prev.invites() >= 20 && week.invites() * 2 < prev.invites()) {
            unusual.add(new Note(Level.INFO, "Số khách được mời giảm hơn một nửa: " + week.invites() + " tuần này so với " + prev.invites() + " tuần trước."));
        }
        long yesterdayBad = yesterdayBad();
        if (yesterdayBad >= 5) {
            unusual.add(new Note(Level.WARN, "Hôm qua có " + yesterdayBad + " tin gửi lỗi phía hệ thống."));
        }
        if (unusual.isEmpty()) {
            unusual.add(new Note(Level.OK, "Tuần này không có gì lạ: không cảnh báo, không khách kẹt, lỗi gửi ở mức thấp."));
        }

        // ---- số chính ----
        numbers.add(new Note(Level.INFO, "Đã gửi Tin 1 cho " + week.invites() + " khách" + versus(week.invites(), prev.invites()) + "."));
        numbers.add(new Note(Level.INFO, week.friended() + " khách đồng ý kết bạn" + versus(week.friended(), prev.friended()) + "."));
        numbers.add(new Note(Level.INFO, week.joined() + " khách đã vào nhóm" + versus(week.joined(), prev.joined()) + "."));
        numbers.add(new Note(Level.INFO, "Tổng cộng " + week.msgs() + " tin được gửi đi, trong đó " + week.system() + " tin lỗi phía hệ thống" + versus(week.system(), prev.system())
                + " và " + week.person() + " tin không tới được khách (khách chặn người lạ, không tìm thấy tài khoản...)."));
        readings().ifPresent(numbers::add);
        return new Summary(unusual, numbers, campaigns());
    }

    private Window window(int offsetDays) {
        var row = jdbc.sql("""
                        SELECT count(*) FILTER (WHERE i.sent_at >= now() - make_interval(days => :to) AND i.sent_at < now() - make_interval(days => :from)) AS sent,
                               count(*) FILTER (WHERE i.friended_at >= now() - make_interval(days => :to) AND i.friended_at < now() - make_interval(days => :from)) AS friended,
                               count(*) FILTER (WHERE i.joined_at >= now() - make_interval(days => :to) AND i.joined_at < now() - make_interval(days => :from)) AS joined
                        FROM invitation i JOIN customer c ON c.id = i.customer_id WHERE %s""".formatted(NOT_TEST))
                .param("from", offsetDays).param("to", offsetDays + 7)
                .query((rs, n) -> new long[]{rs.getLong("sent"), rs.getLong("friended"), rs.getLong("joined")}).single();
        var msg = jdbc.sql("""
                        SELECT count(*) AS total, count(*) FILTER (WHERE outcome <> 'OK') AS bad,
                               count(*) FILTER (WHERE outcome = 'PERSON_ERROR') AS person FROM zalo_msg_log
                        WHERE scope = 'REAL' AND at >= now() - make_interval(days => :to) AND at < now() - make_interval(days => :from)""")
                .param("from", offsetDays).param("to", offsetDays + 7)
                .query((rs, n) -> new long[]{rs.getLong("total"), rs.getLong("bad"), rs.getLong("person")}).single();
        return new Window(row[0], row[1], row[2], msg[0], msg[1], msg[2]);
    }

    private long yesterdayBad() {
        return jdbc.sql("""
                        SELECT count(*) FROM zalo_msg_log WHERE scope = 'REAL' AND outcome NOT IN ('OK', 'PERSON_ERROR')
                          AND (at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date = (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date - 1""")
                .query(Long.class).single();
    }

    /** Mã lỗi mới xuất hiện hoặc tăng gấp đôi so với tuần trước (từ 5 lần trở lên). */
    private List<Note> errorJumps() {
        record Row(String kind, String code, long week, long prev) {
        }
        List<Row> rows = jdbc.sql("""
                        SELECT kind, coalesce(code, '') AS code,
                               count(*) FILTER (WHERE at >= now() - interval '7 days') AS w,
                               count(*) FILTER (WHERE at < now() - interval '7 days') AS p
                        FROM zalo_msg_log WHERE scope = 'REAL' AND outcome <> 'OK' AND at >= now() - interval '14 days'
                        GROUP BY 1, 2 ORDER BY w DESC LIMIT 20""")
                .query((rs, n) -> new Row(rs.getString("kind"), rs.getString("code"), rs.getLong("w"), rs.getLong("p"))).list();
        List<Note> out = new ArrayList<>();
        for (Row r : rows) {
            if (r.week() >= 5 && r.week() >= 2 * r.prev() && out.size() < 3) {
                String code = CODE.matcher(r.code()).matches() ? "mã " + r.code() : "không có mã";
                String kind = HealthReportController.KINDS.getOrDefault(r.kind(), r.kind());
                out.add(new Note(Level.WARN, "Lỗi \"" + kind + "\" (" + code + ") xuất hiện " + r.week() + " lần tuần này, "
                        + (r.prev() == 0 ? "tuần trước chưa có" : "tuần trước " + r.prev() + " lần") + "."));
            }
        }
        return out;
    }

    private java.util.Optional<Note> readings() {
        Map<String, Long> by = new java.util.LinkedHashMap<>();
        jdbc.sql("""
                        SELECT jev_intent, count(*) AS n FROM inbox_second_reading
                        WHERE created_at >= now() - interval '7 days' GROUP BY 1""")
                .query((rs, n) -> by.put(rs.getString("jev_intent"), rs.getLong("n"))).list();
        long total = by.values().stream().mapToLong(Long::longValue).sum();
        if (total == 0) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new Note(Level.INFO, total + " tin khách nhắn riêng được đọc, trong đó " + by.getOrDefault("MUON_MUA", 0L) + " sắp mua, "
                + by.getOrDefault("KHIEU_NAI", 0L) + " phàn nàn, " + by.getOrDefault("TU_CHOI", 0L) + " có vẻ từ chối (Jev đoán, chỉ để tham khảo)."));
    }

    private List<CampaignLine> campaigns() {
        return jdbc.sql("""
                        SELECT k.name,
                               count(*) FILTER (WHERE i.sent_at >= now() - interval '7 days') AS sent,
                               count(*) FILTER (WHERE i.friended_at >= now() - interval '7 days') AS friended,
                               count(*) FILTER (WHERE i.joined_at >= now() - interval '7 days') AS joined
                        FROM invitation i JOIN invitation_campaign k ON k.id = i.campaign_id JOIN customer c ON c.id = i.customer_id
                        WHERE %s AND (i.sent_at >= now() - interval '7 days' OR i.friended_at >= now() - interval '7 days' OR i.joined_at >= now() - interval '7 days')
                        GROUP BY k.id, k.name ORDER BY sent DESC, k.id LIMIT 10""".formatted(NOT_TEST))
                .query((rs, n) -> new CampaignLine(rs.getString("name"), rs.getLong("sent"), rs.getLong("friended"), rs.getLong("joined"))).list();
    }

    static String versus(long now, long before) {
        if (before == 0 && now == 0) {
            return " (tuần trước cũng không có)";
        }
        long d = now - before;
        return " (tuần trước " + before + (d > 0 ? ", tăng " + d : d < 0 ? ", giảm " + (-d) : ", bằng nhau") + ")";
    }

    private static String percent(double rate) {
        return Math.round(rate * 100) + "%";
    }
}
