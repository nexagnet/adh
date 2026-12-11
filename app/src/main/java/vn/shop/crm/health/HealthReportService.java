package vn.shop.crm.health;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Báo cáo sức khỏe (29/11/2026): các con số hay phải hỏi, gom một chỗ, CHỈ ĐỌC. Tỉ lệ kết bạn và vào nhóm, tin gửi theo ngày, lỗi theo mã Zalo,
 * khách "không rõ kết quả", nhóm và phó nhóm, cảnh báo đang mở. Không có tên, số điện thoại hay mã Zalo của khách: chỉ đếm; mã lỗi chỉ nhận dạng
 * {@code [A-Za-z0-9_]{1,24}}. Khách thuộc số thử và tin chạy thử (scope khác REAL) không tính để số liệu thật không bị lệch.
 *
 * <p>Báo cáo tổng hợp CẢ các tài khoản Zalo phụ và tách riêng từng tài khoản (cột {@code account_id}); chỉ đọc nên không đi qua ngữ cảnh một tài khoản.
 */
@Service
public class HealthReportService {

    public static final int DAYS = 14;
    public static final int ERROR_DAYS = 7;
    private static final String VN = "Asia/Ho_Chi_Minh";
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_]{1,24}");
    private static final String NOT_TEST = "(c.phone IS NOT NULL AND c.phone NOT IN (SELECT phone FROM zalo_test_number))";

    private final JdbcClient jdbc;

    public HealthReportService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Số tin của một nhóm loại tin trong một ngày. */
    public record Counts(long total, long bad) {
    }

    public record DayRow(LocalDate day, Counts invite, Counts friend, Counts other) {
    }

    /** Phễu của một tài khoản (hoặc tổng khi {@code accountId} = 0). */
    public record Funnel(long accountId, long invited, long invitedWeek, long friended, long joined, long friendRequestUnknown, long tin1Failed) {
        public Double friendedPercent() {
            return invited == 0 ? null : 100.0 * friended / invited;
        }

        public Double joinedPercent() {
            return invited == 0 ? null : 100.0 * joined / invited;
        }
    }

    /** Một dòng lỗi: loại tin, kết quả, mã Zalo (hoặc "(không có)"), số lần trong {@link #ERROR_DAYS} ngày. */
    public record ErrorRow(String kind, String outcome, String code, long count) {
    }

    public record GroupRow(String status, long groups, long target, long actual) {
    }

    public record DeputyRow(String state, String code, long count) {
    }

    public record AlertRow(long accountId, String kind, String severity, OffsetDateTime openedAt) {
    }

    public record Report(Funnel total, List<Funnel> byAccount, List<DayRow> days, List<ErrorRow> errors, List<GroupRow> groups,
                         List<DeputyRow> deputies, List<AlertRow> alerts, long unknownMessages) {
    }

    public Report report() {
        List<Funnel> byAccount = funnelByAccount();
        Funnel total = new Funnel(0,
                byAccount.stream().mapToLong(Funnel::invited).sum(), byAccount.stream().mapToLong(Funnel::invitedWeek).sum(),
                byAccount.stream().mapToLong(Funnel::friended).sum(), byAccount.stream().mapToLong(Funnel::joined).sum(),
                byAccount.stream().mapToLong(Funnel::friendRequestUnknown).sum(), byAccount.stream().mapToLong(Funnel::tin1Failed).sum());
        return new Report(total, byAccount, days(), errors(), groups(), deputies(), alerts(), unknownMessages());
    }

    List<Funnel> funnelByAccount() {
        return jdbc.sql("""
                SELECT coalesce(i.account_id, 1) AS acct,
                       count(*) FILTER (WHERE i.sent_at IS NOT NULL) AS invited,
                       count(*) FILTER (WHERE i.sent_at >= now() - interval '7 days') AS invited_week,
                       count(*) FILTER (WHERE i.friended_at IS NOT NULL) AS friended,
                       count(*) FILTER (WHERE i.joined_at IS NOT NULL) AS joined,
                       count(*) FILTER (WHERE i.friend_request_outcome = 'UNKNOWN') AS fr_unknown,
                       count(*) FILTER (WHERE i.status = 'FAILED') AS failed
                FROM invitation i JOIN customer c ON c.id = i.customer_id
                WHERE %s
                GROUP BY 1 ORDER BY 1""".formatted(NOT_TEST))
                .query((rs, n) -> new Funnel(rs.getLong("acct"), rs.getLong("invited"), rs.getLong("invited_week"), rs.getLong("friended"),
                        rs.getLong("joined"), rs.getLong("fr_unknown"), rs.getLong("failed"))).list();
    }

    /** Tin gửi trong {@link #DAYS} ngày (giờ Việt Nam), mới nhất trước; ngày không có tin vẫn có dòng. */
    List<DayRow> days() {
        Map<LocalDate, DayRow> byDay = new LinkedHashMap<>();
        LocalDate today = LocalDate.now(java.time.ZoneId.of(VN));
        for (int k = 0; k < DAYS; k++) {
            LocalDate d = today.minusDays(k);
            byDay.put(d, new DayRow(d, new Counts(0, 0), new Counts(0, 0), new Counts(0, 0)));
        }
        jdbc.sql("""
                SELECT (at AT TIME ZONE '%s')::date AS d,
                       CASE WHEN kind IN ('INVITE', 'FOLLOWUP2', 'FOLLOWUP3') THEN 'I'
                            WHEN kind IN ('FRIEND', 'ASK_FRIEND', 'UNDO_FRIEND', 'ACCEPT_FRIEND') THEN 'F' ELSE 'O' END AS g,
                       count(*) AS total, count(*) FILTER (WHERE outcome <> 'OK') AS bad
                FROM zalo_msg_log WHERE scope = 'REAL' AND at >= now() - interval '%d days'
                GROUP BY 1, 2""".formatted(VN, DAYS + 1))
                .query((rs, n) -> new Object[]{rs.getObject("d", LocalDate.class), rs.getString("g"), new Counts(rs.getLong("total"), rs.getLong("bad"))})
                .list().forEach(r -> {
                    LocalDate d = (LocalDate) r[0];
                    DayRow old = byDay.get(d);
                    if (old == null) {
                        return;
                    }
                    Counts c = (Counts) r[2];
                    byDay.put(d, switch ((String) r[1]) {
                        case "I" -> new DayRow(d, c, old.friend(), old.other());
                        case "F" -> new DayRow(d, old.invite(), c, old.other());
                        default -> new DayRow(d, old.invite(), old.friend(), c);
                    });
                });
        return new ArrayList<>(byDay.values());
    }

    /** Tin không thành công trong {@link #ERROR_DAYS} ngày, theo loại tin, kết quả và mã Zalo; nhiều nhất trước. */
    List<ErrorRow> errors() {
        return jdbc.sql("""
                SELECT kind, outcome, code, count(*) AS n FROM zalo_msg_log
                WHERE scope = 'REAL' AND outcome <> 'OK' AND at >= now() - interval '%d days'
                GROUP BY 1, 2, 3 ORDER BY n DESC, kind LIMIT 30""".formatted(ERROR_DAYS))
                .query((rs, n) -> new ErrorRow(rs.getString("kind"), rs.getString("outcome"), codeOrNone(rs.getString("code")), rs.getLong("n"))).list();
    }

    /** Tin chưa rõ kết quả (đã gọi mà chưa biết gửi được không): đang gọi dở hoặc đã đóng "không rõ". Không tự gửi lại. */
    long unknownMessages() {
        return jdbc.sql("SELECT count(*) FROM zalo_msg_log WHERE scope = 'REAL' AND outcome IN ('DANG_GOI', 'KHONG_RO_DA_DONG', 'GUI_CHUA_RO', 'UNKNOWN')")
                .query(Long.class).single();
    }

    List<GroupRow> groups() {
        return jdbc.sql("""
                SELECT status, count(*) AS n, coalesce(sum(target_customers), 0) AS target, coalesce(sum(actual_customers), 0) AS actual
                FROM zalo_group GROUP BY status ORDER BY status""")
                .query((rs, n) -> new GroupRow(rs.getString("status"), rs.getLong("n"), rs.getLong("target"), rs.getLong("actual"))).list();
    }

    /** Phó nhóm của các nhóm tự tạo trong 30 ngày qua: theo trạng thái và mã Zalo. */
    List<DeputyRow> deputies() {
        return jdbc.sql("""
                SELECT coalesce(deputy_state, '(chưa có)') AS st, deputy_code AS code, count(*) AS n FROM zalo_group_proposal
                WHERE created_at >= now() - interval '30 days' AND group_id IS NOT NULL
                GROUP BY 1, 2 ORDER BY n DESC""")
                .query((rs, n) -> new DeputyRow(rs.getString("st"), codeOrNone(rs.getString("code")), rs.getLong("n"))).list();
    }

    List<AlertRow> alerts() {
        return jdbc.sql("""
                SELECT coalesce(account_id, 1) AS acct, kind, severity, opened_at FROM zalo_health_alert
                WHERE resolved_at IS NULL ORDER BY (severity = 'CRITICAL') DESC, opened_at DESC""")
                .query((rs, n) -> new AlertRow(rs.getLong("acct"), rs.getString("kind"), rs.getString("severity"),
                        rs.getObject("opened_at", OffsetDateTime.class))).list();
    }

    private static String codeOrNone(String code) {
        return code != null && CODE.matcher(code).matches() ? code : "(không có)";
    }
}
