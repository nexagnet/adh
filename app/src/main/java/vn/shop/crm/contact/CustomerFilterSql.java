package vn.shop.crm.contact;

import vn.shop.crm.common.ImportException;
import vn.shop.crm.geo.GeoArea;
import vn.shop.crm.geo.Province;
import vn.shop.crm.geo.VnGeo;
import vn.shop.crm.products.ProductGroupSql;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Sinh các điều kiện SQL (đặt sau {@code customer c}) từ một {@link CustomerFilter}. Mọi giá trị đi vào bằng tham số có tên; không bao giờ ghép
 * chữ của người dùng vào câu lệnh, chỉ ghép các đoạn cố định dưới đây. Mọi điều kiện chỉ THU HẸP (đều là "AND ...").
 */
final class CustomerFilterSql {

    /** Điều kiện (mỗi dòng bắt đầu bằng " AND ") và tham số của chúng. */
    record Built(String where, Map<String, Object> params) {
    }

    private static final String OPEN_STATUSES = "('CREATED', 'IN_TRANSIT', 'RETURNING')";
    private static final String S_OF_C = "FROM shipment s WHERE s.receiver_phone = c.phone";

    private CustomerFilterSql() {
    }

    /** Dữ liệu dùng chung khi dựng câu lệnh cho cả cây điều kiện: tham số (tên không trùng nhờ tiền tố của từng nút), tra nhóm hàng, cách nhận biết đơn đổi. */
    private record Ctx(Map<String, Object> params, Function<ProductGroup, List<String>> goodsOf, ExchangeMarkers.Markers markers) {
    }

    static Built build(CustomerFilter f, Function<ProductGroup, List<String>> goodsOf, ExchangeMarkers.Markers markers) {
        Ctx ctx = new Ctx(new LinkedHashMap<>(), goodsOf, markers);
        String where = conditions(f, ctx, "", false);
        return new Built(where, ctx.params());
    }

    /**
     * Các điều kiện "và" của MỘT nút (mỗi điều kiện bắt đầu bằng " AND "), rồi tới các nhóm "hoặc" và "không" của nút đó. {@code pre} là tiền tố tên tham số
     * của nút (nút gốc để trống nên tên tham số của bộ lọc cũ không đổi). {@code nested} = nút con của "hoặc / không": ở đó số lần mua là điều kiện thật
     * nếu người dùng đã điền (nút gốc thì chỉ chọn tập khách gốc, xem {@link CustomerFilter#multi()}).
     *
     * <p>Mọi nhóm "không" được bọc {@code NOT COALESCE((...), FALSE)}: điều kiện nhận giá trị NULL (ví dụ khách chưa có ngày mua gần nhất) coi như KHÔNG
     * khớp, nên "không" không bao giờ vô tình loại cả những khách mà nhóm đó không nhắm tới; còn nhóm "hoặc" coi NULL là không khớp (chỉ làm hẹp).
     */
    private static String conditions(CustomerFilter f, Ctx ctx, String pre, boolean nested) {
        StringBuilder w = new StringBuilder();
        Map<String, Object> p = ctx.params();
        Function<ProductGroup, List<String>> goodsOf = ctx.goodsOf();
        ExchangeMarkers.Markers markers = ctx.markers();

        if (f.multi() || (nested && f.purchasesMin() != null)) {
            w.append(" AND c.successful_purchases BETWEEN :").append(pre).append("purchasesMin AND :").append(pre).append("purchasesMax");
            p.put(pre + "purchasesMin", f.minPurchases());
            p.put(pre + "purchasesMax", f.maxPurchases());
        }
        if (!f.includeAreas().isEmpty()) {
            boolean unknown = false;
            List<String> provinces = new ArrayList<>();
            for (String code : f.includeAreas()) {
                if (GeoArea.UNKNOWN.equals(code)) {
                    unknown = true;
                } else {
                    GeoArea a = GeoArea.parse(code).orElseThrow(() -> new ImportException("Khu vực chọn không hợp lệ."));
                    VnGeo.in(a).stream().map(Province::code).forEach(provinces::add);
                }
            }
            // Khách chưa rõ tỉnh (province NULL) chỉ vào khi chủ động chọn "Chưa rõ khu vực"; không có mã nào hợp lệ thì không khách nào khớp.
            String in = provinces.isEmpty() ? null : "c.province IN (:" + pre + "inProvinces)";
            if (in != null) {
                p.put(pre + "inProvinces", provinces);
            }
            String cond = in == null ? (unknown ? "c.province IS NULL" : "FALSE") : unknown ? "(" + in + " OR c.province IS NULL)" : in;
            w.append(" AND ").append(cond);
        }
        if (!f.excludeAreas().isEmpty()) {
            boolean unknown = false;
            List<String> provinces = new ArrayList<>();
            for (String code : f.excludeAreas()) {
                if (GeoArea.UNKNOWN.equals(code)) {
                    unknown = true;
                } else {
                    GeoArea a = GeoArea.parse(code).orElseThrow(() -> new ImportException("Khu vực loại trừ không hợp lệ."));
                    VnGeo.in(a).stream().map(Province::code).forEach(provinces::add);
                }
            }
            if (!provinces.isEmpty()) {
                w.append(" AND (c.province IS NULL OR c.province NOT IN (:").append(pre).append("exProvinces))");
                p.put(pre + "exProvinces", provinces);
            }
            if (unknown) {
                w.append(" AND c.province IS NOT NULL");
            }
        }
        if (!f.carriers().isEmpty()) {
            w.append(" AND EXISTS (SELECT 1 ").append(S_OF_C).append(" AND s.carrier IN (:").append(pre).append("carriers))");
            p.put(pre + "carriers", f.carriers());
        }
        tri(w, f.cancelled(), "s.canonical_status = 'CANCELLED'");
        tri(w, f.returned(), "s.canonical_status IN ('RETURNING', 'RETURNED')");
        if (f.exchange() != CustomerFilter.Tri.ANY) {
            if (markers == null || markers.isEmpty()) {
                throw new ImportException("Chưa cài cách nhận biết đơn đổi. Hãy cài ở mục \"Cách nhận biết đơn đổi\" trước khi lọc theo đơn đổi.");
            }
            List<String> any = new ArrayList<>();
            if (!markers.orderRef().isEmpty()) {
                any.add("EXISTS (SELECT 1 FROM unnest(CAST(:" + pre + "exOrder AS text[])) AS m(v) WHERE strpos(lower(coalesce(s.order_ref, '')), m.v) > 0)");
                p.put(pre + "exOrder", markers.orderRef().toArray(new String[0]));
            }
            if (!markers.goods().isEmpty()) {
                any.add("EXISTS (SELECT 1 FROM unnest(CAST(:" + pre + "exGoods AS text[])) AS m(v) WHERE strpos(lower(coalesce(s.goods, '')), m.v) > 0)");
                p.put(pre + "exGoods", markers.goods().toArray(new String[0]));
            }
            if (!markers.status().isEmpty()) {
                any.add("EXISTS (SELECT 1 FROM unnest(CAST(:" + pre + "exStatus AS text[])) AS m(v) WHERE strpos(lower(coalesce(s.raw_status, '')), m.v) > 0)");
                p.put(pre + "exStatus", markers.status().toArray(new String[0]));
            }
            tri(w, f.exchange(), "(" + String.join(" OR ", any) + ")");
        }
        if (f.noOpenOrders()) {
            w.append(" AND NOT EXISTS (SELECT 1 ").append(S_OF_C).append(" AND s.canonical_status IN ").append(OPEN_STATUSES).append(")");
        }
        if (f.maxShipments() != null) {
            w.append(" AND (SELECT count(*) ").append(S_OF_C).append(") <= :").append(pre).append("maxShipments");
            p.put(pre + "maxShipments", f.maxShipments());
        }
        if (f.minDays() != null) {
            w.append(" AND c.last_order_on <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh') - make_interval(days => :").append(pre).append("minDays)");
            p.put(pre + "minDays", f.minDays());
        }
        if (f.maxDays() != null) {
            w.append(" AND c.last_order_on >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh') - make_interval(days => :").append(pre).append("maxDays)");
            p.put(pre + "maxDays", f.maxDays());
        }
        if (!f.bought().isEmpty()) {
            if (f.boughtMode() == CustomerFilter.Mode.ALL) {
                int i = 0;
                for (ProductGroup g : f.bought()) {
                    String name = pre + "bgAll" + i++;
                    w.append(" AND EXISTS (SELECT 1 ").append(S_OF_C).append(" AND s.canonical_status = 'DELIVERED' AND ").append(ProductGroupSql.inGroups(name + "g", name)).append(")");
                    p.put(name, goodsOf.apply(g).toArray(new String[0]));
                    p.put(name + "g", new String[]{g.name()});
                }
            } else {
                List<String> goods = new ArrayList<>();
                f.bought().forEach(g -> goods.addAll(goodsOf.apply(g)));
                w.append(" AND EXISTS (SELECT 1 ").append(S_OF_C).append(" AND s.canonical_status = 'DELIVERED' AND ").append(ProductGroupSql.inGroups(pre + "bgAnyg", pre + "bgAny")).append(")");
                p.put(pre + "bgAny", goods.toArray(new String[0]));
                p.put(pre + "bgAnyg", f.bought().stream().map(Enum::name).toArray(String[]::new));
            }
        }
        if (!f.notBought().isEmpty()) {
            List<String> goods = new ArrayList<>();
            f.notBought().forEach(g -> goods.addAll(goodsOf.apply(g)));
            w.append(" AND NOT EXISTS (SELECT 1 ").append(S_OF_C).append(" AND s.canonical_status = 'DELIVERED' AND ").append(ProductGroupSql.inGroups(pre + "nbgg", pre + "nbg")).append(")");
            p.put(pre + "nbg", goods.toArray(new String[0]));
            p.put(pre + "nbgg", f.notBought().stream().map(Enum::name).toArray(String[]::new));
            // Đơn giao thành công chưa rõ tên hàng thì không biết khách đã mua nhóm này chưa: loại cho chắc (chỉ làm hẹp).
            w.append(" AND NOT EXISTS (SELECT 1 ").append(S_OF_C)
                    .append(" AND s.canonical_status = 'DELIVERED' AND ").append(ProductGroupSql.UNKNOWN).append(")");
        }
        if (f.codMin() != null || f.codMax() != null) {
            String sum = "(SELECT sum(x.cod) FROM (SELECT DISTINCT ON (l.tracking_no) l.cod_collected AS cod FROM settlement_line l "
                    + "JOIN shipment s ON s.tracking_no = l.tracking_no WHERE s.receiver_phone = c.phone ORDER BY l.tracking_no, l.id DESC) x)";
            w.append(" AND ").append(sum).append(" IS NOT NULL");
            if (f.codMin() != null) {
                w.append(" AND ").append(sum).append(" >= :").append(pre).append("codMin");
                p.put(pre + "codMin", f.codMin());
            }
            if (f.codMax() != null) {
                w.append(" AND ").append(sum).append(" <= :").append(pre).append("codMax");
                p.put(pre + "codMax", f.codMax());
            }
        }
        if (f.skipOpenCases()) {
            w.append(" AND NOT EXISTS (SELECT 1 FROM warranty_case wc WHERE wc.customer_id = c.id AND wc.state = 'OPEN')")
                    .append(" AND NOT EXISTS (SELECT 1 FROM reply_draft rd WHERE rd.customer_id = c.id AND rd.state = 'HANDOFF')")
                    .append(" AND NOT EXISTS (SELECT 1 FROM refusal_review rr WHERE rr.customer_id = c.id AND rr.state = 'HELD')");
        }
        if (!f.anyOf().isEmpty()) {
            List<String> alternatives = new ArrayList<>();
            int i = 0;
            for (CustomerFilter sub : f.anyOf()) {
                alternatives.add("(TRUE" + conditions(sub, ctx, pre + "o" + i++ + "_", true) + ")");
            }
            w.append(" AND COALESCE((").append(String.join(" OR ", alternatives)).append("), FALSE)");
        }
        int j = 0;
        for (CustomerFilter sub : f.not()) {
            w.append(" AND NOT COALESCE((TRUE").append(conditions(sub, ctx, pre + "n" + j++ + "_", true)).append("), FALSE)");
        }
        return w.toString();
    }

    /** "Có" thêm EXISTS, "Không có" thêm NOT EXISTS, "Không quan tâm" không thêm gì; điều kiện viết theo bí danh {@code s}. */
    private static void tri(StringBuilder w, CustomerFilter.Tri t, String cond) {
        if (t == CustomerFilter.Tri.YES) {
            w.append(" AND EXISTS (SELECT 1 ").append(S_OF_C).append(" AND ").append(cond).append(")");
        } else if (t == CustomerFilter.Tri.NO) {
            w.append(" AND NOT EXISTS (SELECT 1 ").append(S_OF_C).append(" AND ").append(cond).append(")");
        }
    }

    static String orderSql(CustomerFilter f) {
        return switch (f.pickOrder()) {
            case ContactService.Pick.NEWEST_PURCHASE -> " ORDER BY c.last_order_on DESC NULLS LAST, b.recorded_at, c.id";
            case ContactService.Pick.OLDEST_PURCHASE -> " ORDER BY c.last_order_on ASC NULLS LAST, b.recorded_at, c.id";
            default -> " ORDER BY b.recorded_at, c.id";
        };
    }
}
