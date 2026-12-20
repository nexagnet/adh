package vn.shop.crm.tiktok;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import vn.shop.crm.contact.ProductGroup;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Màn "Sản phẩm gian hàng TikTok" (chủ dự án yêu cầu 18/12/2026): chỉ ĐỌC danh mục sản phẩm lấy từ file đơn TikTok đã nhập ({@code tiktok_product},
 * {@code tiktok_order_item}), kèm nhóm hàng đã gán và số đơn, số khách. Việc gán nhóm vẫn ở trang "Nhóm hàng". Không có giá, tồn kho hay đăng bán.
 */
@Service
public class TikTokShopService {

    static final int LIST_LIMIT = 500;

    /** Bộ lọc nhóm: một nhóm hàng cụ thể, hoặc "chưa gán" (chưa có nhóm đã duyệt). */
    public static final String UNASSIGNED = "chua-gan";

    public record Overview(long products, long assigned, long unassigned, long orders, long buyers) {
    }

    public record Row(String key, String sku, String name, String variation, Set<ProductGroup> groups, Set<ProductGroup> aiGroups,
                      Double aiConfidence, long orders, long buyers, OffsetDateTime firstSeen, OffsetDateTime lastOrdered) {
        public boolean assigned() {
            return groups != null && !groups.isEmpty();
        }

        public boolean hasAi() {
            return aiGroups != null && !aiGroups.isEmpty();
        }
    }

    private final JdbcClient jdbc;

    public TikTokShopService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Overview overview() {
        return jdbc.sql("""
                        SELECT (SELECT count(*) FROM tiktok_product) AS products,
                               (SELECT count(*) FROM tiktok_product WHERE groups IS NOT NULL) AS assigned,
                               (SELECT count(DISTINCT tracking_no) FROM tiktok_order_item) AS orders,
                               (SELECT count(*) FROM tiktok_buyer) AS buyers""")
                .query((rs, i) -> new Overview(rs.getLong("products"), rs.getLong("assigned"),
                        rs.getLong("products") - rs.getLong("assigned"), rs.getLong("orders"), rs.getLong("buyers")))
                .single();
    }

    /**
     * Sản phẩm, nhiều đơn nhất trước. {@code q}: một phần tên, SKU hoặc phân loại (không phân biệt dấu, hoa thường);
     * {@code group}: tên nhóm hàng hoặc {@link #UNASSIGNED}; rỗng là tất cả.
     */
    public List<Row> products(String q, String group) {
        String text = q == null ? "" : ProductGroup.fold(q.strip());
        String g = group == null ? "" : group.strip();
        boolean unassigned = UNASSIGNED.equals(g);
        String byGroup = "";
        if (!g.isEmpty() && !unassigned) {
            try {
                byGroup = ProductGroup.valueOf(g).name();
            } catch (IllegalArgumentException e) {
                byGroup = "";
            }
        }
        List<Row> all = jdbc.sql("""
                        SELECT p.product_key, p.sku, p.product_name, p.variation, p.groups, p.ai_groups, p.ai_confidence, p.first_seen_at,
                               (SELECT count(DISTINCT i.tracking_no) FROM tiktok_order_item i WHERE i.product_key = p.product_key) AS orders,
                               (SELECT count(DISTINCT o.buyer_id) FROM tiktok_order_item i
                                  JOIN tiktok_buyer_order o ON o.tracking_no = i.tracking_no
                                 WHERE i.product_key = p.product_key) AS buyers,
                               (SELECT max(o.ordered_at) FROM tiktok_order_item i
                                  JOIN tiktok_buyer_order o ON o.tracking_no = i.tracking_no
                                 WHERE i.product_key = p.product_key) AS last_ordered
                        FROM tiktok_product p
                        WHERE (:unassigned = FALSE OR p.groups IS NULL)
                          AND (:group = '' OR :group = ANY(p.groups))
                        ORDER BY orders DESC, p.product_name
                        """)
                .param("unassigned", unassigned).param("group", byGroup)
                .query(TikTokShopService::map).list();
        if (text.isEmpty()) {
            return all.stream().limit(LIST_LIMIT).toList();
        }
        // Tìm theo chữ đã bỏ dấu ở phía Java (cột tiếng Việt có dấu, số sản phẩm nhỏ).
        return all.stream().filter(r -> ProductGroup.fold(r.name() + " " + (r.sku() == null ? "" : r.sku()) + " "
                + (r.variation() == null ? "" : r.variation())).contains(text)).limit(LIST_LIMIT).toList();
    }

    private static Row map(ResultSet rs, int i) throws SQLException {
        java.math.BigDecimal conf = rs.getBigDecimal("ai_confidence");
        return new Row(rs.getString("product_key"), rs.getString("sku"), rs.getString("product_name"), rs.getString("variation"),
                groupsOf(rs.getArray("groups")), groupsOf(rs.getArray("ai_groups")), conf == null ? null : conf.doubleValue(),
                rs.getLong("orders"), rs.getLong("buyers"), rs.getObject("first_seen_at", OffsetDateTime.class),
                rs.getObject("last_ordered", OffsetDateTime.class));
    }

    private static Set<ProductGroup> groupsOf(Array a) throws SQLException {
        if (a == null) {
            return null;
        }
        EnumSet<ProductGroup> out = EnumSet.noneOf(ProductGroup.class);
        for (Object o : (Object[]) a.getArray()) {
            try {
                out.add(ProductGroup.valueOf(String.valueOf(o)));
            } catch (IllegalArgumentException ignored) {
                // tên nhóm lạ: bỏ qua
            }
        }
        return out;
    }
}
