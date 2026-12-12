package vn.shop.crm.health;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/** Trang "Tóm tắt tuần": chỉ đọc, chỉ số đếm, câu chữ sinh theo luật cố định (không gọi AI). */
@Controller
public class WeeklySummaryController {

    private final WeeklySummary summary;

    public WeeklySummaryController(WeeklySummary summary) {
        this.summary = summary;
    }

    @GetMapping("/weekly-summary")
    public String page(Model model) {
        model.addAttribute("s", summary.summary());
        return "weekly-summary";
    }
}
