package vn.shop.crm.customers;

import vn.shop.crm.geo.GeoArea;
import vn.shop.crm.geo.Region;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Các hàng chọn nhanh trong MỘT khối lọc của trang khách (loại khách, khách từ, khu vực, duyệt mời). Mỗi hàng chọn được
 * nhiều giá trị. Số trên mỗi ô là số khách sẽ có nếu chọn ô đó, tính cùng điều kiện với bảng và giữ nguyên MỌI bộ lọc khác
 * (chỉ bỏ bộ lọc của chính hàng đó), nên không bao giờ lệch bảng đang xem.
 */
public final class CustomerFacets {

    public record Option(String code, String label, long count, boolean on, String url) {
    }

    /** {@code allCount}: số khách khi hàng này không lọc; {@code allOn}: hàng này đang không lọc. */
    public record Facet(String key, String label, long allCount, boolean allOn, String allUrl, List<Option> options) {
    }

    private CustomerFacets() {
    }

    public static List<Facet> of(CustomerQuery q, CustomerListLinks links, CustomerService customers, Set<String> shownColumns) {
        List<Facet> facets = new ArrayList<>();
        facets.add(facet(q, links, customers, "segment", "Loại khách",
                Arrays.stream(Segment.values()).map(s -> new String[] {s.name(), s.label()}).toList()));
        facets.add(facet(q, links, customers, "source", "Khách từ",
                Arrays.stream(CustomerQuery.Source.values()).map(s -> new String[] {s.name(), s.label()}).toList()));
        List<String[]> areas = new ArrayList<>();
        for (Region r : Region.values()) {
            areas.add(new String[] {GeoArea.region(r).code(), r.label()});
        }
        areas.add(new String[] {GeoArea.UNKNOWN, "Chưa rõ khu vực"});
        facets.add(facet(q, links, customers, "area", "Khu vực", areas));
        if (shownColumns.contains("approval")) {
            facets.add(facet(q, links, customers, "approval", "Duyệt mời",
                    Arrays.stream(CustomerQuery.Approval.values()).map(a -> new String[] {a.name(), a.label()}).toList()));
        }
        return facets;
    }

    private static Facet facet(CustomerQuery q, CustomerListLinks links, CustomerService customers, String param, String label,
                               List<String[]> options) {
        CustomerQuery base = q.without(param);
        List<String> chosen = q.values(param);
        List<Option> out = new ArrayList<>();
        for (String[] o : options) {
            out.add(new Option(o[0], o[1], customers.count(base.with(param, o[0])), chosen.contains(o[0]),
                    links.toggle(param, o[0])));
        }
        return new Facet(param, label, customers.count(base), chosen.isEmpty(), links.with(param, null), out);
    }
}
