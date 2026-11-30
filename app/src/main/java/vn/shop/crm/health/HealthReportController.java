package vn.shop.crm.health;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.Map;

/** Trang "Báo cáo sức khỏe": chỉ đọc, chỉ số đếm (không dữ liệu cá nhân của khách). */
@Controller
public class HealthReportController {

    /** Tên loại tin trong sổ gửi, cho người đọc (mã lạ hiện nguyên). */
    static final Map<String, String> KINDS = Map.ofEntries(
            Map.entry("INVITE", "Tin 1 (mời)"), Map.entry("FOLLOWUP2", "Tin nhắc lần 2"), Map.entry("FOLLOWUP3", "Tin nhắc lần 3"),
            Map.entry("FRIEND", "Lời mời kết bạn"), Map.entry("ASK_FRIEND", "Nhờ khách kết bạn lại"), Map.entry("UNDO_FRIEND", "Thu hồi lời mời"),
            Map.entry("ACCEPT_FRIEND", "Nhận lời mời của khách"), Map.entry("REPLY", "Trợ lý AI trả lời"), Map.entry("WELCOME", "Tin chào khách quay lại"),
            Map.entry("LINK", "Tin link nhóm (cũ)"));

    private final HealthReportService report;

    public HealthReportController(HealthReportService report) {
        this.report = report;
    }

    @GetMapping("/health-report")
    public String page(Model model) {
        model.addAttribute("r", report.report());
        model.addAttribute("days", HealthReportService.DAYS);
        model.addAttribute("kinds", KINDS);
        model.addAttribute("errorDays", HealthReportService.ERROR_DAYS);
        return "health-report";
    }
}
