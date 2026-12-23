package vn.shop.crm.assistant;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

import java.security.Principal;
import java.time.ZoneId;

/** Trang "Trợ lý Claude trên PC": tạo và thu hồi token. Chỉ OWNER (khóa ở SecurityConfig). */
@Controller
public class AssistantTokenController {

    public static final String PATH = "/assistant-token";

    private final AssistantToken token;

    public AssistantTokenController(AssistantToken token) {
        this.token = token;
    }

    @GetMapping(PATH)
    public String page(Model model) {
        model.addAttribute("enabled", token.enabled());
        model.addAttribute("days", AssistantToken.DAYS);
        model.addAttribute("expires", token.current().map(i -> i.expiresAt().atZone(ZoneId.of("Asia/Ho_Chi_Minh"))).orElse(null));
        return "assistant-token";
    }

    /** Hiện token ngay trong trang trả về, không chuyển hướng: token gốc không được lưu ở phiên hay ở đâu khác. */
    @PostMapping(PATH + "/create")
    public String create(Model model, Principal who, HttpServletResponse response) {
        if (token.enabled()) {
            response.setHeader("Cache-Control", "no-store");
            model.addAttribute("newToken", token.create(who.getName()));
        }
        return page(model);
    }

    @PostMapping(PATH + "/revoke")
    public String revoke(Principal who) {
        token.revoke(who.getName());
        return "redirect:" + PATH;
    }
}
