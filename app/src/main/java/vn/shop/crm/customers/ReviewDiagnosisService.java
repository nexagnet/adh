package vn.shop.crm.customers;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.contact.ExchangeMarkers;
import vn.shop.crm.customers.ReviewDiagnosis.Cause;
import vn.shop.crm.customers.ReviewDiagnosis.Evidence;
import vn.shop.crm.customers.ReviewDiagnosis.MapState;
import vn.shop.crm.shipping.CanonicalStatus;
import vn.shop.crm.shipping.Carrier;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lập "hồ sơ kiểm tra" cho khách bị gắn cờ (xem {@link ReviewDiagnosis}). CHỈ ĐỌC: không ghi gì, không gửi gì ra ngoài.
 * Tính tại lúc xem từ dữ liệu hiện có nên luôn khớp với phân loại đang chạy và không cần cột hay bảng mới.
 */
@Service
public class ReviewDiagnosisService {

    private static final int CHUNK = 500;
    /** Trần khách xét cho bảng tổng hợp, để trang không nặng khi số khách bị cờ tăng bất thường. */
    private static final int SUMMARY_LIMIT = 3000;

    private final JdbcClient jdbc;
    private final Clock clock;
    private final ExchangeMarkers exchangeMarkers;

    public ReviewDiagnosisService(JdbcClient jdbc, Clock clock, ExchangeMarkers exchangeMarkers) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.exchangeMarkers = exchangeMarkers;
    }

    /** Một dòng của bảng tổng hợp. */
    public record Group(Cause cause, long customers) {
    }

    public record Summary(List<Group> groups, long total, boolean truncated) {
        public boolean isEmpty() {
            return total == 0;
        }
    }

    /** Hồ sơ của một khách; rỗng nếu khách không còn lý do nào bị gắn cờ theo dữ liệu hiện tại. */
    public java.util.Optional<ReviewDiagnosis> forCustomer(String phone) {
        if (phone == null) {
            return java.util.Optional.empty(); // khách chỉ có ID TikTok chưa có số: chưa có đơn nào để chẩn đoán
        }
        return java.util.Optional.ofNullable(diagnose(List.of(phone)).get(phone));
    }

    /** Đếm khách bị gắn cờ theo nguyên nhân chi tiết (nhiều nhất trước). */
    public Summary summary() {
        List<String> phones = jdbc.sql("SELECT phone FROM customer WHERE needs_review ORDER BY id LIMIT " + (SUMMARY_LIMIT + 1))
                .query(String.class).list();
        boolean truncated = phones.size() > SUMMARY_LIMIT;
        if (truncated) {
            phones = phones.subList(0, SUMMARY_LIMIT);
        }
        Map<Cause, Long> counts = new EnumMap<>(Cause.class);
        long total = 0;
        for (ReviewDiagnosis d : diagnose(phones).values()) {
            counts.merge(d.cause(), 1L, Long::sum);
            total++;
        }
        List<Group> groups = counts.entrySet().stream().map(e -> new Group(e.getKey(), e.getValue()))
                .sorted((a, b) -> Long.compare(b.customers(), a.customers())).toList();
        return new Summary(groups, total, truncated);
    }

    private record Row(long id, Carrier carrier, String trackingNo, String orderRef, String rawStatus, String statusKey,
                       CanonicalStatus status, LocalDateTime createdOn, String goods, String phone) {
    }

    /** Hồ sơ theo số điện thoại khách (chỉ khách đang có lý do bị gắn cờ). */
    Map<String, ReviewDiagnosis> diagnose(Collection<String> phones) {
        LocalDateTime now = LocalDateTime.now(clock);
        Map<String, List<Row>> byPhone = new LinkedHashMap<>();
        List<String> all = new ArrayList<>(phones);
        for (int from = 0; from < all.size(); from += CHUNK) {
            List<String> chunk = all.subList(from, Math.min(from + CHUNK, all.size()));
            jdbc.sql("""
                            SELECT id, carrier, tracking_no, order_ref, raw_status, status_key, canonical_status, created_on, goods,
                                   receiver_phone
                            FROM shipment WHERE receiver_phone IN (:phones)""")
                    .param("phones", chunk)
                    .query((rs, i) -> new Row(rs.getLong("id"), Carrier.valueOf(rs.getString("carrier")),
                            rs.getString("tracking_no"), rs.getString("order_ref"), rs.getString("raw_status"),
                            rs.getString("status_key"), CanonicalStatus.valueOf(rs.getString("canonical_status")),
                            rs.getObject("created_on", LocalDateTime.class), rs.getString("goods"), rs.getString("receiver_phone")))
                    .list().forEach(r -> byPhone.computeIfAbsent(r.phone(), k -> new ArrayList<>()).add(r));
        }

        // Đơn gây cờ của từng khách = đơn mới nhất theo đúng phân loại đang chạy.
        record Trigger(Row row, CustomerClassifier.Classification classification) {
        }
        Map<String, Trigger> triggers = new LinkedHashMap<>();
        byPhone.forEach((phone, rows) -> {
            var facts = rows.stream().map(r -> new CustomerClassifier.ShipmentFact(r.id(), r.carrier(), r.trackingNo(), r.orderRef(),
                    r.status(), r.createdOn())).toList();
            var classification = CustomerClassifier.classify(facts, now);
            if (!classification.needsReview()) {
                return;
            }
            Row latest = rows.stream().filter(r -> r.createdOn() != null)
                    .max(java.util.Comparator.comparing(Row::createdOn).thenComparingLong(Row::id))
                    .orElseGet(() -> rows.stream().max(java.util.Comparator.comparingLong(Row::id)).orElseThrow());
            triggers.put(phone, new Trigger(latest, classification));
        });
        if (triggers.isEmpty()) {
            return Map.of();
        }

        List<Long> ids = triggers.values().stream().map(t -> t.row().id()).toList();
        List<String> jtTrackings = triggers.values().stream().map(Trigger::row)
                .filter(r -> r.carrier() == Carrier.JT_EXPRESS).map(Row::trackingNo).distinct().toList();
        Map<Long, Integer> history = historyCounts(ids);
        Map<String, Settlement> settlements = settlements(jtTrackings);
        Map<String, CanonicalStatus> mapping = mappings();
        Map<String, Long> sameUnknown = unknownCounts();
        LocalDate settlementTo = jtTrackings.isEmpty() ? null : latestSettlementTo();
        ExchangeMarkers.Markers markers = exchangeMarkers.get();

        Map<String, ReviewDiagnosis> result = new LinkedHashMap<>();
        triggers.forEach((phone, t) -> {
            Row r = t.row();
            boolean unknown = r.status() == CanonicalStatus.UNKNOWN;
            String key = r.carrier().name() + "|" + r.statusKey();
            MapState state = !mapping.containsKey(key) ? MapState.UNMAPPED
                    : mapping.get(key) == CanonicalStatus.UNKNOWN ? MapState.MAPPED_UNKNOWN : MapState.MAPPED_OTHER;
            Settlement s = settlements.getOrDefault(r.trackingNo(), Settlement.NONE);
            int age = r.createdOn() == null ? 0 : (int) Math.max(0, Duration.between(r.createdOn(), now).toDays());
            result.put(phone, ReviewDiagnosis.decide(new Evidence(r.id(), r.carrier(), unknown, r.rawStatus(), state,
                    sameUnknown.getOrDefault(key, 0L), age, r.createdOn() == null ? null : r.createdOn().toLocalDate(),
                    history.getOrDefault(r.id(), 0), t.classification().successfulPurchases(),
                    r.carrier() == Carrier.JT_EXPRESS ? s.lines() : 0, s.returnFee(), s.signed(),
                    r.carrier() == Carrier.JT_EXPRESS && s.proven(), settlementTo, exchangeWord(markers, r))));
        });
        return result;
    }

    private record Settlement(int lines, boolean returnFee, boolean signed, boolean proven) {
        static final Settlement NONE = new Settlement(0, false, false, false);
    }

    /** Cùng định nghĩa "bằng chứng giao thành công" với việc nhập file đối soát: có ký nhận, đã thu COD, không có phí hoàn ở kỳ nào. */
    private Map<String, Settlement> settlements(List<String> trackings) {
        Map<String, Settlement> result = new HashMap<>();
        for (int from = 0; from < trackings.size(); from += CHUNK) {
            List<String> chunk = trackings.subList(from, Math.min(from + CHUNK, trackings.size()));
            jdbc.sql("""
                            SELECT l.tracking_no, count(*) AS n,
                                   bool_or(l.return_fee > 0) AS has_return,
                                   bool_or(l.signed_at IS NOT NULL) AS has_signed,
                                   bool_or(l.signed_at IS NOT NULL AND l.cod_collected > 0 AND l.return_fee = 0) AS has_collected
                            FROM settlement_line l JOIN settlement_period p ON p.id = l.period_id
                            WHERE p.carrier = 'JT_EXPRESS' AND l.tracking_no IN (:t)
                            GROUP BY l.tracking_no""")
                    .param("t", chunk)
                    .query((rs, i) -> Map.entry(rs.getString("tracking_no"), new Settlement(rs.getInt("n"),
                            rs.getBoolean("has_return"), rs.getBoolean("has_signed"),
                            rs.getBoolean("has_collected") && !rs.getBoolean("has_return"))))
                    .list().forEach(e -> result.put(e.getKey(), e.getValue()));
        }
        return result;
    }

    private LocalDate latestSettlementTo() {
        return jdbc.sql("SELECT max(period_to) FROM settlement_period WHERE carrier = 'JT_EXPRESS'")
                .query((rs, i) -> rs.getObject(1, LocalDate.class)).optional().orElse(null);
    }

    private Map<Long, Integer> historyCounts(List<Long> ids) {
        Map<Long, Integer> result = new HashMap<>();
        for (int from = 0; from < ids.size(); from += CHUNK) {
            List<Long> chunk = ids.subList(from, Math.min(from + CHUNK, ids.size()));
            jdbc.sql("SELECT shipment_id, count(*) AS n FROM shipment_status_history WHERE shipment_id IN (:ids) GROUP BY shipment_id")
                    .param("ids", chunk)
                    .query((rs, i) -> Map.entry(rs.getLong("shipment_id"), rs.getInt("n"))).list()
                    .forEach(e -> result.put(e.getKey(), e.getValue()));
        }
        return result;
    }

    private Map<String, CanonicalStatus> mappings() {
        Map<String, CanonicalStatus> result = new HashMap<>();
        jdbc.sql("SELECT carrier, status_key, canonical_status FROM status_mapping")
                .query((rs, i) -> Map.entry(rs.getString("carrier") + "|" + rs.getString("status_key"),
                        CanonicalStatus.valueOf(rs.getString("canonical_status"))))
                .list().forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    private Map<String, Long> unknownCounts() {
        Map<String, Long> result = new HashMap<>();
        jdbc.sql("SELECT carrier, status_key, count(*) AS n FROM shipment WHERE canonical_status = 'UNKNOWN' GROUP BY carrier, status_key")
                .query((rs, i) -> Map.entry(rs.getString("carrier") + "|" + rs.getString("status_key"), rs.getLong("n")))
                .list().forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    /** Từ khóa đơn đổi (do chủ shop khai) khớp với đơn, giống cách bộ lọc đơn đổi so khớp; null nếu không khớp. */
    private static String exchangeWord(ExchangeMarkers.Markers m, Row r) {
        if (m == null || m.isEmpty()) {
            return null;
        }
        String w = firstMatch(m.orderRef(), r.orderRef());
        if (w == null) {
            w = firstMatch(m.goods(), r.goods());
        }
        return w != null ? w : firstMatch(m.status(), r.rawStatus());
    }

    private static String firstMatch(List<String> words, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return words.stream().filter(lower::contains).findFirst().orElse(null);
    }
}
