package vn.shop.crm.tiktok;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.shop.crm.common.PhoneNormalizer;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Danh sách khách mua trên TikTok (chủ dự án yêu cầu 18/12/2026): khóa là số điện thoại nếu file có số ĐẦY ĐỦ, không thì ID tài khoản TikTok.
 *
 * <p><strong>Cách ly tuyệt đối khỏi luồng mời Zalo.</strong> Bảng {@code tiktok_buyer} và {@code tiktok_buyer_order} chỉ được đọc, ghi trong gói
 * {@code vn.shop.crm.tiktok}; không khóa ngoại tới {@code customer}, {@code invitation} hay chiến dịch, và KHÔNG bao giờ nối hay gộp với khách
 * J&amp;T/Viettel Post dù trùng số điện thoại. Test {@code TikTokBuyerIsolationTest} quét mã nguồn để khóa điều này: không gói nào khác được nhắc tới tên
 * hai bảng. Khách TikTok phục vụ việc khác, không dùng để nhắn Zalo.
 *
 * <p>Lưu tối thiểu: ID TikTok (chữ thường), số điện thoại (chỉ khi đầy đủ, đã chuẩn hóa), mã đơn, mã vận đơn, giờ đặt đơn. Không lưu tên, địa chỉ
 * hay lời nhắn của người mua. Không bao giờ tự xóa khách: chỉ chủ shop bấm xóa từng người.
 */
@Service
public class TikTokBuyerService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    static final int MAX_ID = 100;
    static final int MAX_ORDER_REF = 100;
    static final int LIST_LIMIT = 300;

    /** Một đơn đã đọc từ file: người mua (số hoặc ID, ít nhất một) và đơn. */
    public record Row(String orderRef, String trackingNo, String tiktokId, String phone, LocalDateTime orderedAt) {
    }

    /** Kết quả (hoặc dự tính khi xem trước). {@code withPhone}: số người mua có số điện thoại đầy đủ trong lần nhập này. */
    public record Result(int buyers, int newBuyers, int withPhone, int orders, int newOrders, int conflicts)
            implements java.io.Serializable {
        public static final Result EMPTY = new Result(0, 0, 0, 0, 0, 0);
    }

    public record Overview(long buyers, long withPhone, long idOnly, long orders) {
    }

    public record BuyerRow(long id, String tiktokId, String phoneDisplay, long orders, OffsetDateTime firstOrder,
                           OffsetDateTime lastOrder, List<String> products) {
    }

    private final JdbcClient jdbc;

    public TikTokBuyerService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ================= chuẩn hóa =================

    /**
     * Số điện thoại người mua: chỉ nhận khi ĐẦY ĐỦ và hợp lệ. TikTok che số ("(+84)******12", "09****5678") thì trả rỗng, khi đó khách được định danh
     * bằng ID TikTok. Không bao giờ suy đoán các chữ số bị che.
     */
    public static Optional<String> phone(String raw) {
        if (raw == null || raw.isBlank() || raw.contains("*") || raw.toLowerCase().contains("x")) {
            return Optional.empty();
        }
        return PhoneNormalizer.firstValid(raw);
    }

    /** ID tài khoản TikTok: chữ thường, bỏ "@" đầu; ID bị che (có dấu *) hoặc rỗng thì không dùng. */
    public static Optional<String> tiktokId(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String t = raw.strip();
        if (t.startsWith("@")) {
            t = t.substring(1).strip();
        }
        if (t.isEmpty() || t.contains("*") || t.equals("-")) {
            return Optional.empty();
        }
        t = t.toLowerCase(java.util.Locale.ROOT);
        return Optional.of(t.length() > MAX_ID ? t.substring(0, MAX_ID) : t);
    }

    /** Trạng thái đơn đã hủy (tiếng Anh hoặc tiếng Việt): đơn hủy không tính là khách mua. */
    public static boolean cancelled(String status) {
        if (status == null) {
            return false;
        }
        String f = vn.shop.crm.contact.ProductGroup.fold(status);
        return f.contains("cancel") || f.contains("huy");
    }

    public static Optional<String> orderRef(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String t = raw.strip();
        if (t.isEmpty() || t.equals("-")) {
            return Optional.empty();
        }
        return Optional.of(t.length() > MAX_ORDER_REF ? t.substring(0, MAX_ORDER_REF) : t);
    }

    // ================= xem trước và ghi =================

    /** Dự tính, không ghi gì. */
    public Result preview(List<Row> input) {
        List<Row> rows = unify(input);
        Map<String, Row> buyers = distinctBuyers(rows);
        Set<String> orders = new HashSet<>();
        rows.forEach(r -> orders.add(r.orderRef()));
        int newBuyers = 0;
        int withPhone = 0;
        int conflicts = 0;
        for (Row r : buyers.values()) {
            Long byPhone = r.phone() == null ? null : idByPhone(r.phone());
            Long byId = r.tiktokId() == null ? null : idByTikTokId(r.tiktokId());
            if (r.phone() != null) {
                withPhone++;
            }
            if (byPhone == null && byId == null) {
                newBuyers++;
            } else if (byPhone != null && byId != null && !byPhone.equals(byId)) {
                conflicts++;
            }
        }
        int newOrders = (int) orders.stream().filter(o -> !orderExists(o)).count();
        return new Result(buyers.size(), newBuyers, withPhone, orders.size(), newOrders, conflicts);
    }

    @Transactional
    public Result record(List<Row> input, long batchId) {
        List<Row> rows = unify(input);
        Map<String, Row> distinct = distinctBuyers(rows);
        Map<String, Long> buyerOfOrder = new LinkedHashMap<>();
        int newBuyers = 0;
        int conflicts = 0;
        Map<String, Long> idsByKey = new LinkedHashMap<>();
        for (Map.Entry<String, Row> e : distinct.entrySet()) {
            Row r = e.getValue();
            Resolved res = resolve(r.tiktokId(), r.phone());
            idsByKey.put(e.getKey(), res.id());
            if (res.created()) {
                newBuyers++;
            }
            if (res.conflict()) {
                conflicts++;
            }
        }
        int newOrders = 0;
        int withPhone = (int) distinct.values().stream().filter(r -> r.phone() != null).count();
        for (Row r : rows) {
            long buyerId = idsByKey.get(key(r));
            if (buyerOfOrder.putIfAbsent(r.orderRef(), buyerId) != null) {
                continue; // đơn nhiều dòng hàng: một lần
            }
            boolean existed = orderExists(r.orderRef());
            // Đơn đã có thì giữ nguyên người mua cũ (một mã đơn không đổi chủ), chỉ bổ sung mã vận đơn và giờ còn thiếu.
            jdbc.sql("""
                            INSERT INTO tiktok_buyer_order (order_ref, buyer_id, tracking_no, ordered_at, last_batch_id)
                            VALUES (:ref, :buyer, :tracking, :at, :batch)
                            ON CONFLICT (order_ref) DO UPDATE SET
                                tracking_no = COALESCE(tiktok_buyer_order.tracking_no, EXCLUDED.tracking_no),
                                ordered_at = COALESCE(tiktok_buyer_order.ordered_at, EXCLUDED.ordered_at),
                                last_batch_id = EXCLUDED.last_batch_id, imported_at = now()""")
                    .param("ref", r.orderRef()).param("buyer", buyerId).param("tracking", r.trackingNo())
                    .param("at", r.orderedAt() == null ? null : r.orderedAt().atZone(ZONE).toOffsetDateTime())
                    .param("batch", batchId).update();
            if (!existed) {
                newOrders++;
            }
        }
        return new Result(distinct.size(), newBuyers, withPhone, buyerOfOrder.size(), newOrders, conflicts);
    }

    private record Resolved(long id, boolean created, boolean conflict) {
    }

    /**
     * Tìm hoặc tạo người mua. Có số thì khớp theo số trước, rồi theo ID; một người đã có ID, nay file có thêm số thì bổ sung số (và ngược lại).
     * Nếu số và ID đang thuộc HAI người khác nhau thì giữ người khớp số, không gộp và không đổi ai (báo là xung đột để chủ shop biết).
     */
    private Resolved resolve(String tiktokId, String phone) {
        Long byPhone = phone == null ? null : idByPhone(phone);
        Long byId = tiktokId == null ? null : idByTikTokId(tiktokId);
        if (byPhone != null && byId != null && !byPhone.equals(byId)) {
            return new Resolved(byPhone, false, true);
        }
        Long id = byPhone != null ? byPhone : byId;
        if (id == null) {
            long created = jdbc.sql("INSERT INTO tiktok_buyer (tiktok_id, phone) VALUES (:i, :p) RETURNING id")
                    .param("i", tiktokId).param("p", phone).query(Long.class).single();
            return new Resolved(created, true, false);
        }
        if (phone != null && byPhone == null) {
            jdbc.sql("UPDATE tiktok_buyer SET phone = :p WHERE id = :id AND phone IS NULL").param("p", phone).param("id", id).update();
        }
        if (tiktokId != null && byId == null) {
            jdbc.sql("UPDATE tiktok_buyer SET tiktok_id = :i WHERE id = :id AND tiktok_id IS NULL").param("i", tiktokId).param("id", id).update();
        }
        return new Resolved(id, false, false);
    }

    private static String key(Row r) {
        return r.phone() != null ? "p:" + r.phone() : "i:" + r.tiktokId();
    }

    /**
     * Gộp một lần cho CẢ xem trước lẫn ghi: dòng chỉ có ID mà ở dòng khác của cùng file cùng ID có kèm số thì coi là cùng người và dùng số đó.
     * Mọi bước sau đều dùng đúng danh sách này, nên khóa người mua của từng đơn luôn có trong danh sách người mua.
     */
    private static List<Row> unify(List<Row> rows) {
        Map<String, String> phoneOfId = new LinkedHashMap<>();
        for (Row r : rows) {
            if (r.phone() != null && r.tiktokId() != null) {
                phoneOfId.putIfAbsent(r.tiktokId(), r.phone());
            }
        }
        List<Row> out = new ArrayList<>(rows.size());
        for (Row r : rows) {
            out.add(r.phone() == null && r.tiktokId() != null && phoneOfId.containsKey(r.tiktokId())
                    ? new Row(r.orderRef(), r.trackingNo(), r.tiktokId(), phoneOfId.get(r.tiktokId()), r.orderedAt()) : r);
        }
        return out;
    }

    /** Mỗi người một dòng đại diện (danh sách đã qua {@link #unify}). */
    private static Map<String, Row> distinctBuyers(List<Row> rows) {
        Map<String, Row> out = new LinkedHashMap<>();
        for (Row r : rows) {
            out.putIfAbsent(key(r), r);
        }
        return out;
    }

    private Long idByPhone(String phone) {
        return jdbc.sql("SELECT id FROM tiktok_buyer WHERE phone = :p").param("p", phone).query(Long.class).optional().orElse(null);
    }

    private Long idByTikTokId(String id) {
        return jdbc.sql("SELECT id FROM tiktok_buyer WHERE tiktok_id = :i").param("i", id).query(Long.class).optional().orElse(null);
    }

    private boolean orderExists(String ref) {
        return jdbc.sql("SELECT count(*) FROM tiktok_buyer_order WHERE order_ref = :r").param("r", ref).query(Long.class).single() > 0;
    }

    // ================= xem danh sách =================

    public Overview overview() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM tiktok_buyer) AS buyers,
                               (SELECT count(*) FROM tiktok_buyer WHERE phone IS NOT NULL) AS with_phone,
                               (SELECT count(*) FROM tiktok_buyer WHERE phone IS NULL) AS id_only,
                               (SELECT count(*) FROM tiktok_buyer_order) AS orders""")
                .query((rs, i) -> new Overview(rs.getLong("buyers"), rs.getLong("with_phone"), rs.getLong("id_only"), rs.getLong("orders")))
                .single();
    }

    /** Khách TikTok, đơn gần nhất trước. {@code q}: một phần ID TikTok hoặc số điện thoại. */
    public List<BuyerRow> buyers(String q) {
        String text = q == null ? "" : q.strip().toLowerCase(java.util.Locale.ROOT);
        String digits = text.replaceAll("\\D", "");
        if (digits.startsWith("0")) {
            digits = digits.substring(1); // số lưu dạng +84...
        }
        if (digits.length() < 3) {
            digits = "";
        }
        return jdbc.sql("""
                        SELECT b.id, b.tiktok_id, b.phone,
                               (SELECT count(*) FROM tiktok_buyer_order o WHERE o.buyer_id = b.id) AS orders,
                               (SELECT min(o.ordered_at) FROM tiktok_buyer_order o WHERE o.buyer_id = b.id) AS first_order,
                               (SELECT max(o.ordered_at) FROM tiktok_buyer_order o WHERE o.buyer_id = b.id) AS last_order,
                               (SELECT array_agg(DISTINCT p.product_name) FROM tiktok_buyer_order o
                                  JOIN tiktok_order_item i ON i.tracking_no = o.tracking_no
                                  JOIN tiktok_product p ON p.product_key = i.product_key
                                 WHERE o.buyer_id = b.id) AS products
                        FROM tiktok_buyer b
                        WHERE (:q = '' OR position(:q in coalesce(b.tiktok_id, '')) > 0
                               OR (:d <> '' AND coalesce(b.phone, '') LIKE '%' || :d || '%'))
                        ORDER BY (SELECT max(o.ordered_at) FROM tiktok_buyer_order o WHERE o.buyer_id = b.id) DESC NULLS LAST, b.id DESC""" + " LIMIT " + LIST_LIMIT)
                .param("q", text).param("d", digits)
                .query((rs, i) -> {
                    List<String> products = new ArrayList<>();
                    java.sql.Array arr = rs.getArray("products");
                    if (arr != null) {
                        for (Object o : (Object[]) arr.getArray()) {
                            products.add(String.valueOf(o));
                        }
                    }
                    String phone = rs.getString("phone");
                    return new BuyerRow(rs.getLong("id"), rs.getString("tiktok_id"),
                            phone == null ? null : PhoneNormalizer.toDisplay(phone), rs.getLong("orders"),
                            rs.getObject("first_order", OffsetDateTime.class), rs.getObject("last_order", OffsetDateTime.class), products);
                }).list();
    }

    /** Chủ shop tự xóa một khách TikTok (xóa luôn các đơn của người đó trong danh sách này; không đụng đơn, khách J&amp;T). */
    @Transactional
    public boolean delete(long id) {
        return jdbc.sql("DELETE FROM tiktok_buyer WHERE id = :id").param("id", id).update() > 0;
    }
}
