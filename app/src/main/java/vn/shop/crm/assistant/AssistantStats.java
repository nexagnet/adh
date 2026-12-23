package vn.shop.crm.assistant;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.common.AppSettings;
import vn.shop.crm.common.RealCustomers;
import vn.shop.crm.geo.Province;
import vn.shop.crm.geo.Region;
import vn.shop.crm.geo.VnGeo;
import vn.shop.crm.health.HealthReportService;
import vn.shop.crm.health.WeeklySummary;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Số tổng cho trợ lý Claude trên PC. CHỈ ĐỌC, CHỈ ĐẾM: câu truy vấn viết sẵn, chỉ trả cột đánh dấu {@code A} trong infra/analytics/setup.sql,
 * không nhận tham số từ phía gọi. Nhóm khách hoặc chiến dịch dưới {@link #MIN_CELL} khách không được liệt kê riêng. Bỏ khách thuộc số thử.
 */
@Service
public class AssistantStats {

    static final int MIN_CELL = 10;

    public record Count(String nhom, long soKhach) {
    }

    /** {@code nhomBiAn}: số nhóm có khách nhưng dưới {@link #MIN_CELL} nên không liệt kê. */
    public record Breakdown(List<Count> nhom, int nhomBiAn) {
    }

    /** Không có tên chiến dịch: tên do chủ shop tự gõ nên không đưa cho AI. {@code thuTu} là thứ tự trong bảng chiến dịch ở /weekly-summary. */
    public record Campaign(int thuTu, long daGuiTin1, long daKetBan, long daVaoNhom) {
    }

    public record Overview(OffsetDateTime layLuc, boolean dangTamDungTatCa, long tongKhach, long khachCanKiemTra, Breakdown theoPhanLoai,
                           Breakdown theoMien, HealthReportService.Funnel pheuLoiMoi, List<String> tuanNayCoGiLa, List<String> soLieuTuanNay,
                           List<Campaign> chienDichTuanNay, int chienDichBiAn) {
    }

    public record Health(OffsetDateTime layLuc, HealthReportService.Report baoCao) {
    }

    public record ImportRow(String hang, String loai, String trangThai, OffsetDateTime taiLen, OffsetDateTime xacNhan, Integer tongDong, Integer dongHopLe,
                            Integer donMoi, Integer donCapNhat, Integer dongLoi, Integer trangThaiLa) {
    }

    public record StatusCount(String hang, String trangThai, long soDon) {
    }

    public record Imports(OffsetDateTime layLuc, List<ImportRow> lanNhapGanDay, List<StatusCount> donTheoTrangThai) {
    }

    private final JdbcClient jdbc;
    private final AppSettings settings;
    private final HealthReportService health;
    private final WeeklySummary weekly;

    public AssistantStats(JdbcClient jdbc, AppSettings settings, HealthReportService health, WeeklySummary weekly) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.health = health;
        this.weekly = weekly;
    }

    public Overview overview() {
        Map<String, Long> bySegment = count("coalesce(c.segment, '(chưa phân loại)')");
        Map<String, Long> byRegion = new TreeMap<>();
        count("coalesce(c.province, '')").forEach((code, n) ->
                byRegion.merge(VnGeo.byCode(code).map(Province::region).map(Region::label).orElse("Chưa rõ tỉnh"), n, Long::sum));
        long review = jdbc.sql("SELECT count(*) FROM customer c WHERE c.needs_review AND " + RealCustomers.NOT_TEST_C).query(Long.class).single();
        WeeklySummary.Summary week = weekly.summary();
        // Cỡ của chiến dịch là số lớn nhất trong ba số: tuần không gửi tin nào vẫn có thể có khách kết bạn.
        List<Campaign> shown = new ArrayList<>();
        for (int i = 0; i < week.campaigns().size(); i++) {
            WeeklySummary.CampaignLine c = week.campaigns().get(i);
            if (Math.max(c.sent(), Math.max(c.friended(), c.joined())) >= MIN_CELL) {
                shown.add(new Campaign(i + 1, c.sent(), c.friended(), c.joined()));
            }
        }
        return new Overview(OffsetDateTime.now(), settings.paused(), bySegment.values().stream().mapToLong(Long::longValue).sum(), review,
                hideSmall(bySegment), hideSmall(byRegion), health.report().total(),
                week.unusual().stream().map(WeeklySummary.Note::text).toList(), week.numbers().stream().map(WeeklySummary.Note::text).toList(),
                shown, week.campaigns().size() - shown.size());
    }

    public Health health() {
        return new Health(OffsetDateTime.now(), health.report());
    }

    public Imports imports() {
        List<ImportRow> batches = jdbc.sql("""
                        SELECT carrier, kind, status, uploaded_at, committed_at, total_rows, valid_rows, new_shipments, updated_shipments, error_rows, unmapped_statuses
                        FROM import_batch ORDER BY uploaded_at DESC, id DESC LIMIT 20""")
                .query((rs, n) -> new ImportRow(rs.getString("carrier"), rs.getString("kind"), rs.getString("status"),
                        rs.getObject("uploaded_at", OffsetDateTime.class), rs.getObject("committed_at", OffsetDateTime.class),
                        rs.getObject("total_rows", Integer.class), rs.getObject("valid_rows", Integer.class), rs.getObject("new_shipments", Integer.class),
                        rs.getObject("updated_shipments", Integer.class), rs.getObject("error_rows", Integer.class), rs.getObject("unmapped_statuses", Integer.class))).list();
        List<StatusCount> orders = jdbc.sql("SELECT carrier, canonical_status, count(*) AS n FROM shipment GROUP BY 1, 2 ORDER BY 1, 3 DESC")
                .query((rs, n) -> new StatusCount(rs.getString("carrier"), rs.getString("canonical_status"), rs.getLong("n"))).list();
        return new Imports(OffsetDateTime.now(), batches, orders);
    }

    /** {@code column} luôn là chữ viết sẵn trong lớp này, không bao giờ từ phía gọi. */
    private Map<String, Long> count(String column) {
        Map<String, Long> out = new TreeMap<>();
        jdbc.sql("SELECT " + column + " AS k, count(*) AS n FROM customer c WHERE " + RealCustomers.NOT_TEST_C + " GROUP BY 1")
                .query((rs, n) -> out.put(rs.getString("k"), rs.getLong("n"))).list();
        return out;
    }

    static Breakdown hideSmall(Map<String, Long> counts) {
        List<Count> shown = new ArrayList<>();
        counts.forEach((k, n) -> {
            if (n >= MIN_CELL) {
                shown.add(new Count(k, n));
            }
        });
        return new Breakdown(shown, counts.size() - shown.size());
    }
}
