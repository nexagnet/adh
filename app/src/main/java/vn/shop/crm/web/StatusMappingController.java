package vn.shop.crm.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import vn.shop.crm.shipping.CanonicalStatus;
import vn.shop.crm.shipping.Carrier;
import vn.shop.crm.shipping.StatusMappingService;
import vn.shop.crm.shipping.StatusSuggester;

import java.util.Map;

@Controller
@RequestMapping("/status-mappings")
public class StatusMappingController {

    private final StatusMappingService statuses;
    private final StatusSuggester suggester;

    public StatusMappingController(StatusMappingService statuses, StatusSuggester suggester) {
        this.statuses = statuses;
        this.suggester = suggester;
    }

    @GetMapping
    public String view(Model model) {
        fill(model, statuses.unmapped());
        model.addAttribute("suggestions", Map.of());
        model.addAttribute("suggestAsked", false);
        return "status-mappings";
    }

    /** Nhờ AI gợi ý nghĩa cho các trạng thái chưa gán. Chỉ điền sẵn lựa chọn; người bấm "Lưu" mới có hiệu lực. */
    @PostMapping("/suggest")
    public String suggest(Model model) {
        var unmapped = statuses.unmapped();
        fill(model, unmapped);
        model.addAttribute("suggestions", suggester.suggest(unmapped));
        model.addAttribute("suggestAsked", true);
        return "status-mappings";
    }

    private void fill(Model model, java.util.List<StatusMappingService.UnmappedRow> unmapped) {
        model.addAttribute("aiAvailable", suggester.available());
        model.addAttribute("unmapped", unmapped);
        var stuck = statuses.stuck();
        model.addAttribute("stuck", stuck);
        model.addAttribute("stuckTotal", stuck.stream().mapToLong(StatusMappingService.StuckRow::shipments).sum());
        model.addAttribute("staleDays", vn.shop.crm.shipping.StaleOrders.AFTER_DAYS);
        model.addAttribute("mappings", statuses.all());
        model.addAttribute("options", CanonicalStatus.values());
    }

    @PostMapping
    public String assign(@RequestParam Carrier carrier, @RequestParam String sample,
                         @RequestParam CanonicalStatus status) {
        statuses.assign(carrier, sample, status);
        return "redirect:/status-mappings";
    }
}
