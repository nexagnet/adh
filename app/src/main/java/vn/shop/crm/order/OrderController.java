package vn.shop.crm.order;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.geo.AdminUnits;
import vn.shop.crm.jt.AutoOrderPolicy;
import vn.shop.crm.jt.JtGateway;
import vn.shop.crm.jt.JtOrderService;

import java.security.Principal;
import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Trang "Đơn bán": lập đơn nhanh (dùng trên điện thoại), xem và sửa đơn nháp. */
@Controller
public class OrderController {

    private static final String QTY = "qty_";

    private final OrderService orders;
    private final ProductService products;

    private final JtOrderService jtOrders;
    private final JtGateway jt;
    private final AutoOrderPolicy auto;

    public OrderController(OrderService orders, ProductService products, JtOrderService jtOrders, JtGateway jt, AutoOrderPolicy auto) {
        this.orders = orders;
        this.products = products;
        this.jtOrders = jtOrders;
        this.jt = jt;
        this.auto = auto;
    }

    @GetMapping("/orders")
    public String list(@RequestParam(required = false) String status, Model model) {
        OrderStatus filter = parseStatus(status);
        jtOrders.sweepStale();
        jtState(model);
        model.addAttribute("autoEnabled", auto.enabled());
        model.addAttribute("autoStopReason", auto.stopReason());
        model.addAttribute("caps", auto.caps());
        model.addAttribute("orders", orders.list(filter, 200));
        model.addAttribute("filter", filter);
        model.addAttribute("statuses", OrderStatus.values());
        model.addAttribute("products", products.sellable());
        return "orders";
    }

    @PostMapping("/orders")
    public String create(@RequestParam Map<String, String> form, Principal principal, RedirectAttributes redirect) {
        long id = orders.create(new OrderService.NewOrder("WEB", form.get("phone"), form.get("name"), form.get("address"),
                items(form), form.get("note"), null, null, principal.getName()));
        redirect.addFlashAttribute("flash", "Đã lưu đơn nháp. Kiểm lại địa chỉ rồi mới gửi.");
        return "redirect:/orders/" + id;
    }

    @GetMapping("/orders/{id}")
    public String detail(@PathVariable long id, Model model) {
        jtOrders.sweepStale();
        jtState(model);
        model.addAttribute("notFoundChecked", JtOrderService.CHECKED_NOT_FOUND);
        Order order = orders.find(id).orElseThrow(() -> new ImportException("Không tìm thấy đơn."));
        AdminUnits units = AdminUnits.standard();
        Collator vi = Collator.getInstance(Locale.of("vi"));
        model.addAttribute("order", order);
        model.addAttribute("problems", order.status().editable() ? orders.problems(order) : List.of());
        model.addAttribute("provinces", units.provinces().stream().sorted((a, b) -> vi.compare(a.name(), b.name())).toList());
        model.addAttribute("wards", order.provinceCode() == null ? List.of()
                : units.wardsOf(order.provinceCode()).stream().sorted((a, b) -> vi.compare(a.name(), b.name())).toList());
        model.addAttribute("products", products.sellable());
        model.addAttribute("quantities", order.lines().stream().filter(l -> l.productId() != null)
                .collect(Collectors.toMap(Order.Line::productId, Order.Line::quantity, Integer::sum)));
        return "order-detail";
    }

    @PostMapping("/orders/{id}/receiver")
    public String receiver(@PathVariable long id, @RequestParam String name, @RequestParam String phone, @RequestParam String addressLine,
                           @RequestParam(required = false) String provinceCode, @RequestParam(required = false) String wardCode,
                           @RequestParam(required = false) String note, RedirectAttributes redirect) {
        orders.updateReceiver(id, name, phone, addressLine, provinceCode, wardCode, note);
        redirect.addFlashAttribute("flash", "Đã lưu người nhận.");
        return "redirect:/orders/" + id;
    }

    @PostMapping("/orders/{id}/items")
    public String saveItems(@PathVariable long id, @RequestParam Map<String, String> form, RedirectAttributes redirect) {
        orders.replaceItems(id, items(form));
        redirect.addFlashAttribute("flash", "Đã lưu món hàng, giá lấy theo bảng giá hiện tại.");
        return "redirect:/orders/" + id;
    }

    @PostMapping("/orders/{id}/cancel-draft")
    public String cancelDraft(@PathVariable long id, RedirectAttributes redirect) {
        orders.cancelDraft(id);
        redirect.addFlashAttribute("flash", "Đã hủy đơn nháp.");
        return "redirect:/orders";
    }

    private void jtState(Model model) {
        model.addAttribute("jtEnabled", jt.enabled());
        model.addAttribute("jtLive", jt.live());
    }

    /** Ô số lượng tên {@code qty_<mã hàng>}; ô trống hoặc 0 là không mua món đó. */
    static List<OrderService.Item> items(Map<String, String> form) {
        List<OrderService.Item> items = new ArrayList<>();
        for (var e : new TreeMap<>(form).entrySet()) {
            if (!e.getKey().startsWith(QTY) || e.getValue() == null || e.getValue().isBlank()) {
                continue;
            }
            try {
                int q = Integer.parseInt(e.getValue().strip());
                if (q != 0) {
                    items.add(new OrderService.Item(Long.parseLong(e.getKey().substring(QTY.length())), q));
                }
            } catch (NumberFormatException ex) {
                throw new ImportException("Số lượng phải là số.");
            }
        }
        return items;
    }

    private static OrderStatus parseStatus(String s) {
        for (OrderStatus v : OrderStatus.values()) {
            if (v.name().equals(s)) {
                return v;
            }
        }
        return null;
    }
}
