package vn.shop.crm.customers;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.shipping.CanonicalStatus;
import vn.shop.crm.shipping.Carrier;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Tính lại phân loại khách từ các vận đơn, và truy vấn danh sách/chi tiết khách. */
@Service
public class CustomerService {

    public record CustomerRow(long id, String phone, String name, String address, LocalDateTime lastOrderOn,
                              Segment segment, int successfulPurchases, boolean needsReview, String reviewReasons,
                              String province, String tiktokId, String sourceCodes, LocalDateTime messagedAt, String zaloName) {
        /** Khách chỉ có ID TikTok chưa có số điện thoại: không bao giờ được mời hay nhắn Zalo. */
        public boolean hasPhone() {
            return phone != null;
        }

        public String displayPhone() {
            return phone == null ? "Chưa có số" : vn.shop.crm.common.PhoneNormalizer.toDisplay(phone);
        }

        /** Các nguồn của khách (J&T, Viettel Post, TikTok) theo thứ tự cố định; rỗng nếu chưa rõ. */
        public List<CustomerQuery.Source> sources() {
            List<CustomerQuery.Source> out = new ArrayList<>();
            if (sourceCodes != null && !sourceCodes.isBlank()) {
                for (String code : sourceCodes.split(",")) {
                    out.add(CustomerQuery.Source.valueOf(code));
                }
            }
            return out;
        }

        public boolean messaged() {
            return messagedAt != null;
        }

        /** Tên Zalo khác tên trên đơn (không kể dấu, hoa thường): cần hiện thêm ở danh sách để khỏi nhầm người. */
        public boolean zaloNameDiffers() {
            return zaloName != null && !vn.shop.crm.common.VnText.fold(zaloName).equals(vn.shop.crm.common.VnText.fold(name == null ? "" : name));
        }

        /** Tiêu đề trang chi tiết: tên, không có tên thì số điện thoại, không có số thì ID TikTok. */
        public String headline() {
            if (name != null && !name.isBlank()) {
                return name;
            }
            return phone != null ? displayPhone() : "Khách TikTok " + tiktokId;
        }

        /** Dòng thông tin dưới tiêu đề: số (khi tiêu đề là tên), ID TikTok, khách từ, địa chỉ, khu vực; các phần cách nhau bằng dấu chấm giữa. */
        public String infoLine() {
            List<String> parts = new ArrayList<>();
            if (phone != null && name != null && !name.isBlank()) {
                parts.add(displayPhone());
            }
            if (tiktokId != null) {
                parts.add("ID TikTok: " + tiktokId);
            }
            if (!sources().isEmpty()) {
                parts.add("Khách từ " + sources().stream().map(CustomerQuery.Source::label).collect(Collectors.joining(", ")));
            }
            if (address != null && !address.isEmpty()) {
                parts.add(address);
            }
            provinceInfo().ifPresent(p -> parts.add(p.name() + " (" + p.region().label() + ")"));
            return String.join(" · ", parts);
        }

        public java.util.Optional<vn.shop.crm.geo.Province> provinceInfo() {
            return vn.shop.crm.geo.VnGeo.byCode(province);
        }

        /** Tên tỉnh để hiển thị; "Chưa rõ" khi không đoán được từ địa chỉ. */
        public String provinceLabel() {
            return provinceInfo().map(vn.shop.crm.geo.Province::name).orElse("Chưa rõ");
        }

        public String regionLabel() {
            return provinceInfo().map(p -> p.region().label()).orElse("Chưa rõ");
        }

        public List<String> reviewReasonLabels() {
            if (reviewReasons == null || reviewReasons.isBlank()) {
                return List.of();
            }
            List<String> labels = new ArrayList<>();
            for (String code : reviewReasons.split(",")) {
                try {
                    labels.add(CustomerClassifier.ReviewReason.valueOf(code).label());
                } catch (IllegalArgumentException e) {
                    labels.add(code);
                }
            }
            return labels;
        }
    }

    public record ShipmentRow(long id, Carrier carrier, String trackingNo, String orderRef, String rawStatus,
                              CanonicalStatus status, LocalDateTime createdOn, LocalDateTime deliveredOn,
                              String goods) {
    }

    public record Page<T>(List<T> items, long total, int page, int size) {
        public int totalPages() {
            return (int) Math.max(1, (total + size - 1) / size);
        }

        public boolean hasPrevious() {
            return page > 1;
        }

        public boolean hasNext() {
            return page < totalPages();
        }
    }

    public record Detail(CustomerRow customer, CustomerClassifier.Classification classification,
                         Map<Long, ShipmentRow> shipments) {
    }

    private record ShipmentWithContact(ShipmentRow shipment, String name, String address) {
    }

    private final JdbcClient jdbc;
    private final java.time.Clock clock;
    private final vn.shop.crm.contact.ExchangeMarkers exchangeMarkers;

    public CustomerService(JdbcClient jdbc, java.time.Clock clock, vn.shop.crm.contact.ExchangeMarkers exchangeMarkers) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.exchangeMarkers = exchangeMarkers;
    }

    /**
     * Nhóm hàng khách đã mua (đơn giao thành công), cho dòng "Đã mua: ..." ở bảng khách. Cùng cách phân nhóm với bộ lọc chiến dịch: nhóm đã duyệt
     * từ sản phẩm TikTok hoặc kết quả AI đã áp dụng, không thì từ khóa trên tên hàng. Khách chưa có đơn giao thành công thì không có trong kết quả;
     * khách chỉ có đơn không rõ tên hàng thì là "Chưa rõ tên hàng".
     */
    public Map<Long, String> boughtGroupLabels(java.util.Collection<Long> customerIds) {
        if (customerIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, java.util.EnumSet<vn.shop.crm.contact.ProductGroup>> groups = new java.util.HashMap<>();
        jdbc.sql("SELECT c.id AS id, s.goods AS goods, " + vn.shop.crm.products.ProductGroupSql.ASSIGNED_ARRAY + " AS assigned "
                        + "FROM customer c JOIN shipment s ON s.receiver_phone = c.phone AND s.canonical_status = 'DELIVERED' "
                        + "WHERE c.id IN (:ids)")
                .param("ids", customerIds)
                .query((rs, n) -> {
                    var assigned = rs.getArray("assigned") == null ? null : (String[]) rs.getArray("assigned").getArray();
                    groups.computeIfAbsent(rs.getLong("id"), k -> java.util.EnumSet.noneOf(vn.shop.crm.contact.ProductGroup.class))
                            .addAll(vn.shop.crm.contact.ProductGroup.of(rs.getString("goods"), assigned));
                    return 0;
                }).list();
        Map<Long, String> out = new java.util.HashMap<>();
        groups.forEach((id, set) -> {
            if (set.size() > 1) {
                set.remove(vn.shop.crm.contact.ProductGroup.CHUA_RO);
            }
            out.put(id, set.stream().map(vn.shop.crm.contact.ProductGroup::label).collect(java.util.stream.Collectors.joining(", ")));
        });
        return out;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    // ---------- tính lại ----------

    @Transactional
    public void recalculate(Collection<String> phones) {
        Set<String> distinct = new LinkedHashSet<>();
        for (String phone : phones) {
            if (phone != null && !phone.isBlank()) {
                distinct.add(phone);
            }
        }
        var markers = exchangeSignals();
        distinct.forEach(phone -> recalculateOne(phone, markers));
    }

    @Transactional
    public int recalculateAll() {
        List<String> phones = jdbc.sql("SELECT DISTINCT receiver_phone FROM shipment")
                .query(String.class).list();
        recalculate(phones);
        // Không tự xóa khách (và số điện thoại) nào ở đây: chủ shop quyết định, chỉ xóa bằng thao tác "Xóa dữ liệu khách" trên giao diện.
        return phones.size();
    }

    private void recalculateOne(String phone, ExchangeRule.Signals markers) {
        List<ShipmentWithContact> rows = jdbc.sql("""
                        SELECT id, carrier, tracking_no, order_ref, raw_status, canonical_status,
                               created_on, delivered_on, goods, receiver_name, receiver_address
                        FROM shipment WHERE receiver_phone = :phone
                        """)
                .param("phone", phone)
                .query(CustomerService::mapShipmentWithContact).list();
        if (rows.isEmpty()) {
            // Không còn vận đơn nào (ví dụ hãng sửa số điện thoại của đơn): KHÔNG tự xóa khách hay số điện thoại (quy tắc 5a của CLAUDE.md).
            // Giữ bản ghi, chỉ đưa về "chưa mua thành công" để không còn bị coi là khách đã mua; chủ shop tự xóa trên giao diện nếu muốn.
            jdbc.sql("""
                            UPDATE customer SET segment = :segment, successful_purchases = 0, last_order_on = NULL, needs_review = FALSE,
                                   review_reasons = '', calculated_at = now(), calc_version = :calcVersion
                            WHERE phone = :phone""")
                    .param("segment", CustomerClassifier.classify(List.of(), now()).segment().name())
                    .param("calcVersion", CALC_VERSION).param("phone", phone).update();
            return;
        }
        List<CustomerClassifier.ShipmentFact> facts = rows.stream().map(r -> toFact(r.shipment(), markers)).toList();
        CustomerClassifier.Classification result = CustomerClassifier.classify(facts, now());

        Comparator<ShipmentWithContact> newestLast = Comparator
                .comparing((ShipmentWithContact r) -> r.shipment().createdOn(),
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparingLong(r -> r.shipment().id());
        List<ShipmentWithContact> sorted = rows.stream().sorted(newestLast).toList();
        String name = latestNonBlank(sorted, ShipmentWithContact::name);
        String address = latestNonBlank(sorted, ShipmentWithContact::address);
        // Vận đơn không có địa chỉ mà khách đã có địa chỉ từ file đơn TikTok: tỉnh vẫn tính từ địa chỉ đang giữ.
        String addressForProvince = address != null ? address
                : jdbc.sql("SELECT address FROM customer WHERE phone = :phone").param("phone", phone).query(String.class).optional().orElse(null);
        // "Mua gần nhất" = ngày của đơn giao thành công gần nhất (không tính đơn hủy/hoàn/kẹt); chưa có thì để trống.
        LocalDateTime lastOrder = result.lastSuccessfulOn();
        String reasons = result.reasons().stream().map(Enum::name).sorted().collect(Collectors.joining(","));

        jdbc.sql("""
                        INSERT INTO customer (phone, name, address, last_order_on, segment, successful_purchases,
                                              needs_review, review_reasons, calculated_at, province, geo_version,
                                              calc_version)
                        VALUES (:phone, :name, :address, :lastOrder, :segment, :count, :review, :reasons, now(),
                                COALESCE(CAST(:province AS TEXT), (SELECT g.province FROM province_guess g JOIN customer cu ON cu.id = g.customer_id
                                                                     WHERE cu.phone = :phone AND g.state = 'ACCEPTED' AND g.tail_hash = :tailHash)),
                                :geoVersion, :calcVersion)
                        ON CONFLICT (phone) DO UPDATE SET
                            -- khách đã có tên/địa chỉ từ file đơn TikTok mà vận đơn chưa có thì giữ, không xóa thành trống
                            name = COALESCE(EXCLUDED.name, customer.name), address = COALESCE(EXCLUDED.address, customer.address),
                            last_order_on = EXCLUDED.last_order_on, segment = EXCLUDED.segment,
                            successful_purchases = EXCLUDED.successful_purchases,
                            needs_review = EXCLUDED.needs_review, review_reasons = EXCLUDED.review_reasons,
                            province = EXCLUDED.province, geo_version = EXCLUDED.geo_version,
                            calc_version = EXCLUDED.calc_version, calculated_at = now()
                        """)
                .param("phone", phone)
                .param("name", name, Types.VARCHAR)
                .param("address", address, Types.VARCHAR)
                .param("lastOrder", lastOrder == null ? null : Timestamp.valueOf(lastOrder), Types.TIMESTAMP)
                .param("segment", result.segment().name())
                .param("count", result.successfulPurchases())
                .param("review", result.needsReview())
                .param("reasons", reasons)
                .param("province", vn.shop.crm.geo.VnGeo.detect(addressForProvince).map(vn.shop.crm.geo.Province::code).orElse(null),
                        Types.VARCHAR)
                .param("tailHash", vn.shop.crm.geo.ProvinceTail.hash(addressForProvince), Types.VARCHAR)
                .param("geoVersion", vn.shop.crm.geo.VnGeo.VERSION)
                .param("calcVersion", CALC_VERSION)
                .update();
    }

    /**
     * Phiên bản cách tính khách (cột "Mua gần nhất", đơn kẹt...). Tăng số này khi đổi cách tính để khi khởi động
     * hệ thống tính lại các khách còn ở phiên bản cũ.
     */
    public static final int CALC_VERSION = 6; // 6: đơn đổi, gửi bù, trả hàng không tính là lần mua (ExchangeRule, 16/12/2026); 5: đơn kẹt/lạ cũ không còn gắn cờ khi đã có đơn mới hơn; 4: bỏ cờ cần kiểm tra khi chỉ thiếu mã đơn; 3: V24 gán nghĩa J&T + nâng đơn theo file đối soát

    /**
     * Tính lại khách cần tính lại vì: (1) còn ở phiên bản cách tính cũ, (2) có đơn "đang chạy" vừa quá ngưỡng kẹt
     * (thời gian trôi qua làm trạng thái đổi dù không có file mới), (3) đang bị gắn cờ kẹt mà không còn đơn kẹt.
     *
     * @return số khách đã tính lại
     */
    @Transactional
    public int refreshStale() {
        List<String> openNames = vn.shop.crm.shipping.StaleOrders.openNames();
        Set<String> phones = new LinkedHashSet<>(jdbc.sql("SELECT phone FROM customer WHERE phone IS NOT NULL AND calc_version < :v")
                .param("v", CALC_VERSION).query(String.class).list());
        phones.addAll(jdbc.sql("""
                        SELECT DISTINCT s.receiver_phone FROM shipment s
                        LEFT JOIN customer c ON c.phone = s.receiver_phone
                        WHERE s.canonical_status IN (:open) AND s.created_on < :cutoff
                          AND (c.id IS NULL OR c.review_reasons NOT LIKE :flag)""")
                .param("open", openNames).param("cutoff", Timestamp.valueOf(vn.shop.crm.shipping.StaleOrders.cutoff(now())))
                .param("flag", "%" + CustomerClassifier.ReviewReason.STALE_OPEN_ORDER.name() + "%")
                .query(String.class).list());
        phones.addAll(jdbc.sql("SELECT phone FROM customer WHERE review_reasons LIKE :flag")
                .param("flag", "%" + CustomerClassifier.ReviewReason.STALE_OPEN_ORDER.name() + "%")
                .query(String.class).list());
        recalculate(phones);
        return phones.size();
    }

    private static String latestNonBlank(List<ShipmentWithContact> oldestFirst,
                                         java.util.function.Function<ShipmentWithContact, String> getter) {
        for (int i = oldestFirst.size() - 1; i >= 0; i--) {
            String value = getter.apply(oldestFirst.get(i));
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    /** Từ khóa đơn đổi và các tên hàng AI đã ghi là đơn đổi (đã có tác dụng), lấy một lần cho cả lượt tính. */
    private ExchangeRule.Signals exchangeSignals() {
        java.util.Set<String> ai = new java.util.HashSet<>(jdbc.sql("SELECT goods FROM goods_ai_rule WHERE applied AND exchange IS TRUE")
                .query(String.class).list());
        return new ExchangeRule.Signals(exchangeMarkers.get(), ai);
    }
    private static CustomerClassifier.ShipmentFact toFact(ShipmentRow s, ExchangeRule.Signals markers) {
        return new CustomerClassifier.ShipmentFact(s.id(), s.carrier(), s.trackingNo(), s.orderRef(),
                s.status(), s.createdOn(), ExchangeRule.detect(s.goods(), s.orderRef(), s.rawStatus(), markers));
    }

    // ---------- truy vấn ----------

    public Page<CustomerRow> search(Segment segment, boolean reviewOnly, String query, int page, int size) {
        return search(segment, reviewOnly, null, query, page, size);
    }

    /**
     * @param area mã khu vực ({@code R:NAM}, {@code S:...}, {@code P:...}) hoặc {@code U} (chưa rõ); rỗng/sai = tất cả
     */
    public Page<CustomerRow> search(Segment segment, boolean reviewOnly, String area, String query, int page, int size) {
        return search(CustomerQuery.of(segment, reviewOnly, area, query, page), size);
    }

    /**
     * Khách từ đâu: J&T và Viettel Post suy ra từ các vận đơn của khách. Mã cách nhau bằng dấu phẩy theo thứ tự cố định (JT, VTP); rỗng nếu chưa rõ.
     * Từ 16/12/2026 không còn "TikTok": đơn TikTok là kênh bán trên sàn, không phải nguồn khách được mời (rà soát, việc 10).
     */
    private static final String SOURCES_EXPR = """
            concat_ws(',',
                CASE WHEN EXISTS (SELECT 1 FROM shipment sh WHERE sh.receiver_phone = c.phone AND sh.carrier = 'JT_EXPRESS') THEN 'JT' END,
                CASE WHEN EXISTS (SELECT 1 FROM shipment sh WHERE sh.receiver_phone = c.phone AND sh.carrier = 'VIETTEL_POST') THEN 'VTP' END)""";

    /** Giờ gửi Tin 1 (lời mời của khách có giờ gửi = đã nhắn). Mỗi khách tối đa một lời mời nên không nhân dòng. */
    private static final String MESSAGED_EXPR = "(SELECT i.sent_at FROM invitation i WHERE i.customer_id = c.id)";

    private static final String SELECT_COLUMNS = """
            SELECT c.id, c.phone, c.name, c.address, c.last_order_on, c.segment, c.successful_purchases,
                   c.needs_review, c.review_reasons, c.province, c.tiktok_id, c.zalo_name,
                   %s AS source_codes, %s AS messaged_at\n""".formatted(SOURCES_EXPR, MESSAGED_EXPR);

    /** Khách + cơ sở liên hệ + lời mời + ghi chú. Mỗi bảng nối có tối đa một dòng cho mỗi khách nên không nhân dòng. */
    private static final String FROM_JOINED = """
             FROM customer c
             LEFT JOIN contact_basis b ON b.customer_id = c.id AND b.purpose = '%s'
             LEFT JOIN invitation i ON i.customer_id = c.id
             LEFT JOIN customer_note n ON n.customer_id = c.id""".formatted(vn.shop.crm.contact.ContactService.PURPOSE);

    /** Trạng thái duyệt như chữ hiện trên bảng: sổ từ chối thắng, rồi tới cơ sở liên hệ, không có dòng thì chờ duyệt. */
    private static final String APPROVAL_EXPR = """
            CASE WHEN EXISTS (SELECT 1 FROM suppression s WHERE s.phone_hash = encode(sha256(convert_to(c.phone, 'UTF8')), 'hex') AND s.lifted_at IS NULL)
                      THEN 'REFUSED'
                 WHEN b.id IS NULL THEN 'PENDING'
                 WHEN b.status = 'ELIGIBLE' THEN 'ELIGIBLE'
                 WHEN b.status = 'BLOCKED' THEN 'BLOCKED'
                 ELSE 'REFUSED' END""";

    private static final String INVITE_EXPR =
            "CASE WHEN i.status IN ('READY','SENT','CLICKED','FRIENDED','JOINED','CANCELLED') THEN i.status ELSE 'NONE' END";

    /** Thứ tự tỉnh khi sắp xếp theo khu vực: theo miền rồi theo tên; chưa rõ (NULL) luôn xuống cuối. */
    private static final String AREA_RANK_EXPR = areaRankExpr();

    private static String areaRankExpr() {
        List<vn.shop.crm.geo.Province> provinces = new ArrayList<>(vn.shop.crm.geo.VnGeo.all());
        provinces.sort(Comparator.comparing((vn.shop.crm.geo.Province p) -> p.region().ordinal())
                .thenComparing(vn.shop.crm.geo.Province::name));
        StringBuilder sb = new StringBuilder("CASE c.province");
        for (int i = 0; i < provinces.size(); i++) {
            sb.append(" WHEN '").append(provinces.get(i).code().replace("'", "''")).append("' THEN ").append(i);
        }
        return sb.append(" END").toString();
    }

    private static String rankExpr(String expr, List<String> orderedCodes) {
        StringBuilder sb = new StringBuilder("CASE ").append(expr);
        for (int i = 0; i < orderedCodes.size(); i++) {
            sb.append(" WHEN '").append(orderedCodes.get(i)).append("' THEN ").append(i);
        }
        return sb.append(" END").toString();
    }

    private static String orderBy(CustomerQuery q) {
        String expr = switch (q.effectiveSort()) {
            case PHONE -> "c.phone";
            case NAME -> vn.shop.crm.common.VnText.sqlFold("NULLIF(c.name, '')");
            case ADDRESS -> vn.shop.crm.common.VnText.sqlFold("NULLIF(c.address, '')");
            case AREA -> AREA_RANK_EXPR;
            case PURCHASES -> "c.successful_purchases";
            case LAST -> "c.last_order_on";
            case SEGMENT -> rankExpr("c.segment", java.util.Arrays.stream(Segment.values()).map(Enum::name).toList());
            case APPROVAL -> "CASE WHEN c.needs_review THEN 0 ELSE 1 + ("
                    + rankExpr(APPROVAL_EXPR, java.util.Arrays.stream(CustomerQuery.Approval.values())
                    .filter(a -> a != CustomerQuery.Approval.REVIEW).map(Enum::name).toList()) + ") END";
            case INVITE -> rankExpr(INVITE_EXPR, java.util.Arrays.stream(CustomerQuery.Invite.values())
                    .map(Enum::name).toList());
            case NOTE -> vn.shop.crm.common.VnText.sqlFold("NULLIF(n.note, '')");
            case SOURCE -> "NULLIF(" + SOURCES_EXPR + ", '')";
            case MESSAGED -> MESSAGED_EXPR;
        };
        // Trống luôn xuống cuối dù tăng hay giảm; cùng giá trị thì theo mã khách để thứ tự ổn định giữa các trang.
        return " ORDER BY " + expr + (q.effectiveDesc() ? " DESC" : " ASC") + " NULLS LAST, c.id";
    }

    private static String where(CustomerQuery q, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        appendAreas(where, params, q.areas());
        if (!q.segments().isEmpty()) {
            where.append(" AND c.segment IN (:segments)");
            params.put("segments", q.segments().stream().map(Enum::name).toList());
        }
        if (q.review()) {
            where.append(" AND c.needs_review");
        }
        if (q.q() != null) {
            String digits = q.q().replaceAll("\\D", "");
            where.append(" AND (");
            if (!digits.isEmpty()) {
                where.append("replace(c.phone, '+', '') LIKE :qPhone OR ");
                params.put("qPhone", "%" + intlDigits(digits) + "%");
            }
            where.append(vn.shop.crm.common.VnText.sqlFold("c.name")).append(" LIKE :qName ESCAPE '\\' OR ")
                    .append(vn.shop.crm.common.VnText.sqlFold("c.zalo_name")).append(" LIKE :qName ESCAPE '\\')");
            params.put("qName", "%" + vn.shop.crm.common.VnText.likeEscape(vn.shop.crm.common.VnText.fold(q.q())) + "%");
        }
        if (q.phone() != null) {
            String digits = q.phone().replaceAll("\\D", "");
            if (digits.isEmpty()) {
                where.append(" AND FALSE");
            } else {
                where.append(" AND replace(c.phone, '+', '') LIKE :phone");
                params.put("phone", "%" + intlDigits(digits) + "%");
            }
        }
        if (q.name() != null) {
            where.append(" AND (").append(vn.shop.crm.common.VnText.sqlFold("c.name")).append(" LIKE :name ESCAPE '\\' OR ")
                    .append(vn.shop.crm.common.VnText.sqlFold("c.zalo_name")).append(" LIKE :name ESCAPE '\\')");
            params.put("name", "%" + vn.shop.crm.common.VnText.likeEscape(vn.shop.crm.common.VnText.fold(q.name())) + "%");
        }
        if (q.address() != null) {
            where.append(" AND ").append(vn.shop.crm.common.VnText.sqlFold("c.address")).append(" LIKE :address ESCAPE '\\'");
            params.put("address", "%" + vn.shop.crm.common.VnText.likeEscape(vn.shop.crm.common.VnText.fold(q.address())) + "%");
        }
        if (q.buyFrom() != null) {
            where.append(" AND c.successful_purchases >= :buyFrom");
            params.put("buyFrom", q.buyFrom());
        }
        if (q.buyTo() != null) {
            where.append(" AND c.successful_purchases <= :buyTo");
            params.put("buyTo", q.buyTo());
        }
        if (q.lastFrom() != null) {
            where.append(" AND c.last_order_on >= :lastFrom");
            params.put("lastFrom", Timestamp.valueOf(q.lastFrom().atStartOfDay()));
        }
        if (q.lastTo() != null) {
            where.append(" AND c.last_order_on < :lastTo");
            params.put("lastTo", Timestamp.valueOf(q.lastTo().plusDays(1).atStartOfDay()));
        }
        if (!q.approvals().isEmpty()) {
            // Khách cần kiểm tra hiện "Cần kiểm tra" thay cho trạng thái duyệt nên không nằm trong các nhóm còn lại.
            List<String> parts = new ArrayList<>();
            if (q.approvals().contains(CustomerQuery.Approval.REVIEW)) {
                parts.add("c.needs_review");
            }
            List<String> codes = q.approvals().stream().filter(a -> a != CustomerQuery.Approval.REVIEW).map(Enum::name).toList();
            if (!codes.isEmpty()) {
                parts.add("(NOT c.needs_review AND (" + APPROVAL_EXPR + ") IN (:approvals))");
                params.put("approvals", codes);
            }
            where.append(" AND (").append(String.join(" OR ", parts)).append(")");
        }
        if (!q.invites().isEmpty()) {
            where.append(" AND (").append(INVITE_EXPR).append(") IN (:invites)");
            params.put("invites", q.invites().stream().map(Enum::name).toList());
        }
        if (!q.sources().isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (CustomerQuery.Source src : q.sources()) {
                parts.add(switch (src) {
                    case JT -> "EXISTS (SELECT 1 FROM shipment sh WHERE sh.receiver_phone = c.phone AND sh.carrier = 'JT_EXPRESS')";
                    case VTP -> "EXISTS (SELECT 1 FROM shipment sh WHERE sh.receiver_phone = c.phone AND sh.carrier = 'VIETTEL_POST')";
                    case TIKTOK -> "c.tiktok_seen_at IS NOT NULL";
                    case NO_PHONE -> "c.phone IS NULL";
                });
            }
            where.append(" AND (").append(String.join(" OR ", parts)).append(")");
        }
        if (q.messageds().size() == 1) {
            where.append(" AND ").append(MESSAGED_EXPR)
                    .append(q.messageds().contains(CustomerQuery.Messaged.YES) ? " IS NOT NULL" : " IS NULL");
        }
        if (q.notes().size() == 1) {
            where.append(q.notes().contains(CustomerQuery.NoteFilter.HAS)
                    ? " AND COALESCE(n.note, '') <> ''" : " AND COALESCE(n.note, '') = ''");
        }
        return where.toString();
    }

    /** Số điện thoại nhập kiểu 0912... khớp với dạng lưu 84912... (E.164 bỏ dấu +). */
    private static String intlDigits(String digits) {
        return digits.startsWith("0") ? "84" + digits.substring(1) : digits;
    }

    /** Lọc, sắp xếp và phân trang ngay trong cơ sở dữ liệu, nên đúng với hàng nghìn khách. */
    public Page<CustomerRow> search(CustomerQuery query, int size) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = where(query, params);
        long total = bind(jdbc.sql("SELECT count(*)" + FROM_JOINED + where), params).query(Long.class).single();
        int safeSize = Math.min(Math.max(size, 1), 200);
        int safePage = Math.max(query.page(), 1);
        String pageSql = SELECT_COLUMNS + FROM_JOINED + where + orderBy(query)
                + " LIMIT " + safeSize + " OFFSET " + ((long) (safePage - 1) * safeSize);
        List<CustomerRow> items = bind(jdbc.sql(pageSql), params).query(CustomerService::mapCustomer).list();
        return new Page<>(items, total, safePage, safeSize);
    }

    /** Số khách khớp đúng một bộ lọc (cùng điều kiện với bảng nên số đếm luôn khớp bảng). */
    public long count(CustomerQuery query) {
        Map<String, Object> params = new LinkedHashMap<>();
        return bind(jdbc.sql("SELECT count(*)" + FROM_JOINED + where(query, params)), params).query(Long.class).single();
    }

    /** Toàn bộ khách theo bộ lọc, dùng để xuất CSV. */
    public List<CustomerRow> listAll(Segment segment, boolean reviewOnly) {
        return listAll(segment, reviewOnly, null);
    }

    public List<CustomerRow> listAll(Segment segment, boolean reviewOnly, String area) {
        return listAll(CustomerQuery.of(segment, reviewOnly, area, null, 1));
    }

    public List<CustomerRow> listAll(CustomerQuery query) {
        Map<String, Object> params = new LinkedHashMap<>();
        String sql = SELECT_COLUMNS + FROM_JOINED + where(query, params) + orderBy(query);
        return bind(jdbc.sql(sql), params).query(CustomerService::mapCustomer).list();
    }

    public Detail detail(long id) {
        CustomerRow customer = jdbc.sql(SELECT_COLUMNS + " FROM customer c WHERE c.id = :id")
                .param("id", id).query(CustomerService::mapCustomer).optional()
                .orElseThrow(() -> new ImportException("Không tìm thấy khách."));
        List<ShipmentRow> shipments = customer.phone() == null ? List.of() : jdbc.sql("""
                        SELECT id, carrier, tracking_no, order_ref, raw_status, canonical_status,
                               created_on, delivered_on, goods, receiver_name, receiver_address
                        FROM shipment WHERE receiver_phone = :phone""")
                .param("phone", customer.phone())
                .query(CustomerService::mapShipmentWithContact).list()
                .stream().map(ShipmentWithContact::shipment).toList();
        Map<Long, ShipmentRow> byId = new LinkedHashMap<>();
        shipments.forEach(s -> byId.put(s.id(), s));
        var markers = exchangeSignals();
        var classification = CustomerClassifier.classify(shipments.stream().map(s -> toFact(s, markers)).toList(), now());
        return new Detail(customer, classification, byId);
    }

    public Map<Segment, Long> countBySegment() {
        Map<Segment, Long> result = new EnumMap<>(Segment.class);
        for (Segment s : Segment.values()) {
            result.put(s, 0L);
        }
        jdbc.sql("SELECT segment, count(*) AS n FROM customer GROUP BY segment")
                .query((rs, i) -> Map.entry(Segment.valueOf(rs.getString("segment")), rs.getLong("n")))
                .list().forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    public long countNeedsReview() {
        return jdbc.sql("SELECT count(*) FROM customer WHERE needs_review").query(Long.class).single();
    }

    /** Số khách theo miền; khóa null = chưa rõ. */
    public Map<vn.shop.crm.geo.Region, Long> countByRegion() {
        Map<vn.shop.crm.geo.Region, Long> result = new EnumMap<>(vn.shop.crm.geo.Region.class);
        for (vn.shop.crm.geo.Region r : vn.shop.crm.geo.Region.values()) {
            result.put(r, 0L);
        }
        jdbc.sql("SELECT province, count(*) AS n FROM customer WHERE province IS NOT NULL GROUP BY province")
                .query((rs, i) -> Map.entry(rs.getString("province"), rs.getLong("n"))).list()
                .forEach(e -> vn.shop.crm.geo.VnGeo.byCode(e.getKey())
                        .ifPresent(p -> result.merge(p.region(), e.getValue(), Long::sum)));
        return result;
    }

    public long countUnknownRegion() {
        return jdbc.sql("SELECT count(*) FROM customer WHERE province IS NULL").query(Long.class).single();
    }

    /** Số khách theo từng tỉnh (chỉ số tổng hợp, không kèm SĐT hay địa chỉ). */
    public Map<String, Long> countByProvince() {
        Map<String, Long> result = new LinkedHashMap<>();
        jdbc.sql("SELECT province, count(*) AS n FROM customer WHERE province IS NOT NULL GROUP BY province ORDER BY n DESC")
                .query((rs, i) -> Map.entry(rs.getString("province"), rs.getLong("n"))).list()
                .forEach(e -> result.put(e.getKey(), e.getValue()));
        return result;
    }

    /**
     * Tính lại tỉnh cho khách có phiên bản cách đoán cũ (khách mới nhập đã có sẵn phiên bản mới). Chỉ đọc địa chỉ
     * đã có trong bảng khách, không gọi dịch vụ bên ngoài.
     */
    @Transactional
    public int refreshProvinces(boolean all) {
        record Row(long id, String address) {
        }
        List<Row> rows = jdbc.sql("SELECT id, address FROM customer" + (all ? "" : " WHERE geo_version < :v"))
                .param("v", vn.shop.crm.geo.VnGeo.VERSION).query((rs, i) -> new Row(rs.getLong("id"), rs.getString("address")))
                .list();
        for (Row r : rows) {
            // Quy tắc không đoán được thì giữ tỉnh mà người đã xác nhận từ gợi ý của AI (nếu địa chỉ chưa đổi), kẻo tính lại làm mất.
            jdbc.sql("""
                            UPDATE customer SET geo_version = :v,
                                province = COALESCE(CAST(:p AS TEXT), (SELECT g.province FROM province_guess g
                                                                       WHERE g.customer_id = customer.id AND g.state = 'ACCEPTED' AND g.tail_hash = :tailHash))
                            WHERE id = :id""")
                    .param("p", vn.shop.crm.geo.VnGeo.detect(r.address()).map(vn.shop.crm.geo.Province::code).orElse(null),
                            Types.VARCHAR)
                    .param("tailHash", vn.shop.crm.geo.ProvinceTail.hash(r.address()), Types.VARCHAR)
                    .param("v", vn.shop.crm.geo.VnGeo.VERSION).param("id", r.id()).update();
        }
        return rows.size();
    }

    /** Nhiều khu vực chọn cùng lúc là HOẶC: khách thuộc bất kỳ khu vực nào đã chọn. */
    private static void appendAreas(StringBuilder where, Map<String, Object> params, List<String> areas) {
        if (areas.isEmpty()) {
            return;
        }
        List<String> parts = new ArrayList<>();
        List<String> codes = new ArrayList<>();
        for (String area : areas) {
            if (vn.shop.crm.geo.GeoArea.UNKNOWN.equals(area)) {
                parts.add("c.province IS NULL");
            } else {
                vn.shop.crm.geo.GeoArea.parse(area).ifPresent(a -> vn.shop.crm.geo.VnGeo.in(a)
                        .forEach(p -> codes.add(p.code())));
            }
        }
        if (!codes.isEmpty()) {
            parts.add("c.province IN (:areaCodes)");
            params.put("areaCodes", codes.stream().distinct().toList());
        }
        if (!parts.isEmpty()) {
            where.append(" AND (").append(String.join(" OR ", parts)).append(")");
        }
    }

    // ---------- helpers ----------

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, Map<String, Object> params) {
        for (Map.Entry<String, Object> e : params.entrySet()) {
            spec = spec.param(e.getKey(), e.getValue());
        }
        return spec;
    }

    private static CustomerRow mapCustomer(ResultSet rs, int i) throws SQLException {
        return new CustomerRow(rs.getLong("id"), rs.getString("phone"), rs.getString("name"),
                rs.getString("address"), toLocal(rs.getTimestamp("last_order_on")),
                Segment.valueOf(rs.getString("segment")), rs.getInt("successful_purchases"),
                rs.getBoolean("needs_review"), rs.getString("review_reasons"), rs.getString("province"),
                rs.getString("tiktok_id"), rs.getString("source_codes"), vietnamTime(rs.getObject("messaged_at", java.time.OffsetDateTime.class)),
                rs.getString("zalo_name"));
    }

    private static ShipmentWithContact mapShipmentWithContact(ResultSet rs, int i) throws SQLException {
        ShipmentRow row = new ShipmentRow(rs.getLong("id"), Carrier.valueOf(rs.getString("carrier")),
                rs.getString("tracking_no"), rs.getString("order_ref"), rs.getString("raw_status"),
                CanonicalStatus.valueOf(rs.getString("canonical_status")),
                toLocal(rs.getTimestamp("created_on")), toLocal(rs.getTimestamp("delivered_on")),
                rs.getString("goods"));
        return new ShipmentWithContact(row, rs.getString("receiver_name"), rs.getString("receiver_address"));
    }

    private static LocalDateTime vietnamTime(java.time.OffsetDateTime t) {
        return t == null ? null : t.atZoneSameInstant(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDateTime();
    }

    private static LocalDateTime toLocal(Timestamp ts) {
        return ts == null ? null : ts.toLocalDateTime();
    }
}
