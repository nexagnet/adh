package vn.shop.crm.invite;

import org.springframework.stereotype.Component;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.contact.CustomerFilter;
import vn.shop.crm.contact.ExchangeMarkers;
import vn.shop.crm.contact.ProductGroup;
import vn.shop.crm.shipping.Carrier;

import java.util.Arrays;
import java.util.List;

/**
 * Đọc bộ lọc khách từ form tạo chiến dịch và đưa các lựa chọn của form ra mẫu trang. Chỉ đọc giá trị trong danh sách trắng; số sai thì báo lỗi
 * tiếng Việt, không đoán. Form để trống mọi ô thì ra {@link CustomerFilter#NONE} (giống hệt cách tạo chiến dịch trước đây).
 */
@Component
public class CampaignFilterForm {

    private final ExchangeMarkers markers;
    private final CampaignTemplates templates;

    public CampaignFilterForm(ExchangeMarkers markers, CampaignTemplates templates) {
        this.markers = markers;
        this.templates = templates;
    }

    /** Số nhóm "hoặc" và "không" mà form cho điền (bộ lọc lưu trong chiến dịch vẫn có thể sâu hơn, xem {@link CustomerFilter#MAX_DEPTH}). */
    public static final int BLOCKS = 2;
    public static final List<String> NOT_PREFIXES = prefixes("not");
    public static final List<String> ANY_PREFIXES = prefixes("any");

    private static List<String> prefixes(String kind) {
        return java.util.stream.IntStream.rangeClosed(1, BLOCKS).mapToObj(i -> kind + i + ".").toList();
    }

    public CustomerFilter parse(MultiValueMap<String, String> p) {
        CustomerFilter base = parseNode(p, "");
        List<CustomerFilter> anyOf = blocks(p, ANY_PREFIXES);
        List<CustomerFilter> not = blocks(p, NOT_PREFIXES);
        if (anyOf.isEmpty() && not.isEmpty()) {
            return base;
        }
        return new CustomerFilter(base.purchasesMin(), base.purchasesMax(), base.excludeAreas(), base.carriers(), base.exchange(), base.cancelled(),
                base.returned(), base.noOpenOrders(), base.maxShipments(), base.minDays(), base.maxDays(), base.bought(), base.boughtMode(),
                base.notBought(), base.codMin(), base.codMax(), base.skipOpenCases(), base.pickOrder(), base.includeAreas(), anyOf, not);
    }

    /** Các nhóm điền ở form (ô trống hoàn toàn thì bỏ qua: một nhóm "không" trống sẽ loại tất cả nên không bao giờ được tạo ra từ ô trống). */
    private List<CustomerFilter> blocks(MultiValueMap<String, String> p, List<String> prefixes) {
        List<CustomerFilter> out = new java.util.ArrayList<>();
        for (String prefix : prefixes) {
            CustomerFilter node = parseNode(p, prefix);
            if (node.hasConditions()) {
                out.add(node);
            }
        }
        return out;
    }

    private CustomerFilter parseNode(MultiValueMap<String, String> p, String k) {
        return new CustomerFilter(
                integer("Số lần mua (từ)", first(p, k + "purchasesMin")),
                integer("Số lần mua (đến)", first(p, k + "purchasesMax")),
                p.get(k + "excludeAreas"),
                p.get(k + "carriers"),
                tri(first(p, k + "exchange")),
                tri(first(p, k + "cancelled")),
                tri(first(p, k + "returned")),
                "true".equals(first(p, k + "noOpenOrders")),
                integer("Tổng số đơn", first(p, k + "maxShipments")),
                integer("Lần mua gần nhất (ít nhất)", first(p, k + "minDays")),
                integer("Lần mua gần nhất (nhiều nhất)", first(p, k + "maxDays")),
                groups(p.get(k + "bought")),
                "ALL".equals(first(p, k + "boughtMode")) ? CustomerFilter.Mode.ALL : CustomerFilter.Mode.ANY,
                groups(p.get(k + "notBought")),
                money("Giá trị đã thu (từ)", first(p, k + "codMin")),
                money("Giá trị đã thu (đến)", first(p, k + "codMax")),
                "true".equals(first(p, k + "skipOpenCases")),
                k.isEmpty() ? first(p, "pickOrder") : null,
                p.get(k + "includeAreas"),
                null, null);
    }

    private static String first(MultiValueMap<String, String> p, String key) {
        String v = p.getFirst(key);
        return v == null || v.isBlank() ? null : v.strip();
    }

    private static CustomerFilter.Tri tri(String v) {
        if (v == null) {
            return CustomerFilter.Tri.ANY;
        }
        try {
            return CustomerFilter.Tri.valueOf(v);
        } catch (IllegalArgumentException e) {
            throw new ImportException("Lựa chọn \"có / không có\" không hợp lệ.");
        }
    }

    private static Integer integer(String what, String v) {
        if (v == null) {
            return null;
        }
        try {
            return Integer.valueOf(v.replace(".", "").replace(",", ""));
        } catch (NumberFormatException e) {
            throw new ImportException(what + " phải là số nguyên.");
        }
    }

    private static Long money(String what, String v) {
        if (v == null) {
            return null;
        }
        try {
            return Long.valueOf(v.replace(".", "").replace(",", "").replace(" ", ""));
        } catch (NumberFormatException e) {
            throw new ImportException(what + " phải là số nguyên (đồng).");
        }
    }

    private static List<ProductGroup> groups(List<String> names) {
        if (names == null) {
            return List.of();
        }
        return names.stream().filter(s -> s != null && !s.isBlank()).map(s -> {
            try {
                return ProductGroup.valueOf(s.strip());
            } catch (IllegalArgumentException e) {
                throw new ImportException("Nhóm hàng không hợp lệ.");
            }
        }).toList();
    }

    /** Các lựa chọn cho form tạo chiến dịch. */
    public void addOptions(Model model) {
        model.addAttribute("tris", CustomerFilter.Tri.values());
        model.addAttribute("carrierOptions", Arrays.asList(Carrier.values()));
        model.addAttribute("groupOptions", List.copyOf(CustomerFilter.filterableGroups()));
        model.addAttribute("exchangeMarkers", markers.get());
        model.addAttribute("exchangeReady", !markers.get().isEmpty());
        model.addAttribute("blockNumbers", java.util.stream.IntStream.rangeClosed(1, BLOCKS).boxed().toList());
        model.addAttribute("builtinTemplates", templates.builtIn());
        model.addAttribute("savedTemplates", templates.saved());
        model.addAttribute("templateMaxName", CampaignTemplates.MAX_NAME);
    }

    /** Lưu bộ lọc đang điền ở form thành mẫu. */
    public void saveTemplate(String templateName, MultiValueMap<String, String> p, String by) {
        templates.save(templateName, parse(p), by);
    }

    public void deleteTemplate(long id) {
        templates.delete(id);
    }

    /** Lưu cách nhận biết đơn đổi (ba ô chữ, mỗi từ khóa cách nhau bằng dấu phẩy). */
    public void saveMarkers(String orderRef, String goods, String status, String by) {
        markers.save(orderRef, goods, status, by);
    }
}
