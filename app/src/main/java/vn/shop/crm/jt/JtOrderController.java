package vn.shop.crm.jt;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import vn.shop.crm.common.ImportException;
import vn.shop.crm.order.Money;
import vn.shop.crm.order.OrderStatus;

import java.security.Principal;

/** Các nút J&T trên trang đơn bán. Mọi thao tác đổi dữ liệu là POST có CSRF. */
@Controller
public class JtOrderController {

    private final JtOrderService jtOrders;
    private final AutoOrderPolicy auto;

    public JtOrderController(JtOrderService jtOrders, AutoOrderPolicy auto) {
        this.jtOrders = jtOrders;
        this.auto = auto;
    }

    @PostMapping("/orders/{id}/jt/create")
    public String create(@PathVariable long id, @RequestParam(defaultValue = "false") boolean confirm, Principal principal,
                         RedirectAttributes redirect) {
        if (!confirm) {
            throw new ImportException("Hãy đánh dấu ô đã kiểm trước khi tạo đơn.");
        }
        OrderStatus status = jtOrders.create(id, principal.getName());
        if (status == OrderStatus.DA_TAO) {
            redirect.addFlashAttribute("flash", "J&T đã nhận đơn.");
        } else {
            redirect.addFlashAttribute("flashError", status == OrderStatus.LOI
                    ? "J&T không nhận đơn. Xem lý do bên dưới, sửa rồi tạo lại."
                    : "Chưa rõ J&T đã nhận đơn chưa. Đừng tạo lại ngay: bấm Kiểm lại.");
        }
        return back(id);
    }

    @PostMapping("/orders/{id}/jt/check")
    public String check(@PathVariable long id, RedirectAttributes redirect) {
        redirect.addFlashAttribute("flash", jtOrders.check(id));
        return back(id);
    }

    @PostMapping("/orders/{id}/jt/cancel")
    public String cancel(@PathVariable long id, @RequestParam String reason, @RequestParam(defaultValue = "cancel") String mode,
                         Principal principal, RedirectAttributes redirect) {
        if ("recreate".equals(mode)) {
            long copy = jtOrders.cancelAndRecreate(id, reason, principal.getName());
            redirect.addFlashAttribute("flash", "Đã hủy trên J&T và chép sang đơn nháp mới. Sửa rồi tạo lại.");
            return back(copy);
        }
        jtOrders.cancel(id, reason);
        redirect.addFlashAttribute("flash", "Đã hủy đơn trên J&T.");
        return back(id);
    }

    @GetMapping("/orders/{id}/jt/label")
    public ResponseEntity<byte[]> label(@PathVariable long id) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"phieu-don-" + id + ".pdf\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(jtOrders.label(id));
    }

    @PostMapping("/orders/{id}/jt/quote")
    public String quote(@PathVariable long id, RedirectAttributes redirect) {
        redirect.addFlashAttribute("quote", jtOrders.quote(id));
        return back(id);
    }

    @PostMapping("/orders/{id}/jt/track")
    public String track(@PathVariable long id, RedirectAttributes redirect) {
        redirect.addFlashAttribute("scans", jtOrders.track(id));
        return back(id);
    }

    @PostMapping("/orders/{id}/wrong")
    public String wrong(@PathVariable long id, Principal principal, RedirectAttributes redirect) {
        jtOrders.markWrong(id, principal.getName());
        redirect.addFlashAttribute("flash", "Đã đánh dấu đơn sai.");
        return back(id);
    }

    @PostMapping("/orders/auto/stop")
    public String stop(Principal principal, RedirectAttributes redirect) {
        auto.stop("Người dừng.", principal.getName());
        redirect.addFlashAttribute("flash", "Đã dừng tạo đơn tự động.");
        return "redirect:/orders";
    }

    @PostMapping("/orders/auto/enable")
    public String enable(@RequestParam(defaultValue = "false") boolean confirm, Principal principal, RedirectAttributes redirect) {
        if (!confirm) {
            throw new ImportException("Hãy đánh dấu ô chấp nhận rủi ro trước khi bật.");
        }
        auto.enable(principal.getName());
        redirect.addFlashAttribute("flash", "Đã bật tự tạo đơn.");
        return "redirect:/orders";
    }

    @PostMapping("/orders/auto/caps")
    public String caps(@RequestParam int maxItems, @RequestParam String maxValue, @RequestParam int perCustomerDay,
                       @RequestParam int perDay, Principal principal, RedirectAttributes redirect) {
        Integer value = Money.parse(maxValue, "Giá trị mỗi đơn", 1_000, 30_000_000);
        if (value == null) {
            throw new ImportException("Chưa nhập giá trị mỗi đơn.");
        }
        auto.saveCaps(maxItems, value, perCustomerDay, perDay, principal.getName());
        redirect.addFlashAttribute("flash", "Đã lưu trần tự tạo đơn.");
        return "redirect:/orders";
    }

    private static String back(long id) {
        return "redirect:/orders/" + id;
    }
}
