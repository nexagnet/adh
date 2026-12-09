package vn.shop.crm.products;

/**
 * Các đoạn SQL dùng chung để biết một vận đơn (bí danh {@code s}) thuộc nhóm hàng nào. Thứ tự ưu tiên (chủ dự án chốt 09/12/2026):
 * (1) sản phẩm TikTok đã nối bằng mã vận đơn và đã được DUYỆT nhóm; (2) kết quả AI đã áp dụng cho đúng tên hàng bố mẹ tự gõ; (3) từ khóa trên tên hàng đó
 * ({@code shipment.goods}).
 * Gợi ý của AI chưa duyệt KHÔNG nằm ở đây nên không ảnh hưởng gì tới việc lọc khách.
 * Chỉ là hằng chuỗi cố định, không có giá trị nào của người dùng được ghép vào.
 */
public final class ProductGroupSql {

    private ProductGroupSql() {
    }

    private static final String ITEMS = "FROM tiktok_order_item i JOIN tiktok_product p ON p.product_key = i.product_key "
            + "WHERE i.tracking_no = s.tracking_no";

    /**
     * Vận đơn {@code s} đã nối với sản phẩm TikTok và MỌI dòng hàng của nó đã được duyệt nhóm. Chỉ cần một dòng hàng chưa duyệt là cả vận
     * đơn quay về từ khóa (không biết dòng đó là gì nên không dám kết luận "chưa mua pin").
     */
    public static final String HAS_ASSIGNED = "(EXISTS (SELECT 1 " + ITEMS + ") AND NOT EXISTS (SELECT 1 " + ITEMS
            + " AND p.groups IS NULL))";

    /** Tên hàng của vận đơn {@code s} đã có kết quả AI được áp dụng (lần chạy một lần ở trang "Nhóm hàng"). */
    public static final String HAS_RULE = "EXISTS (SELECT 1 FROM goods_ai_rule r WHERE r.goods = s.goods AND r.applied)";

    /**
     * Mảng tên nhóm của vận đơn {@code s} khi đã biết ngoài từ khóa: sản phẩm TikTok đã duyệt ({@link #HAS_ASSIGNED}), không thì kết quả AI
     * đã áp dụng cho tên hàng đó; NULL nếu cả hai đều chưa có (khi đó dùng từ khóa).
     */
    public static final String ASSIGNED_ARRAY = "(CASE WHEN " + HAS_ASSIGNED + " THEN (SELECT array_agg(DISTINCT u ORDER BY u) "
            + ITEMS.replace("WHERE", "CROSS JOIN LATERAL unnest(p.groups) AS u WHERE") + ") "
            + "ELSE (SELECT r.groups FROM goods_ai_rule r WHERE r.goods = s.goods AND r.applied) END)";

    /**
     * Điều kiện "vận đơn {@code s} thuộc một trong các nhóm": có nhóm đã duyệt từ TikTok thì xét theo đó, không thì theo từ khóa.
     *
     * @param groupsParam tên tham số kiểu mảng chữ chứa tên các nhóm (tên enum {@code ProductGroup})
     * @param goodsParam  tên tham số kiểu mảng chữ chứa các tên hàng khớp từ khóa của những nhóm đó
     */
    public static String inGroups(String groupsParam, String goodsParam) {
        return "(CASE WHEN " + HAS_ASSIGNED + " THEN EXISTS (SELECT 1 " + ITEMS + " AND p.groups && CAST(:" + groupsParam
                + " AS text[])) WHEN " + HAS_RULE.replace("AND r.applied", "AND r.applied AND r.groups && CAST(:" + groupsParam + " AS text[])")
                + " THEN TRUE WHEN " + HAS_RULE + " THEN FALSE ELSE s.goods = ANY(:" + goodsParam + ") END)";
    }

    /** Vận đơn {@code s} chưa biết mua gì: không có sản phẩm TikTok đã duyệt và tên hàng để trống. */
    public static final String UNKNOWN = "(NOT " + HAS_ASSIGNED + " AND (s.goods IS NULL OR btrim(s.goods) = ''))";
}
